package com.rashadmb.chess.core

/** The same wrong move in the same opening, however the position came about. */
data class Lesson(
    val side: Side,
    val opening: String,
    /** Every position it happened in, costliest first. */
    val mistakes: List<Mistake>,
    /** When it last happened in a game, in seconds since 1970. */
    val latest: Long,
) {
    val main get() = mistakes[0]
    val id get() = "${side.ordinal}|$opening|${main.habit.move.uci}"
    val tally: Tally
        get() = mistakes.fold(Tally()) { sum, mistake ->
            val tally = mistake.habit.tally
            Tally(sum.win + tally.win, sum.draw + tally.draw, sum.loss + tally.loss)
        }
    val weight = mistakes.sumOf { it.weight }

    /** Learned once every position was solved after the last time it went wrong in a game. */
    fun isLearned(records: Map<String, PuzzleRecord>) = mistakes.all { mistake ->
        val record = records[mistake.habit.position.epd]
        record != null && record.streak > 0 && record.last > latest
    }

    companion object {
        /** Groups mistakes into lessons, costliest first. */
        fun group(mistakes: List<Mistake>, book: OpeningBook, trees: Map<Side, GameTree>): List<Lesson> = mistakes
            .groupBy { Triple(it.habit.side, book.name(it.habit.path)?.family ?: "Opening", it.habit.move) }
            .map { (key, items) ->
                val games = trees[key.first]?.games.orEmpty()
                val dates = items.flatMap { it.habit.games }.mapNotNull { games.getOrNull(it)?.date }
                Lesson(key.first, key.second, items.sortedWith(Mistake.costliestFirst), dates.maxOrNull() ?: 0)
            }
            .sortedWith(compareByDescending<Lesson> { it.weight }.thenBy { it.id })
    }
}
