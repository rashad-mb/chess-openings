package com.rashadmb.chess.core

import kotlin.math.abs

/** Mistakes that aren't part of a hole, costliest first: how often the player makes them, times what they cost. */
fun mistakes(moves: List<OwnMove>, verdicts: Map<String, Verdict>, holes: List<Hole>): List<Spot> {
    val known = holes.flatMapTo(HashSet()) { it.spots.map(Spot::id) }
    return moves.groupBy { it.id }.mapNotNull { (id, all) ->
        val verdict = verdicts[id] ?: return@mapNotNull null
        val first = all[0]
        if (verdict.best == first.move || verdict.cost < Holes.MISTAKE || abs(verdict.bestScore) > DECIDED || first.position.epd in known) return@mapNotNull null
        val games = all.distinctBy { it.game.url }.size
        Spot(first.game.side, first.game.moves.take(first.ply), first.move, games = games) to games * verdict.cost
    }.sortedWith(compareByDescending<Pair<Spot, Double>> { it.second }.thenBy { it.first.id }).map { it.first }.distinctBy { it.id }
}

/** Positions the player gets often and doesn't do well in, within a branch. */
fun GameTree.frequent(branch: List<Move> = emptyList(), limit: Int = 30): List<Spot> = nodes
    .filter { it.ply % 2 == side.ordinal && it.ply in FAMILIAR_PLY until OPENING && it.tally.total >= 3 }
    .sortedWith(compareByDescending<GameTree.Node> { it.tally.total * (1.05 - it.tally.score) }.thenBy { it.game }.thenBy { it.ply })
    .asSequence()
    .map { Spot(side, path(it), games = it.tally.total) }
    .filter { it.path.startsWith(branch) && it.path.position.legalMoves().isNotEmpty() }
    .take(limit).toList()

/** Where a position was lost before the move, there is little to learn. */
private const val DECIDED = 300

/** Whoever gets a position often knows the moves before this one. */
private const val FAMILIAR_PLY = 6

/** The positions that come up one after the other: the one on the board, and those after it. */
data class Queue(val spots: List<Spot>, val hole: String? = null) {
    /**
     * After the first position. One that was [missed] comes back after two others. When nothing is left, [refill] says what
     * follows.
     */
    fun next(missed: Boolean, refill: () -> Queue): Queue {
        val done = spots.firstOrNull() ?: return refill()
        var next = copy(spots = spots.drop(1))
        if (next.spots.isEmpty()) next = refill()
        if (!missed || next.spots.any { it.id == done.id }) return next
        val at = minOf(PAUSE, next.spots.size)
        return next.copy(spots = next.spots.take(at) + done + next.spots.drop(at))
    }

    companion object {
        /** So many other positions come before something missed returns. */
        const val PAUSE = 2

        /** So many positions of a hole are trained. */
        const val SPOTS = 4

        fun of(hole: Hole) = Queue(hole.spots.take(SPOTS), hole.id)
    }
}
