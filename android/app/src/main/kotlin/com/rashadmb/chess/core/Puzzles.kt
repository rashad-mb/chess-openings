package com.rashadmb.chess.core

import kotlin.math.abs
import kotlinx.serialization.Serializable

/** A position from the player's games in which one move is clearly best. */
@Serializable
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
        /** Winning chance by which the best move must beat every other move. */
        const val MARGIN = 6.0

        /** Another move that gives away less than this is accepted too. */
        const val TOLERANCE = 3.0

        /** Whether a position makes a good puzzle: one move stands out, the game is still open, and it isn't just taking back. */
        fun isInstructive(best: Move, score: Int, second: Int?, lastMove: Move?): Boolean {
            if (second == null || abs(score) > 400 || best.to == lastMove?.to) return false
            return Verdict.winChance(score) - Verdict.winChance(second) >= MARGIN
        }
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

/** A position that may become a puzzle. [played] is the player's most frequent move there. */
class Candidate(val path: List<Move>, val position: Position, val played: Move, val games: Int)

/**
 * Positions with the player to move from the openings they play most, most frequent first. They start at
 * move 4, where openings begin to differ, and end at move 15.
 */
fun GameTree.puzzleCandidates(book: OpeningBook, openings: Int = 5): List<Candidate> {
    val families = games.map { book.name(it.moves)?.family }
    val top = families.filterNotNull().groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(openings).mapTo(HashSet()) { it.key }

    val result = ArrayList<Candidate>()
    val seen = HashSet<Long>()
    for (index in games.indices.reversed()) {
        if (families[index] !in top) continue
        val moves = games[index].moves
        var position = Position.START
        moves.forEachIndexed { ply, move ->
            if (ply >= 6 && position.turn == side && seen.add(position.key)) {
                val node = this[position.key]
                val favourite = node?.branches?.firstOrNull()
                if (favourite != null) result.add(Candidate(moves.take(ply), position, favourite.move, node.tally.total))
            }
            position = position.after(move)
        }
    }
    // Equal counts keep the newest games first.
    return result.sortedByDescending { it.games }
}
