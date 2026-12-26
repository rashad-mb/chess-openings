package com.rashadmb.chess.core

import kotlinx.serialization.Serializable

/** A position from the player's games with the move to find in it. */
data class Puzzle(
    val side: Side,
    /** Moves that lead to the position. */
    val path: List<Move>,
    val best: Move,
    /** What the player did in their games, when that was a mistake. */
    val mistake: Move?,
    /** How many games reached the position. */
    val games: Int,
    /** The position, so that every way of reaching it is the same puzzle. */
    val id: String = path.position.epd,
    /** Set when the opponent has just made a mistake that the player didn't punish. */
    val isChance: Boolean = false,
) {
    constructor(mistake: Mistake) : this(
        mistake.habit.side, mistake.habit.path, mistake.better, mistake.habit.move, mistake.habit.tally.total,
        mistake.habit.position.epd)

    constructor(chance: MissedChance) : this(
        chance.side, chance.path, chance.verdict.best, chance.move, chance.games.size, chance.position.epd, isChance = true)

    val position: Position get() = Position.of(id)!!

    companion object {
        /** Another move that gives away less than this is accepted too. */
        const val TOLERANCE = 3.0

        /** How many good moves solve a puzzle, one after the other. */
        const val MOVES = 3
    }
}

@Serializable
data class PuzzleRecord(
    /** Right answers in a row. */
    val streak: Int = 0,
    val misses: Int = 0,
    /** Seconds since 1970. */
    val last: Long = 0,
) {
    fun reviewed(correct: Boolean, now: Long) =
        if (correct) PuzzleRecord(streak + 1, misses, now) else PuzzleRecord(0, misses + 1, now)
}

/**
 * The next puzzle: missed ones come back after a few others, then new ones, taking turns between
 * the player's own mistakes and typical positions, and finally the ones solved longest ago.
 */
fun List<Puzzle>.next(records: Map<String, PuzzleRecord>, recent: List<String>): Puzzle? {
    val last = recent.takeLast(3)
    val open = filter { it.id !in last }
    val oldestFirst = compareBy<Puzzle> { records[it.id]?.last ?: 0 }

    open.filter { puzzle -> records[puzzle.id]?.let { it.streak == 0 && it.misses > 0 } == true }
        .minWithOrNull(oldestFirst)?.let { return it }

    val new = open.filter { it.id !in records }
    val wantsMistake = recent.size % 2 == 0
    (new.firstOrNull { (it.mistake != null) == wantsMistake } ?: new.firstOrNull())?.let { return it }

    return open.minWithOrNull(oldestFirst) ?: firstOrNull()
}
