package com.rashadmb.chess.core

data class Tally(val win: Int = 0, val draw: Int = 0, val loss: Int = 0) {
    val total get() = win + draw + loss

    /** Points per game, from 0 to 1. */
    val score get() = if (total == 0) 0.0 else (win + draw / 2.0) / total

    /** Share of games won, from 0 to 1. */
    val won get() = if (total == 0) 0.0 else win.toDouble() / total

    operator fun plus(outcome: Outcome) = when (outcome) {
        Outcome.WIN -> copy(win = win + 1)
        Outcome.DRAW -> copy(draw = draw + 1)
        Outcome.LOSS -> copy(loss = loss + 1)
    }
}

/** Every position reached in a set of games with one color. Transpositions share a node. */
class GameTree(val side: Side, all: List<Game> = emptyList()) {
    class Branch(val move: Move) {
        var tally = Tally()
            internal set

        /** Indexes into [GameTree.games], oldest first. */
        val games: List<Int> get() = gameList
        internal val gameList = ArrayList<Int>()
    }

    /** [game] and [ply] are one way to get here: the first [ply] moves of `games[game]`. */
    class Node(val game: Int, val ply: Int) {
        var tally = Tally()
            private set
        var branches: List<Branch> = emptyList()
            private set

        /** The latest three moves played here, oldest first. */
        var recent: List<Move> = emptyList()
            private set

        internal fun record(move: Move?, outcome: Outcome, game: Int) {
            tally += outcome
            if (move == null) return
            val branch = branches.firstOrNull { it.move == move } ?: Branch(move).also { branches = branches + it }
            branch.tally += outcome
            branch.gameList.add(game)
            recent = (recent + move).takeLast(3)
        }

        internal fun sort() {
            branches = branches.sortedWith(compareByDescending<Branch> { it.tally.total }.thenBy { it.move.raw })
        }
    }

    val games: List<Game> = all.filter { it.side == side }.sortedBy { it.date }
    private val byKey = HashMap<Long, Node>()
    val nodes: Collection<Node> get() = byKey.values

    init {
        games.forEachIndexed { index, game ->
            var position = Position.START
            val seen = HashSet<Long>()
            for (ply in 0..game.moves.size) {
                val key = position.key
                val next = game.moves.getOrNull(ply)
                if (seen.add(key)) byKey.getOrPut(key) { Node(index, ply) }.record(next, game.outcome, index)
                if (next != null) position = position.after(next)
            }
        }
        byKey.values.forEach { it.sort() }
    }

    operator fun get(key: Long): Node? = byKey[key]

    /** Moves that lead to a node. */
    fun path(node: Node): List<Move> = games[node.game].moves.take(node.ply)
}
