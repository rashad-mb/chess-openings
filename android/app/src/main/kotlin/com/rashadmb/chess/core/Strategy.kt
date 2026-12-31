package com.rashadmb.chess.core

import kotlin.math.abs

/** One idea of a plan: a piece on its way, square by square. */
data class Idea(val kind: Kind, val route: List<Square>) {
    val moves get() = route.zipWithNext { from, to -> Move(from, to) }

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

    /** Up to [limit] ideas for [side] that can be played one after the other. Without the moves in [unsound]. */
    fun ideas(position: Position, side: Side, unsound: Set<Move> = emptySet(), limit: Int = 5): List<Idea> {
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
            if (chosen.size == limit) break
        }
        return chosen.map { it.idea }
    }

    companion object {
        /**
         * Where the structure says too little, the player's next moves in the engine's [line] fill the plan up. Captures depend on
         * the opponent, so quiet moves come first.
         */
        fun fill(ideas: List<Idea>, position: Position, side: Side, line: List<Move>): List<Idea> {
            val own = ArrayList<Pair<Idea, Boolean>>()
            var now = position
            for (move in line) {
                if (!now.isLegal(move)) break
                if (now.turn == side) own.add(Idea(now[move.from].kind!!, listOf(move.from, move.to)) to !now[move.to].isEmpty)
                now = now.after(move)
            }
            var chosen = ideas
            for ((idea, isCapture) in own) {
                if (chosen.size >= ENOUGH) break
                // No arrow goes on from the end of another, because nothing says which one comes first.
                if (isCapture || chosen.any { idea.route.first() in it.route || idea.route.last() in it.route }) continue
                val next = chosen + idea
                if (canPlay(next.flatMap { it.moves }, position, side)) chosen = next
            }
            return if (chosen.size >= MINIMUM) chosen else own.map { it.first }.filter { idea -> own.none { it.first.route.last() == idea.route.first() } }.take(3)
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

        /** A plan with fewer ideas isn't one. */
        const val MINIMUM = 2

        /** So many are filled up to. */
        const val ENOUGH = 4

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
