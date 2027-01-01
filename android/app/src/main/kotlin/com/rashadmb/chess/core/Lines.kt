package com.rashadmb.chess.core

/** The moves that followed a position in the player's games and in what they learned, laid out as branches from left to right. */
class LineMap(val nodes: List<Node>, val rows: Int) {
    /** [depth] is 0 for the position itself. [row] is where it stands, and can lie between two rows. */
    class Node(
        val path: List<Move>,
        val move: Move?,
        val tally: Tally,
        val depth: Int,
        val row: Double,
        /** Index of the node it follows. */
        val parent: Int?,
        /** Set where the name of the opening changes. */
        val name: String?,
        /** For the entry that stands for moves not shown: how many there are. 0 when only the way back to the first ones is left. */
        val more: Int? = null,
        /** Whether the player learned it, or would learn it next. */
        val isLearned: Boolean = false,
        val isNext: Boolean = false,
    )

    /** A move from a position. What the player learned counts as if it had been played a few times more. */
    private class Choice(val move: Move, val tally: Tally = Tally()) {
        var isLearned = false
        var isNext = false
        val weight get() = tally.total + (if (isLearned) 6 else 0) + if (isNext) 2 else 0
    }

    /** A move on the way to its place. [next] are the moves that can still be shown after it. */
    private class Item(val path: List<Move>, val tally: Tally, val move: Move?, val depth: Int, val next: List<Choice>, val choice: Choice? = null) {
        val shown = ArrayList<Item>()
    }

    companion object {
        /** Branches this much rarer than the position aren't shown further right. */
        private const val RARE = 0.012

        /**
         * As many branches as fit into [room] rows, two moves deep, the most played first. The first [skipped] moves are
         * left out, to page through the rarer ones. [learned] and [next] are lines the player has learned, and those to
         * learn next.
         */
        fun of(
            tree: GameTree, names: OpeningNames, path: List<Move>, room: Int, skipped: Int = 0,
            learned: List<List<Move>> = emptyList(), next: List<List<Move>> = emptyList(),
        ): LineMap {
            val root = Item(path, tree[path.position.key]?.tally ?: Tally(), null, 0, choices(path, tree, learned, next).drop(skipped))
            fun hasMore() = skipped > 0 || root.shown.size < root.next.size
            fun leaves(item: Item): Int =
                if (item.shown.isEmpty()) 1 else item.shown.sumOf(::leaves) + if (item === root && hasMore()) 1 else 0
            val open = arrayListOf(root)
            while (open.isNotEmpty()) {
                // Three of the next moves come first, so that there is always a choice.
                val item = if (root in open && root.shown.size < 3 && root.shown.size < root.next.size) root
                else open.filter { it.shown.size < it.next.size }.maxByOrNull { it.next[it.shown.size].weight } ?: break
                val branch = item.next[item.shown.size]
                if (item !== root && !branch.isLearned && !branch.isNext && (branch.tally.total < 2 || branch.tally.total < root.tally.total * RARE)) {
                    open.remove(item)
                    continue
                }
                val moves = item.path + branch.move
                val child = Item(moves, branch.tally, branch.move, item.depth + 1, choices(moves, tree, learned, next), branch)
                item.shown.add(child)
                if (leaves(root) > room) {
                    item.shown.removeAt(item.shown.lastIndex)
                    open.remove(item)
                } else if (child.depth < 2) {
                    open.add(child)
                }
            }
            val nodes = ArrayList<Node?>()
            var row = 0
            fun add(item: Item, parent: Int?, name: String?): Double {
                val at = nodes.size
                nodes.add(null)
                val own = names.of(item.path)
                val rows = item.shown.map { add(it, at, own) }.toMutableList()
                if (item === root && hasMore()) {
                    nodes.add(Node(path, null, Tally(), 1, row.toDouble(), at, null, root.next.size - root.shown.size))
                    rows.add(row++.toDouble())
                }
                val middle = if (rows.isEmpty()) row++.toDouble() else (rows.first() + rows.last()) / 2
                nodes[at] = Node(
                    item.path, item.move, item.tally, item.depth, middle, parent, own.takeIf { it != name && item !== root },
                    isLearned = item.choice?.isLearned == true, isNext = item.choice?.isNext == true)
                return middle
            }
            add(root, null, null)
            return LineMap(nodes.map { it!! }, row)
        }

        private fun choices(path: List<Move>, tree: GameTree, learned: List<List<Move>>, next: List<List<Move>>): List<Choice> {
            val found = tree[path.position.key]?.branches.orEmpty().mapTo(ArrayList()) { Choice(it.move, it.tally) }
            fun at(line: List<Move>): Choice? {
                if (line.size <= path.size || !line.startsWith(path)) return null
                return found.firstOrNull { it.move == line[path.size] } ?: Choice(line[path.size]).also(found::add)
            }
            for (line in learned) at(line)?.isLearned = true
            for (line in next) at(line)?.let { it.isNext = !it.isLearned && it.tally.total == 0 }
            return found.sortedByDescending { it.weight }
        }
    }
}

/** Names of openings for the ways into them. */
class OpeningNames(private val book: OpeningBook, private val tree: GameTree) {
    /** The openings that most games end up in, by early position. */
    private val ends: Map<Long, String> = buildMap {
        val found = HashMap<Long, HashMap<String, Int>>()
        for (game in tree.games) {
            val family = book.name(game.moves)?.family ?: continue
            var position = Position.START
            for (move in game.moves.take(EARLY)) {
                position = position.after(move)
                found.getOrPut(position.key) { HashMap() }.merge(family, 1, Int::plus)
            }
        }
        for ((key, families) in found) {
            val (name, count) = families.maxBy { it.value }
            if (2 * count > families.values.sum()) put(key, name)
        }
    }

    /**
     * The last name on the way. First moves such as 1. Nf3 have names that say little, so there it is the opening that
     * most of the player's games go on to.
     */
    fun of(path: List<Move>): String? {
        val name = book.name(path)?.name ?: return null
        if (name !in VAGUE || path.size > EARLY) return name
        return ends[path.position.key]?.takeIf { it !in VAGUE } ?: name
    }

    /** The names on the way, the last one first. */
    fun all(path: List<Move>): List<String> = path.indices.reversed().mapNotNull { of(path.take(it + 1)) }.distinct()

    private companion object {
        const val EARLY = 4
        val VAGUE = setOf("Zukertort Opening", "King's Pawn Game", "King's Pawn Opening", "Queen's Pawn Game", "Indian Defense", "King's Knight Opening")
    }
}

/** What a branch is called next to the name of its opening: "Najdorf Variation". */
val String.variation get() = substringAfter(": ")

fun List<Move>.startsWith(other: List<Move>) = size >= other.size && subList(0, other.size) == other

/** A branch the player trains on its own. */
data class Branch(val side: Side, val path: List<Move>, val name: String) {
    operator fun contains(spot: Spot) = spot.side == side && spot.path.startsWith(path)
}
