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

/** A move that would win something if its side could move now. [what] is null when it mates. */
data class Threat(val move: Move, val san: String, val what: String?)

/**
 * What the board says after a move. Every comment is a fact that the board or the engine has shown. Where nothing is
 * certain, nothing is claimed.
 */
object Comments {
    /** What [side] has won, in pawns and in words, when the captures of a line are over. */
    class Trade(val value: Int, val what: String, val isMate: Boolean)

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
        if (san.endsWith('#')) return Threat(passed.move, san, null)
        val trade = trade(turned, passed.line, side) ?: return null
        if (trade.isMate || trade.value < 1 || turned[passed.move.to].isEmpty) return null
        return Threat(passed.move, san, trade.what)
    }

    /** After a costly move: what the [reply] to it wins. [threat] is what the opponent was up to before. */
    fun wrong(position: Position, move: Move, reply: ScoredMove?, threat: Threat?): String {
        val after = position.after(move)
        if (reply == null) return if (after.isCheck) "" else "That lets the win slip into a draw."
        val san = after.san(reply.move)
        if (san.endsWith('#')) return "$san is mate."
        if (reply.score > 9000) return "$san leads to mate."
        val trade = trade(position, listOf(move) + reply.line, position.turn)
        val who = after.turn.label
        return when {
            trade != null && !trade.isMate && trade.value <= -1 ->
                if (threat?.move == reply.move) "$san was the threat, and you lose ${trade.what}." else "After $san you lose ${trade.what}."
            reply.score > 150 -> "After $san $who is clearly better."
            reply.score > 40 -> "After $san $who is a bit better."
            else -> "After $san your advantage is gone."
        }
    }

    /**
     * After a good move, the first of these that is certain: what it wins, which [threat] it stops, what it now threatens
     * ([own]). [previous] is the opponent's last capture, if it was one, and [reply] their best move now. Empty when
     * nothing is certain.
     */
    fun right(position: Position, played: ScoredMove, previous: Move?, threat: Threat?, reply: ScoredMove?, own: Threat?): String {
        val move = played.move
        val after = position.after(move)
        if (after.isCheck && after.legalMoves().isEmpty()) return "Checkmate."
        val isCapture = !position[move.to].isEmpty
        // Taking back explains itself.
        if (isCapture && previous?.to == move.to) return ""
        val trade = trade(position, played.line, position.turn)
        if (isCapture && trade != null && !trade.isMate && trade.value >= 1) return "That wins ${trade.what}."
        if (threat != null) {
            if (!after.isLegal(threat.move)) return "That stops ${threat.san}."
            val left = reply?.takeIf { it.move == threat.move }?.let { trade(after, it.line, after.turn) }
            if (reply != null && (reply.move != threat.move || left != null && !left.isMate && left.value < 1)) {
                return "That takes the sting out of ${threat.san}."
            }
        }
        if (own != null) return if (own.what == null) "Now you threaten mate with ${own.san}." else "Now you threaten ${own.san}, which wins ${own.what}."
        return ""
    }
}
