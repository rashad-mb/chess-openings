package com.rashadmb.chess.core

import kotlinx.serialization.Serializable

/** A move the player has chosen in the opening, with everything needed to judge it. */
class Habit(val side: Side, val path: List<Move>, val position: Position, val move: Move, val tally: Tally, val latest: Game) {
    /** Same on every launch; also the key of the saved verdict. */
    val id = Verdict.id(move, position)
}

/** The player's own moves, most played first. Moves they avoided in the last three visits count as fixed and are left out. */
fun GameTree.habits(): List<Habit> = nodes
    .filter { it.ply < OPENING && it.ply % 2 == side.ordinal }
    .flatMap { node ->
        val branches = node.branches.filter { node.recent.size < 3 || it.move in node.recent }
        if (branches.isEmpty()) return@flatMap emptyList()
        val path = path(node)
        val position = path.position
        branches.map { Habit(side, path, position, it.move, it.tally, games[it.games.last()]) }
    }
    .sortedWith(compareByDescending<Habit> { it.tally.total }.thenBy { it.id })

/** A position to train: the player is to move after [path]. */
@Serializable
data class Moment(
    val side: Side,
    val path: List<Move>,
    val reason: Reason,
    /** What the player did here in their games. */
    val move: Move? = null,
    val games: Int = 1,
    /** Share of these games won, from 0 to 1. Only for [Reason.FREQUENT]. */
    val won: Double = 0.0,
    /** The latest of these games: when, in seconds since 1970, and how it ended. */
    val date: Long = 0,
    val outcome: Outcome = Outcome.DRAW,
    /** What it is worth to train this, for the order. */
    val weight: Double = 0.0,
) {
    enum class Reason {
        /** The player's move there loses something. */
        MISTAKE,
        /** The player went wrong there in training. */
        SLIP,
        /** The player is there often. */
        FREQUENT,
        /** Picked by the player, from a game or a branch. */
        PICKED,
    }

    /** The same for every way into the position. */
    val id by lazy(LazyThreadSafetyMode.PUBLICATION) { path.position.epd }

    companion object {
        /**
         * Winning chance a move must give away to be worth training. Below that the engine often only dislikes a style,
         * such as a slow setup.
         */
        const val COST = 15.0

        /** Without this many moves on the board, there is nothing to find out yet. */
        const val FIRST_PLY = 3

        /** Whoever gets a position often knows the moves before this one, so earlier positions come last. */
        private const val FAMILIAR_PLY = 8

        /** Where a position was lost before the move, or is still won after it, there is little to learn. */
        private const val DECIDED = 350

        /** Mistakes, costliest first: how often the player makes them, times what they cost. */
        fun mistakes(habits: List<Habit>, verdicts: Map<String, Verdict>): List<Moment> = habits.mapNotNull { habit ->
            val verdict = verdicts[habit.id] ?: return@mapNotNull null
            if (verdict.best == habit.move || verdict.cost < COST || habit.path.size < FIRST_PLY || verdict.bestScore < -DECIDED ||
                verdict.playedScore > DECIDED) return@mapNotNull null
            Moment(
                habit.side, habit.path, Reason.MISTAKE, habit.move, habit.tally.total, 0.0, habit.latest.date, habit.latest.outcome,
                habit.tally.total * verdict.cost)
        }.distinctBest()

        /** Of two mistakes in one position, the costlier one. */
        private fun List<Moment>.distinctBest() = sortedWith(compareByDescending<Moment> { it.weight }.thenBy { it.id }).distinctBy { it.id }

        /** Positions the player gets often and doesn't do well in, within a branch. */
        fun frequent(tree: GameTree, branch: List<Move> = emptyList(), limit: Int = 30): List<Moment> = tree.nodes
            .filter { it.ply % 2 == tree.side.ordinal && it.ply in FIRST_PLY until OPENING && it.tally.total >= 3 }
            .map { it to it.tally.total * (1.05 - it.tally.score) * if (it.ply < FAMILIAR_PLY) 0.001 else 1.0 }
            .sortedWith(compareByDescending<Pair<GameTree.Node, Double>> { it.second }.thenBy { it.first.game }.thenBy { it.first.ply })
            .asSequence()
            .map { (node, weight) -> Moment(tree.side, tree.path(node), Reason.FREQUENT, null, node.tally.total, node.tally.won, weight = weight) }
            .filter { it.path.startsWith(branch) && it.path.position.legalMoves().isNotEmpty() }
            .take(limit).toList()
    }
}

fun List<Move>.startsWith(other: List<Move>) = size >= other.size && subList(0, other.size) == other

/** A branch the player trains on its own. */
data class Branch(val side: Side, val path: List<Move>, val name: String) {
    operator fun contains(moment: Moment) = moment.side == side && moment.path.startsWith(path)
}

/**
 * Which game comes next. The costliest mistake comes first, and what was missed comes back two games later. What was
 * solved rests until everything else has been solved too. It never changes; edits return a new one.
 */
@Serializable
data class Schedule(
    /** Games played so far. */
    private val turn: Int = 0,
    private val solved: Set<String> = emptySet(),
    private val missed: List<Missed> = emptyList(),
    /** Passed over without a move, oldest first. */
    private val skipped: List<String> = emptyList(),
) {
    @Serializable
    data class Missed(val moment: Moment, val due: Int)

    /** Ends a game. [slips] are positions after the first one in which the player went wrong. */
    fun closed(moment: Moment, isMissed: Boolean, isSolved: Boolean, slips: List<Moment>): Schedule {
        val now = turn + 1
        val back = (slips + listOfNotNull(moment.takeIf { isMissed })).map { Missed(it, now + PAUSE) }
        val ids = back.mapTo(HashSet()) { it.moment.id } + moment.id
        return copy(
            turn = now,
            solved = if (isMissed) solved - moment.id else if (isSolved) solved + moment.id else solved,
            missed = (back + missed.filter { it.moment.id !in ids }).take(KEPT),
            skipped = skipped - moment.id)
    }

    fun skipped(moment: Moment) = copy(skipped = skipped - moment.id + moment.id)

    /** The next of [moments], which are in the order of their weight, and the schedule to go on with. */
    fun next(moments: List<Moment>, after: Moment?, branch: Branch?): Pair<Moment?, Schedule> {
        val waiting = missed.filter { branch == null || it.moment in branch }
        val known = missed.mapTo(HashSet()) { it.moment.id }
        waiting.filter { it.due <= turn && it.moment.id != after?.id }.minByOrNull { it.due }?.let { return it.moment to this }
        val open = moments.filter { it.id !in known && it.id !in solved && it.id != after?.id }
        open.firstOrNull { it.id !in skipped }?.let { return it to this }
        open.minByOrNull { skipped.indexOf(it.id) }?.let { return it to this }
        waiting.filter { it.moment.id != after?.id }.minByOrNull { it.due }?.let { return it.moment to this }
        // Everything is solved, so it starts again.
        val ids = moments.mapTo(HashSet()) { it.id }
        val first = moments.firstOrNull { it.id != after?.id } ?: moments.firstOrNull() ?: after
        return first to copy(solved = solved - ids)
    }

    companion object {
        /** So many other games come before something missed returns. */
        const val PAUSE = 2
        private const val KEPT = 40
    }
}
