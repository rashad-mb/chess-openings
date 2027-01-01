package com.rashadmb.chess.core

import kotlin.math.abs
import kotlin.math.sign

/** Such as "knight". */
val Kind.label get() = name.lowercase()

/** In pawns. */
val Kind.value get() = intArrayOf(1, 3, 3, 5, 9, 0)[ordinal]

val Side.label get() = if (this == Side.WHITE) "White" else "Black"

/** "…h6" for a move of Black, "Bg2" for one of White. */
fun Position.pretty(move: Move) = (if (turn == Side.BLACK) "…" else "") + san(move)

/** A move that would win something if its side could move now. */
data class Threat(val move: Move, val san: String)

/** What is said above the board: always one label and one short value, such as "Costs" and "the queen". */
data class Fact(val label: String, val value: String)

/**
 * What the board says after a move. Every comment is a fact that the board or the engine has shown. Where nothing is
 * certain, it says how the player stands.
 */
object Comments {
    /** What [side] has won, in pawns and in words, when the captures of a line are over. */
    class Trade(val value: Int, val what: String, val isMate: Boolean)

    /** What [move] takes for nothing: "knight on d4". Null for pawns, and where it can be taken back. */
    fun loose(position: Position, move: Move): String? {
        val kind = position[move.to].kind?.takeIf { it != Kind.PAWN } ?: return null
        if (position.after(move).legalMoves().any { it.to == move.to }) return null
        return "${kind.label} on ${squareName(move.to)}"
    }

    private fun counts(position: Position) = IntArray(16).also { for (s in 0..63) it[position[s].raw]++ }

    /** Null when the captures of the line aren't over at its end. */
    fun trade(position: Position, line: List<Move>, side: Side): Trade? {
        class Step(val isCapture: Boolean, val counts: IntArray)
        val before = counts(position)
        var now = position
        val steps = line.take(8).map { move ->
            val isCapture = !now[move.to].isEmpty || now[move.from].kind == Kind.PAWN && move.to == now.enPassant
            now = now.after(move)
            Step(isCapture, counts(now))
        }
        if (now.isCheck && now.legalMoves().isEmpty()) return Trade(0, "", now.turn != side)
        // It is over where the next move doesn't capture either.
        val end = steps.indices.lastOrNull { if (it < steps.lastIndex) !steps[it + 1].isCapture else !steps[it].isCapture } ?: return null
        val won = Kind.entries.associateWith { kind ->
            val own = Piece(side, kind).raw
            val other = Piece(side.other, kind).raw
            (steps[end].counts[own] - before[own]) - (steps[end].counts[other] - before[other])
        }.filterValues { it != 0 }
        val value = won.entries.sumOf { (kind, n) -> n * kind.value }
        return Trade(value, describe(won, value), false)
    }

    /** The pieces of one side of a trade: "rook and 2 pawns" */
    private fun list(won: Map<Kind, Int>, sign: Int) = won.entries.filter { it.value.sign == sign }.sortedByDescending { it.key.value }
        .joinToString(" and ") { (kind, n) -> if (abs(n) == 1) kind.label else "${abs(n)} ${kind.label}s" }

    private fun describe(won: Map<Kind, Int>, value: Int): String {
        fun has(kind: Kind) = won[kind]?.sign == value.sign
        val size = abs(value)
        val only = won.entries.singleOrNull()
        val isPiece = Kind.KNIGHT in won || Kind.BISHOP in won
        return when {
            only != null && abs(only.value) == 1 -> if (only.key == Kind.QUEEN) "the queen" else "a ${only.key.label}"
            Kind.ROOK in won && isPiece && won.size == 2 && size == 2 -> "the exchange"
            only?.key == Kind.PAWN -> if (size == 2) "two pawns" else "pawns"
            has(Kind.QUEEN) -> "the queen"
            has(Kind.ROOK) && !isPiece -> "a rook"
            Kind.ROOK in won && size > 4 -> "a lot of material"
            won.size < 4 && won.values.any { it.sign != value.sign } && value != 0 ->
                "${list(won, value.sign)} for ${list(won, -value.sign)}"
            Kind.ROOK in won || Kind.QUEEN in won -> "material"
            size == 1 -> "a pawn"
            size < 3 -> "material"
            size < 5 -> "a piece"
            else -> "a lot of material"
        }
    }

    /**
     * What the side that isn't to move would do if it were. [passed] is the engine's first choice for it then, and [now]
     * the score of the side to move. Null unless that is a real threat.
     */
    fun threat(position: Position, now: Int, passed: ScoredMove): Threat? {
        if (position.isCheck) return null
        val side = position.turn.other
        val turned = position.withTurn(side)
        if (Verdict.winChance(passed.score) - Verdict.winChance(-now) < 12 || !turned.isLegal(passed.move)) return null
        val san = turned.san(passed.move)
        if (san.endsWith('#')) return Threat(passed.move, san)
        val trade = trade(turned, passed.line, side) ?: return null
        if (trade.isMate || trade.value < 1 || turned[passed.move.to].isEmpty) return null
        return Threat(passed.move, san)
    }

    /** How a player stands with this score. */
    private fun standing(score: Int) = if (score < -45) Fact("Good move", "") else Fact("Position", level(score))

    private fun level(score: Int) = when {
        score >= 9000 -> "Mate"
        score > 250 -> "Winning"
        score > 120 -> "Clearly better"
        score > 45 -> "Slightly better"
        else -> "Level"
    }

    /** After a costly move: what the [reply] to it wins. */
    fun wrong(position: Position, move: Move, reply: ScoredMove?): Fact {
        if (reply == null) return Fact("Position", "A draw")
        if (position.after(move).san(reply.move).endsWith('#')) return Fact("Costs", "the game")
        if (reply.score > 9000) return Fact("Leads to", "mate")
        val trade = trade(position, listOf(move) + reply.line, position.turn)
        if (trade != null && !trade.isMate && trade.value <= -1) return Fact("Costs", trade.what)
        // Nothing falls at once: the opponent's next move shows what the answer was for.
        var now = position.after(move)
        reply.line.take(3).forEachIndexed { i, next -> if (i == 2) return Fact("Then comes", now.san(next)) else now = now.after(next) }
        return Fact("Position", if (reply.score > 150) "Clearly worse" else if (reply.score > 40) "Slightly worse" else "Advantage gone")
    }

    /**
     * After a good move, the first of these that is certain: what it wins, which [threat] it stops, what it now threatens
     * ([own]). [previous] is the opponent's last capture, if it was one, and [reply] their best move now. Otherwise how
     * the player stands.
     */
    fun right(position: Position, played: ScoredMove, previous: Move?, threat: Threat?, reply: ScoredMove?, own: Threat?): Fact {
        val move = played.move
        val after = position.after(move)
        if (after.isCheck && after.legalMoves().isEmpty()) return Fact("Position", "Checkmate")
        val isCapture = !position[move.to].isEmpty
        // Taking back explains itself.
        if (isCapture && previous?.to == move.to) return standing(played.score)
        val trade = trade(position, played.line, position.turn)
        if (isCapture && trade != null && !trade.isMate && trade.value >= 1) return Fact("Wins", trade.what)
        if (threat != null) {
            if (!after.isLegal(threat.move)) return Fact("Stops", threat.san)
            val left = reply?.takeIf { it.move == threat.move }?.let { trade(after, it.line, after.turn) }
            if (reply != null && (reply.move != threat.move || left != null && !left.isMate && left.value < 1)) return Fact("Defuses", threat.san)
        }
        return own?.let { Fact("Threatens", it.san) } ?: standing(played.score)
    }

    /** Whether the piece on [from] looks at a square, whatever stands there. */
    private fun sees(position: Position, from: Square, to: Square): Boolean {
        val piece = position[from]
        val file = (to and 7) - (from and 7)
        val rank = (to shr 3) - (from shr 3)
        val x = abs(file)
        val y = abs(rank)
        if (from == to) return false
        return when (piece.kind) {
            null -> false
            Kind.PAWN -> x == 1 && rank == if (piece.side == Side.WHITE) 1 else -1
            Kind.KNIGHT -> x * y == 2
            Kind.KING -> x < 2 && y < 2
            else -> {
                val fits = x == y && piece.kind != Kind.ROOK || (x == 0 || y == 0) && piece.kind != Kind.BISHOP
                fits && (1 until maxOf(x, y)).all { position[from + (file.sign + rank.sign * 8) * it].isEmpty }
            }
        }
    }

    /** The piece that guards [square] and stops doing so with [move], as an arrow from it. */
    fun lostGuard(position: Position, move: Move, square: Square): Move? =
        if (sees(position, move.from, square) && move.to != square && !sees(position.after(move), move.to, square)) Move(move.from, square) else null

    /**
     * How many moves of the answer to a mistake to show: until the loss is on the board, otherwise the answer, the player's
     * move and what follows.
     */
    fun plies(position: Position, move: Move, line: List<Move>): Int {
        fun balance(now: Position) = (0..63).sumOf { s -> now[s].kind?.let { if (now[s].side == position.turn) it.value else -it.value } ?: 0 }
        val start = balance(position)
        var now = position.after(move)
        val lost = line.take(8).map { next ->
            now = now.after(next)
            balance(now) - start
        }
        if (now.isCheck && now.legalMoves().isEmpty()) return lost.size
        var worst = 0
        var end = -1
        for (i in lost.indices.filter { it % 2 == 0 && it < 7 }) {
            val left = maxOf(lost[i], lost.getOrElse(i + 1) { lost[i] })
            if (left <= -1 && left < worst) {
                worst = left
                end = i
            }
        }
        val least = minOf(3, lost.size)
        return if (end >= 0) maxOf(end + 1, least) else least
    }
}
