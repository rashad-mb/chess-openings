package com.rashadmb.chess.core

import kotlin.math.abs

/** Such as "knight". */
val Kind.label get() = name.lowercase()

/** In pawns. The king is worth more than anything that could attack it. */
val Kind.value get() = intArrayOf(1, 3, 3, 5, 9, 100)[ordinal]

val Side.label get() = if (this == Side.WHITE) "White" else "Black"

private val straight = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
private val diagonal = listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)
private val knightSteps = listOf(1 to 2, 2 to 1, 2 to -1, 1 to -2, -1 to -2, -2 to -1, -2 to 1, -1 to 2)

private fun step(from: Square, step: Pair<Int, Int>): Square? {
    val file = (from and 7) + step.first
    val rank = (from shr 3) + step.second
    return if (file in 0..7 && rank in 0..7) rank * 8 + file else null
}

/** Squares the piece on [s] attacks, including those of its own side that it defends. */
fun Position.attacks(s: Square): List<Square> {
    fun jump(steps: List<Pair<Int, Int>>) = steps.mapNotNull { step(s, it) }
    fun slide(steps: List<Pair<Int, Int>>) = steps.flatMap { d ->
        val found = ArrayList<Square>()
        var t = step(s, d)
        while (t != null) {
            found.add(t)
            t = if (this[t].isEmpty) step(t, d) else null
        }
        found
    }
    return when (this[s].kind) {
        null -> emptyList()
        Kind.PAWN -> {
            val up = if (this[s].side == Side.WHITE) 1 else -1
            jump(listOf(-1 to up, 1 to up))
        }
        Kind.KNIGHT -> jump(knightSteps)
        Kind.BISHOP -> slide(diagonal)
        Kind.ROOK -> slide(straight)
        Kind.QUEEN -> slide(straight + diagonal)
        Kind.KING -> jump(straight + diagonal)
    }
}

/** Pieces of [by] that defend [target], without the king. */
fun Position.guards(target: Square, by: Side): List<Square> =
    (0..63).filter { this[it].belongsTo(by) && this[it].kind != Kind.KING && target in attacks(it) }

/** Pieces of [side] that could be taken at a profit: attacked by something cheaper, or attacked and not defended. */
fun Position.loose(side: Side): Set<Square> {
    val cheapest = HashMap<Square, Int>()
    val defended = HashSet<Square>()
    for (s in 0..63) {
        val kind = this[s].kind ?: continue
        for (t in attacks(s)) {
            if (this[s].side == side) defended.add(t) else cheapest[t] = minOf(cheapest[t] ?: Int.MAX_VALUE, kind.value)
        }
    }
    return (0..63).filterTo(LinkedHashSet()) { s ->
        val kind = this[s].kind
        val attacker = cheapest[s]
        this[s].belongsTo(side) && kind != null && kind != Kind.KING && attacker != null &&
            (attacker < kind.value || s !in defended)
    }
}

/**
 * What a legal move does, as verb phrases for the player [reader]: "attacks your queen on a5".
 * Everything here can be seen on the board; nothing is a judgement.
 */
fun Position.ideas(move: Move, reader: Side): List<String> {
    val next = after(move)
    val mover = turn
    val piece = this[move.from]
    val kind = piece.kind ?: return emptyList()
    fun owner(side: Side) = if (side == reader) "your" else "their"
    fun named(squares: Collection<Square>, position: Position) = squares
        .sortedWith(compareByDescending<Square> { position[it].kind!!.value }.thenBy { it })
        .take(2)
        .joinToString(" and ") { "${owner(position[it].side)} ${position[it].kind!!.label} on ${squareName(it)}" }

    if (next.isCheck && next.legalMoves().isEmpty()) return listOf("is checkmate")
    val found = ArrayList<String>()

    if (!this[move.to].isEmpty) {
        found.add("takes ${named(listOf(move.to), this)}")
    } else if (kind == Kind.PAWN && move.to == enPassant) {
        found.add("takes ${owner(mover.other)} pawn in passing")
    }
    if (next.isCheck) found.add("gives check")

    val threats = next.loose(mover.other) - loose(mover.other)
    if (threats.isNotEmpty()) found.add("attacks ${named(threats, next)}")

    val before = loose(mover)
    val after = next.loose(mover)
    if (move.from in before && move.to !in after && this[move.to].isEmpty) {
        found.add("moves ${owner(mover)} ${kind.label} out of danger")
    }
    val saved = before - after - move.from
    if (saved.isNotEmpty()) found.add("protects ${named(saved, this)}")

    val home = if (mover == Side.WHITE) 0 else 7
    if (kind == Kind.KING && abs(move.to - move.from) == 2) {
        found.add("brings ${owner(mover)} king to safety")
    } else if ((kind == Kind.KNIGHT || kind == Kind.BISHOP) && move.from shr 3 == home && move.to shr 3 != home) {
        found.add("develops ${owner(mover)} ${kind.label}")
    } else if (kind == Kind.PAWN) {
        val center = setOf(27, 28, 35, 36)
        val hit = next.attacks(move.to).filter { it in center && next[it] == Piece(mover.other, Kind.PAWN) && it !in threats }
        if (hit.isNotEmpty()) {
            found.add("challenges ${named(hit, next)}")
        } else if (move.to in center && this[move.to].isEmpty) {
            found.add("takes space in the center")
        }
    }
    return found.take(2)
}
