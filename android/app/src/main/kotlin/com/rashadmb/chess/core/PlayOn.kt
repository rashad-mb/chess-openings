package com.rashadmb.chess.core

import kotlinx.serialization.Serializable

/** A move with its score in centipawns for the player who moves. */
data class ScoredMove(val move: Move, val score: Int, val line: List<Move> = listOf(move))

/** Playing on where a prepared line ends. */
object PlayOn {
    /** How many good moves the player has to find. */
    const val MOVES = 8

    /** Winning chance a move must give away to stop the game. */
    const val THRESHOLD = 8.0

    /** A move that gives away this much is playable, but doesn't count as good. */
    const val TOLERANCE = 3.0

    /** The game ends after this many moves, good or not. */
    const val LIMIT = 16

    /**
     * Picks the opponent's move: usually one that real opponents have played here, otherwise a good one from the
     * engine. [chance] is a random number from 0 to 1.
     */
    fun reply(played: List<GameTree.Branch>, engine: List<ScoredMove>, chance: Double): Move? {
        val common = played.filter { it.tally.total >= 2 }
        if (common.isNotEmpty()) return pick(common.map { it.move to it.tally.total.toDouble() }, chance)
        val best = Verdict.winChance(engine.maxOfOrNull { it.score } ?: return null)
        // Any move that is about as good will do, so that it isn't the same game every time.
        return pick(engine.map { it.move to 5 - (best - Verdict.winChance(it.score)) }.filter { it.second > 1 }, chance)
    }

    private fun pick(options: List<Pair<Move, Double>>, chance: Double): Move? {
        var left = chance * options.sumOf { it.second }
        for ((move, weight) in options) {
            left -= weight
            if (left < 0) return move
        }
        return options.lastOrNull()?.first
    }
}

/** A move that gave something away. [best] holds what the engine would rather have played, [played] what follows the move. */
data class Slip(val path: List<Move>, val position: Position, val best: List<ScoredMove>, val played: ScoredMove) {
    val move get() = played.move
    val better get() = best[0].move

    /** Winning chance given away, in percentage points. */
    val cost get() = Verdict.winChance(best[0].score) - Verdict.winChance(played.score)

    /** What goes wrong, in words. Null when the engine's lines are too short to tell how things settle. */
    val problem: String?
        get() {
            val lines = listOf(played, best[0]).map { Continuation(position, it.line) }
            val settled = lines.map { it.settled(8) }
            if (lines.zip(settled).any { (line, end) -> line.moves.size == end.moves.size }) return null
            return Explanation(settled[0], settled[1]).problem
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
