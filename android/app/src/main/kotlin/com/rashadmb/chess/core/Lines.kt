package com.rashadmb.chess.core

/** The moves that followed a position in the player's games, laid out as branches from left to right. */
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
    )

    /** A move on the way to its place. [next] are the moves that can still be shown after it. */
    private class Item(val path: List<Move>, val tally: Tally, val move: Move?, val depth: Int, val next: List<GameTree.Branch>) {
        val shown = ArrayList<Item>()
    }

    companion object {
        /** Branches this much rarer than the position aren't shown further right. */
        private const val RARE = 0.012

        /**
         * As many branches as fit into [room] rows, two moves deep, the most played first. The first [skipped] moves are
         * left out, to page through the rarer ones.
         */
        fun of(tree: GameTree, names: OpeningNames, path: List<Move>, room: Int, skipped: Int = 0): LineMap {
            val start = tree[path.position.key]
            val root = Item(path, start?.tally ?: Tally(), null, 0, start?.branches.orEmpty().drop(skipped))
            fun hasMore() = skipped > 0 || root.shown.size < root.next.size
            fun leaves(item: Item): Int =
                if (item.shown.isEmpty()) 1 else item.shown.sumOf(::leaves) + if (item === root && hasMore()) 1 else 0
            val open = arrayListOf(root)
            while (open.isNotEmpty()) {
                // Three of the next moves come first, so that there is always a choice.
                val item = if (root in open && root.shown.size < 3 && root.shown.size < root.next.size) root
                else open.filter { it.shown.size < it.next.size }.maxByOrNull { it.next[it.shown.size].tally.total } ?: break
                val branch = item.next[item.shown.size]
                if (item !== root && (branch.tally.total < 2 || branch.tally.total < root.tally.total * RARE)) {
                    open.remove(item)
                    continue
                }
                val moves = item.path + branch.move
                val child = Item(moves, branch.tally, branch.move, item.depth + 1, tree[moves.position.key]?.branches.orEmpty())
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
                nodes[at] = Node(item.path, item.move, item.tally, item.depth, middle, parent, own.takeIf { it != name && item !== root })
                return middle
            }
            add(root, null, null)
            return LineMap(nodes.map { it!! }, row)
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
