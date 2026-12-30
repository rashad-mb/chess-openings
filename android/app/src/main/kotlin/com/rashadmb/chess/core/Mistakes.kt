package com.rashadmb.chess.core

import kotlin.math.exp
import kotlinx.serialization.Serializable

/** What the engine says about one move in one position. Scores are centipawns for the player who moves. */
@Serializable
data class Verdict(
    val best: Move,
    val bestScore: Int,
    val playedScore: Int,
    /** False in verdicts saved before version 1.1.1, which didn't say. */
    val isCareful: Boolean = false,
) {
    /** Percentage points of winning chance given away. */
    val cost get() = maxOf(0.0, winChance(bestScore) - winChance(playedScore))

    /**
     * Whether the cost can be relied on where moves count from [doubt] on: the quick search is off by up to 4 points.
     * Moves that cost as much as a mistake have always been searched carefully.
     */
    fun isSettled(doubt: Double) = isCareful || cost < doubt || cost >= Mistake.THRESHOLD

    companion object {
        /** The key under which the verdict on a move is saved. */
        fun id(move: Move, position: Position) = "${position.epd}|${move.uci}"

        fun winChance(centipawns: Int) = 100 / (1 + exp(-0.00368208 * centipawns))
    }
}

/** A move the player has chosen in the opening, with everything needed to judge it. */
data class Habit(
    val side: Side,
    val path: List<Move>,
    val position: Position,
    val move: Move,
    val tally: Tally,
    val games: List<Int>,
) {
    /** Same on every launch; also the key of the saved verdict. */
    val id = Verdict.id(move, position)
}

/** A slightly inferior move that has kept winning over many games is a style, not a failure. */
fun Tally.worksInPractice(verdict: Verdict) = verdict.cost < 2 * Mistake.THRESHOLD && total >= 20 && score > 0.5

data class Mistake(val habit: Habit, val reason: Reason) {
    sealed interface Reason {
        data class BadMove(val verdict: Verdict) : Reason
        data class LeftRepertoire(val expected: Move) : Reason
    }

    val id get() = habit.id
    val better: Move
        get() = when (reason) {
            is Reason.BadMove -> reason.verdict.best
            is Reason.LeftRepertoire -> reason.expected
        }
    val weight: Double
        get() = when (reason) {
            is Reason.BadMove -> habit.tally.total * reason.verdict.cost
            is Reason.LeftRepertoire -> habit.tally.total * THRESHOLD
        }

    companion object {
        /** Winning chance a move must give away to count as bad. */
        const val THRESHOLD = 6.0

        /** Only the first 12 moves count as the opening. */
        const val PLIES = 24

        val costliestFirst = compareByDescending<Mistake> { it.weight }.thenBy { it.id }
    }
}

/**
 * The player's own moves, most played first. Moves that they avoided in the last three visits count as fixed and are
 * left out.
 */
fun GameTree.habits(minimum: Int): List<Habit> = nodes
    .filter { it.ply < Mistake.PLIES && it.ply % 2 == side.ordinal }
    .flatMap { node ->
        val branches = node.branches.filter {
            it.tally.total >= minimum && (node.recent.size < 3 || it.move in node.recent)
        }
        if (branches.isEmpty()) return@flatMap emptyList()
        val path = path(node)
        val position = path.position
        branches.map { Habit(side, path, position, it.move, it.tally, it.games) }
    }
    .sortedWith(compareByDescending<Habit> { it.tally.total }.thenBy { it.id })

/** Mistakes, costliest first. A move in the repertoire is the player's choice, so it never counts. */
fun mistakes(habits: List<Habit>, verdicts: Map<String, Verdict>, repertoire: Repertoire): List<Mistake> = habits
    .mapNotNull { habit ->
        val known = repertoire.answers(habit.position.key)
        if (known.any { it.move == habit.move }) return@mapNotNull null
        // Where the repertoire already has an answer, show that one instead of the engine's.
        known.firstOrNull()?.let { return@mapNotNull Mistake(habit, Mistake.Reason.LeftRepertoire(it.move)) }
        val verdict = verdicts[habit.id] ?: return@mapNotNull null
        val isBad = verdict.best != habit.move && verdict.cost >= Mistake.THRESHOLD && !habit.tally.worksInPractice(verdict)
        if (isBad) Mistake(habit, Mistake.Reason.BadMove(verdict)) else null
    }
    .sortedWith(Mistake.costliestFirst)

data class OpeningResult(
    val side: Side,
    val name: String,
    val tally: Tally,
    /** How many of the games are from the last year of play. */
    val recent: Int,
    /** Shortest way into the opening. */
    val path: List<Move>,
) {
}

/** How the player does in each opening family, most played first. */
fun GameTree.openingResults(book: OpeningBook): List<OpeningResult> {
    val year = (games.maxOfOrNull { it.date } ?: 0) - 365 * 86_400
    val found = HashMap<String, OpeningResult>()
    for (game in games) {
        var position = Position.START
        var family: String? = null
        val entry = HashMap<String, Int>()
        game.moves.forEachIndexed { ply, move ->
            position = position.after(move)
            val name = book[position.key]?.family ?: return@forEachIndexed
            family = name
            entry.putIfAbsent(name, ply + 1)
        }
        val name = family ?: continue
        val path = game.moves.take(entry.getValue(name))
        val item = found[name] ?: OpeningResult(side, name, Tally(), 0, path)
        found[name] = item.copy(
            tally = item.tally + game.outcome, recent = item.recent + if (game.date > year) 1 else 0,
            path = if (path.size < item.path.size) path else item.path)
    }
    return found.values
        .sortedWith(compareByDescending<OpeningResult> { it.tally.total }.thenBy { it.name })
}
