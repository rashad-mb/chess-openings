package com.rashadmb.chess.core

import kotlin.math.abs

/** One idea of a plan: a piece on its way, square by square. */
data class Idea(val kind: Kind, val route: List<Square>) {
    val moves get() = route.zipWithNext { from, to -> Move(from, to) }
    private val castles get() = kind == Kind.KING

    /** "e5", "Nf1", "O-O" */
    val name get() = if (castles) (if (route.last() > route.first()) "O-O" else "O-O-O") else kind.letter + squareName(route.last())

    /** "push e5", "bring your knight to g3 via f1" */
    fun text(owner: String): String {
        val goal = squareName(route.last())
        return when {
            castles -> if (route.last() > route.first()) "castle short" else "castle long"
            kind == Kind.PAWN -> if (route.size == 2) "push $goal" else "push the ${goal[0]}-pawn to $goal"
            else -> "bring $owner ${kind.label} to $goal" +
                if (route.size == 2) "" else " via " + route.subList(1, route.size - 1).joinToString(" and ") { squareName(it) }
        }
    }

    /** How far the piece has come after some moves, and what is left. */
    fun after(moves: List<Move>): Progress {
        var square = route.first()
        var reached = 0
        for (move in moves) {
            if (move.from == square) {
                square = move.to
                if (reached + 1 < route.size && square == route[reached + 1]) reached++
                else if (square == route.last()) reached = route.size - 1
            } else if (move.to == square) {
                return Progress(reached == route.size - 1, null) // taken
            }
        }
        val isDone = reached == route.size - 1
        return Progress(isDone, if (!isDone && square == route[reached]) Idea(kind, route.drop(reached)) else null)
    }

    data class Progress(val isDone: Boolean, val rest: Idea?)
}

/** What one side wants to do in the next moves. */
data class Strategy(val side: Side, val ideas: List<Idea>) {
    /** What the ideas have in common. [opponent] is the square of the other king. */
    fun title(opponent: Square): String {
        fun pushes(files: IntRange) = ideas.any { it.kind == Kind.PAWN && it.route.last() and 7 in files }
        /** Moving a pawn by one square is usually not an attack. */
        fun storms(files: IntRange) = ideas.any {
            val rank = it.route.last() shr 3
            it.kind == Kind.PAWN && it.route.last() and 7 in files && (if (side == Side.WHITE) rank else 7 - rank) >= 3
        }
        return when {
            storms(6..7) && opponent and 7 >= 5 || storms(0..1) && opponent and 7 <= 2 -> "Attack the king"
            storms(0..1) -> "Pawns on the queenside"
            storms(6..7) -> "Space on the kingside"
            pushes(2..5) -> "Pawns in the center"
            ideas.any { it.kind == Kind.KING } -> "Get the king safe"
            else -> "Better squares for the pieces"
        }
    }

    /** The ideas in a sentence, for the player [reader]. [position] is where they start. */
    fun text(position: Position, reader: Side): String {
        val isOwn = side == reader
        val own = position.withTurn(side)
        val parts = ideas.mapIndexed { i, idea ->
            // The first move is on the board, so what it attacks can be said.
            val attack = idea.moves.first().takeIf { i == 0 && idea.route.size == 2 && own.isLegal(it) }
                ?.let { own.ideas(it, reader).firstOrNull { text -> text.startsWith("attacks") } }
            idea.text(if (isOwn) "your" else "their") + (attack?.let { ", which $it" } ?: "")
        }
        // A list with a clause in it reads better as two sentences.
        val first = parts.first()
        val rest = parts.drop(1)
        val then = if (rest.isEmpty()) "" else listOf(rest.dropLast(1).joinToString(", "), rest.last()).filter { it.isNotEmpty() }.joinToString(" and ")
        val sentence = when {
            rest.isEmpty() -> first
            first.contains(", which") -> "$first. Then $then"
            rest.size == 1 -> "$first and $then"
            else -> "$first, ${rest.dropLast(1).joinToString(", ")} and ${rest.last()}"
        }
        return if (isOwn) sentence.replaceFirstChar(Char::uppercase) + "." else "They want to $sentence."
    }
}

/**
 * What strong players do next, by pawn structure. tools/make_plans.py makes the table and explains it; its function
 * `plan` is the reference for [ideas].
 */
class StrategyBook(text: String) {
    /** The rest of each line, which is only read when its structure is on the board. */
    private val lines = HashMap<String, String>().apply {
        for (line in text.lineSequence()) {
            val end = line.indexOf('\t')
            if (end > 0) put(line.substring(0, end), line.substring(end + 1))
        }
    }

    private class Entry(val text: String, val score: Int, val time: Int, val idea: Idea)

    /** Null where strong players do nothing in particular. */
    private fun entries(structure: String): Map<String, List<String>>? = lines[structure]?.split('\t')?.associate { item ->
        val parts = item.split(' ')
        val piece = parts[0].indexOfFirst { it.isLowerCase() }
        parts[0].substring(0, piece + 2) to parts
    }

    /** Up to three ideas for [side] that can be played one after the other. Without the moves in [unsound]. */
    fun ideas(position: Position, side: Side, unsound: Set<Move> = emptySet()): List<Idea> {
        fun turned(s: Square) = if (side == Side.WHITE) s else s xor 56
        val levels = keys(position, side).map(::entries)
        val kings = wing(position, side) + wing(position, side.other)
        val found = (0..63).filter { position[it].belongsTo(side) }.mapNotNull { s ->
            val kind = position[s].kind!!
            val isFlank = kind == Kind.PAWN && s and 7 in listOf(0, 1, 6, 7)
            val context = (if (isFlank) kings else "") + (if (kind == Kind.PAWN) "P" else kind.letter) + squareName(turned(s))
            val parts = levels.firstNotNullOfOrNull { it?.get(context) }?.takeIf { it.size == 4 } ?: return@mapNotNull null
            val route = parts[0].drop(context.length - 2).chunked(2).map { turned((it[0] - 'a') + (it[1] - '1') * 8) }
            // A knight that hasn't moved yet should get there first.
            val isLate = kind == Kind.KNIGHT && (0..63).any {
                it != s && position[it] == position[s] && turned(it) shr 3 == 0 && route.drop(1).any { goal -> isKnightMove(it, goal) }
            }
            Entry(parts[0], parts[2].toInt(), parts[3].toInt(), Idea(kind, route)).takeIf { !isLate && it.idea.moves.first() !in unsound }
        }.sortedWith(compareBy({ -it.score }, { it.text }))

        var chosen = emptyList<Entry>()
        for (entry in found) {
            val next = (chosen + entry).sortedWith(compareBy({ it.time }, { it.text }))
            if (canPlay(next.flatMap { it.idea.moves }, position, side)) chosen = next
            if (chosen.size == 3) break
        }
        return chosen.map { it.idea }
    }

    /** Whether the moves are legal one after the other, without the opponent moving and without taking anything. */
    private fun canPlay(moves: List<Move>, position: Position, side: Side): Boolean {
        var now = position
        for (move in moves) {
            now = now.withTurn(side)
            if (!now[move.to].isEmpty || !now.isLegal(move)) return false
            now = now.after(move)
        }
        return true
    }

    companion object {
        /** A plan with fewer ideas isn't one. */
        const val MINIMUM = 2

        /** The table starts where openings begin to differ. */
        const val FIRST_PLY = 9

        private fun isKnightMove(a: Square, b: Square) = abs((a and 7) - (b and 7)) * abs((a shr 3) - (b shr 3)) == 2

        private fun wing(position: Position, side: Side) = when (position.king(side) and 7) {
            6, 7 -> "K"
            0, 1, 2 -> "Q"
            else -> "C"
        }

        /** From the exact pawn structure to a rough one. */
        private fun keys(position: Position, side: Side): List<String> {
            val ranks = listOf(side, side.other).flatMap { owner ->
                (2..5).map { file ->
                    val found = (0..7).filter { position[it * 8 + file] == Piece(owner, Kind.PAWN) }.map { if (side == Side.WHITE) it + 1 else 8 - it }
                    (if (owner == side) found.minOrNull() else found.maxOrNull()) ?: 0
                }
            }.joinToString("")
            return listOf("A$ranks", "B" + ranks.take(3) + ranks.substring(4, 7), "C" + ranks.substring(1, 3) + ranks.substring(5, 7))
        }
    }
}
