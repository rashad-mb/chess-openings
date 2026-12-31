package com.rashadmb.chess.core

import kotlin.math.exp
import kotlinx.serialization.Serializable

/** A move with its score in centipawns for the player who moves, and the moves expected from here, starting with it. */
data class ScoredMove(val move: Move, val score: Int, val line: List<Move> = listOf(move))

/** What the engine says about one move in one position. Scores are centipawns for the player who moves. */
@Serializable
data class Verdict(val best: Move, val bestScore: Int, val playedScore: Int) {
    /** Percentage points of winning chance given away. */
    val cost get() = maxOf(0.0, winChance(bestScore) - winChance(playedScore))

    companion object {
        /** A move that costs this much in a quick search, which is off by up to 4 points, is searched again carefully. */
        const val DOUBT = 6.0

        /** A move that costs this much, about a pawn, is taken back in training. */
        const val COSTLY = 10.0

        /** The key under which the verdict on a move is saved. */
        fun id(move: Move, position: Position) = "${position.epd}|${move.uci}"

        fun winChance(centipawns: Int) = 100 / (1 + exp(-0.00368208 * centipawns))
    }
}

/** Reads the UCI notation of Lichess, which writes castling as the king taking its own rook. */
fun Position.lichessMove(uci: String): Move? {
    val move = Move.of(uci) ?: return null
    val king = this[move.from]
    val target = this[move.to]
    val isCastling = king.kind == Kind.KING && target.kind == Kind.ROOK && target.belongsTo(king.side)
    val played = if (isCastling) Move(move.from, move.from + if (move.to > move.from) 2 else -2) else move
    return played.takeIf { it in legalMoves() }
}

/** An evaluation from the Lichess cloud. */
@Serializable
class CloudEvaluation(private val pvs: List<Line>) {
    @Serializable
    class Line(val moves: String, val cp: Int? = null, val mate: Int? = null)

    /** The best moves with scores for the player who moves, best first. Lichess scores are from White's side. */
    fun moves(position: Position): List<ScoredMove> = pvs.mapNotNull { item ->
        var next = position
        val line = ArrayList<Move>()
        for (uci in item.moves.split(' ')) {
            val move = next.lichessMove(uci) ?: break
            line.add(move)
            next = next.after(move)
        }
        val white = item.cp ?: item.mate?.let(::mateScore)
        if (line.isEmpty() || white == null) null
        else ScoredMove(line[0], if (position.turn == Side.WHITE) white else -white, line)
    }

    /** Mates count like in the app's engine: 10,000 less the number of plies. */
    private fun mateScore(mate: Int) = if (mate > 0) 10_000 - (2 * mate - 1) else -10_000 - 2 * mate
}

/**
 * Picks the opponent's move: usually one that the player's opponents have played here, otherwise a good one from the
 * engine. [chance] is a random number from 0 to 1.
 */
fun reply(played: List<GameTree.Branch>, engine: List<ScoredMove>, chance: Double): Move? {
    fun pick(options: List<Pair<Move, Double>>): Move? {
        var left = chance * options.sumOf { it.second }
        for ((move, weight) in options) {
            left -= weight
            if (left < 0) return move
        }
        return options.lastOrNull()?.first
    }
    val common = played.filter { it.tally.total >= 2 }
    if (common.isNotEmpty()) return pick(common.map { it.move to it.tally.total.toDouble() })
    val best = Verdict.winChance(engine.maxOfOrNull { it.score } ?: return null)
    // Any move that is about as good will do, so that it isn't the same game every time.
    return pick(engine.map { it.move to 5 - (best - Verdict.winChance(it.score)) }.filter { it.second > 1 })
}
