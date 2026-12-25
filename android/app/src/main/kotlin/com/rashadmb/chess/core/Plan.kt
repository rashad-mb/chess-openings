package com.rashadmb.chess.core

/** Something in an opening that costs the player points, with the positions to practise it in. */
data class Fix(val opening: String, val source: Source, val puzzles: List<Puzzle>, val weight: Double) {
    sealed interface Source {
        /** A mistake the player repeats. */
        data class Repeated(val lesson: Lesson) : Source

        /** An opponent's mistake that the player lets go. */
        data class Missed(val chance: MissedChance) : Source

        /** An opponent's move that the player has no answer to. */
        data class Unanswered(val gap: Repertoire.Gap) : Source
    }

    val puzzle get() = puzzles[0]

    /** How many games it happened in. */
    val count: Int
        get() = when (source) {
            is Source.Repeated -> source.lesson.tally.total
            is Source.Missed -> source.chance.games.size
            is Source.Unanswered -> source.gap.tally.total
        }

    companion object {
        /** A bad score has many causes, so an unanswered move only gets the blame for this many percentage points. */
        private const val BLAME = 15.0

        /**
         * Everything there is to fix with one color, costliest first. [answers] holds the best move for positions
         * without an answer. What was practised and hasn't happened again is left out.
         */
        fun find(
            lessons: List<Lesson>, chances: List<MissedChance>, gaps: List<Repertoire.Gap>, answers: Map<String, Move>,
            records: Map<String, PuzzleRecord>, book: OpeningBook,
        ): List<Fix> {
            fun family(path: List<Move>) = book.name(path)?.family ?: "Opening"
            val result = ArrayList<Fix>()
            // One position is one problem, even when it shows in more than one way.
            val seen = HashSet<String>()
            for (lesson in lessons) {
                val puzzles = lesson.mistakes.map { Puzzle(it) }
                seen += puzzles.map { it.id }
                if (!lesson.isLearned(records)) result += Fix(lesson.opening, Source.Repeated(lesson), puzzles, lesson.weight)
            }
            for (chance in chances) {
                if (!seen.add(chance.position.epd) || chance.isLearned(records)) continue
                result += Fix(family(chance.path), Source.Missed(chance), listOf(Puzzle(chance)), chance.weight)
            }
            for (gap in gaps) {
                val loss = minOf((0.5 - gap.tally.score) * 100, BLAME)
                val position = gap.path.position
                val answer = answers[position.epd]
                if (loss <= 0 || answer == null || !seen.add(position.epd)) continue
                val puzzle = Puzzle(position.turn, gap.path, answer, null, gap.tally.total, position.epd)
                result += Fix(family(gap.path), Source.Unanswered(gap), listOf(puzzle), loss * gap.tally.total)
            }
            return result.sortedWith(compareByDescending<Fix> { it.weight }.thenBy { it.puzzle.id })
        }
    }
}

/** One opening with what to do in it. */
data class OpeningPlan(
    val side: Side,
    val name: String,
    /** How the games with it went. */
    val tally: Tally,
    /** Shortest way into the opening. */
    val path: List<Move>,
    /** Only the costliest few, so that there is always a clear next step. */
    val fixes: List<Fix>,
) {
    val weight = fixes.sumOf { it.weight }

    companion object {
        const val FIXES = 3

        /** All openings the player has games or lines in: first those that cost the most points, then the most played. */
        fun all(side: Side, results: List<OpeningResult>, fixes: List<Fix>, lines: Map<String, List<List<Move>>>): List<OpeningPlan> {
            val played = results.associateBy { it.name }
            val byName = fixes.groupBy { it.opening }
            return (played.keys + byName.keys + lines.keys).map { name ->
                val top = byName[name].orEmpty().take(FIXES)
                val path = played[name]?.path ?: top.firstOrNull()?.puzzle?.path ?: lines[name].orEmpty().first()
                OpeningPlan(side, name, played[name]?.tally ?: Tally(), path, top)
            }.sortedWith(
                compareByDescending<OpeningPlan> { it.weight }.thenByDescending { it.tally.total }.thenBy { it.name })
        }
    }
}

/**
 * A few lines to play next: those that lead through the positions in [through] first, then those the player's games
 * follow the longest. Lines with moves the player doesn't know yet come before the others.
 */
fun Repertoire.linesToPlay(lines: List<List<Move>>, tree: GameTree, through: Set<Long>, count: Int = 3): List<List<Move>> {
    class Ranked(val line: List<Move>) {
        val isKnown = answersIn(line).all { it.card!!.isKnown }
        val hasFix: Boolean
        val games: Int

        init {
            var position = Position.START
            var hasFix = false
            var games = 0
            for (move in line) {
                if (position.key in through) hasFix = true
                position = position.after(move)
                games += tree[position.key]?.tally?.total ?: 0
            }
            this.hasFix = hasFix
            this.games = games
        }
    }
    return lines.map { Ranked(it) }
        .sortedWith(compareBy<Ranked> { it.isKnown }.thenByDescending { it.hasFix }.thenByDescending { it.games })
        .take(count).map { it.line }
}

/**
 * Positions the player often gets, each with their answer: from the repertoire, otherwise the move they usually play,
 * or the engine's when that one is bad. Most frequent first. Needs no new engine work.
 */
fun answerPuzzles(habits: List<Habit>, verdicts: Map<String, Verdict>, repertoire: Repertoire): List<Puzzle> = habits
    .filter { it.path.isNotEmpty() }
    .groupBy { it.position.epd }
    .mapNotNull { (epd, group) ->
        val favourite = group.maxBy { it.tally.total }
        val verdict = verdicts[favourite.id]
        val isBad = verdict != null && verdict.best != favourite.move && verdict.cost >= Mistake.THRESHOLD
        val best = repertoire.answers(favourite.position.key).firstOrNull()?.move
            ?: (if (isBad) verdict!!.best else if (verdict != null) favourite.move else return@mapNotNull null)
        val mistake = favourite.move.takeIf { isBad && it != best }
        Puzzle(favourite.side, favourite.path, best, mistake, group.sumOf { it.tally.total }, epd)
    }
    .sortedWith(compareByDescending<Puzzle> { it.games }.thenBy { it.path.size }.thenBy { it.id })

/** Where the player's games often get to and then part ways, most frequent first. For playing on. */
fun GameTree.frequentPositions(minimum: Int = maxOf(2, games.size / 300), limit: Int = 40): List<List<Move>> = nodes
    .filter { node ->
        node.ply in 6..Mistake.PLIES && node.tally.total >= minimum && node.branches.none { it.tally.total >= minimum }
    }
    .sortedWith(compareByDescending<GameTree.Node> { it.tally.total }.thenByDescending { it.game }.thenBy { it.ply })
    .take(limit).map(::path)
