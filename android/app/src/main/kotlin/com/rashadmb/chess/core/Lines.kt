package com.rashadmb.chess.core

/** One line of an opening, as the player sees and practises it. */
data class OpeningLine(
    val path: List<Move>,
    val status: Status,
    /** Whether it ends with a position the player still has to find the answer to. */
    val isOpen: Boolean,
    /** What goes wrong in the player's games on the way, by position. */
    val puzzles: Map<Long, Puzzle>,
    /** How many games have got to where the line leaves the others of its opening. */
    val games: Int,
) {
    /** In the order they are practised. */
    enum class Status {
        /** Something in it went wrong, in a game or the last time it was practised. */
        SHAKY,

        /** The opponent's last move has no answer. */
        MISSING,

        /** Not practised to the end yet. */
        NEW,
        KNOWN,
    }

    /** What goes wrong first, with the number of the move. */
    val problem: Pair<Puzzle, Int>? get() = puzzles.values.minByOrNull { it.path.size }?.let { it to it.path.size / 2 + 1 }

    companion object {
        /** Only the costliest problems that no line leads to are worth a line of their own. */
        private const val EXTRAS = 3

        /**
         * All lines of one color by opening, weakest first. [gaps] are the opponents' moves without an answer, [fixes]
         * everything that costs the player points, and [answers] the best moves for positions without one.
         */
        fun all(
            repertoire: Repertoire, tree: GameTree, gaps: List<Repertoire.Gap>, fixes: List<Fix>, answers: Map<String, Move>,
            records: Map<String, PuzzleRecord>, book: OpeningBook,
        ): Map<String, List<OpeningLine>> {
            class Draft(val path: List<Move>, val isOpen: Boolean) {
                val puzzles = HashMap<Long, Puzzle>()
            }

            val drafts = HashMap<String, ArrayList<Draft>>()
            fun draft(opening: String, path: List<Move>, isOpen: Boolean) =
                Draft(path, isOpen).also { drafts.getOrPut(opening, ::ArrayList).add(it) }

            // A problem belongs to one line only, the most played one: otherwise it would show in all that share it.
            val stored = repertoire.lines()
            val home = HashMap<Long, Pair<Draft, Int>>()
            for (line in stored) {
                val item = draft(book.name(line)?.family ?: "Other", line, isOpen = false)
                val games = played(line, tree)
                var position = Position.START
                for (move in line) {
                    if (position.turn == repertoire.side && games > (home[position.key]?.second ?: -1)) home[position.key] = item to games
                    position = position.after(move)
                }
            }
            val open = HashMap<Long, Draft>()
            for (gap in gaps) {
                val position = gap.path.position
                if (position.key in open) continue
                val item = draft(book.name(gap.path)?.family ?: "Other", gap.path, isOpen = true)
                open[position.key] = item
                answers[position.epd]?.let { item.puzzles[position.key] = Puzzle(repertoire.side, gap.path, it, null, gap.tally.total, position.epd) }
            }
            val extras = HashMap<String, Int>()
            for (fix in fixes) {
                if (fix.source is Fix.Source.Unanswered) continue
                val puzzles = fix.waiting(records).associateBy { it.position.key }
                var isPlaced = false
                for ((key, puzzle) in puzzles) {
                    // The repertoire's own move is the one to learn, whatever the engine prefers.
                    val item = open[key] ?: home[key]?.first?.takeIf { repertoire.contains(puzzle.best, key) } ?: continue
                    item.puzzles[key] = puzzle
                    isPlaced = true
                }
                val (key, puzzle) = puzzles.entries.firstOrNull() ?: continue
                if (isPlaced || extras.merge(fix.opening, 1, Int::plus)!! > EXTRAS) continue
                draft(fix.opening, puzzle.path, isOpen = true).puzzles[key] = puzzle
            }

            return drafts.mapValues { (_, items) ->
                val forks = forks(items.map { it.path })
                items.mapIndexed { i, item ->
                    val cards = repertoire.answersIn(item.path).map { it.card!! }
                    val isGap = open[item.path.position.key] === item
                    val status = when {
                        isGap -> Status.MISSING
                        item.puzzles.isNotEmpty() || cards.any { !it.isKnown && it.misses > 0 } -> Status.SHAKY
                        cards.any { !it.isKnown } -> Status.NEW
                        else -> Status.KNOWN
                    }
                    val games = tree[item.path.take(forks[i].lastOrNull() ?: item.path.size).position.key]?.tally?.total ?: 0
                    OpeningLine(item.path, status, item.isOpen, item.puzzles, games)
                }.sortedWith(compareBy<OpeningLine> { it.status }.thenByDescending { it.games })
            }
        }

        /** How many games follow a line, counted at every move. */
        private fun played(line: List<Move>, tree: GameTree): Int {
            var position = Position.START
            return line.sumOf { move ->
                position = position.after(move)
                tree[position.key]?.tally?.total ?: 0
            }
        }

        /** For each path, after how many moves it has just left some of the others. */
        fun forks(paths: List<List<Move>>): List<List<Int>> = paths.map { path ->
            paths.mapNotNullTo(sortedSetOf()) { other ->
                val shared = path.zip(other).takeWhile { (a, b) -> a == b }.size
                (shared + 1).takeIf { shared < path.size }
            }.toList()
        }
    }
}

/** The positions of a problem that haven't been solved since it last went wrong. */
fun Fix.waiting(records: Map<String, PuzzleRecord>): List<Puzzle> {
    val lesson = (source as? Fix.Source.Repeated)?.lesson ?: return puzzles
    return puzzles.filterNot { puzzle -> records[puzzle.id]?.let { it.streak > 0 && it.last > lesson.latest } == true }
}

/** Lines that begin with the same moves, up to one of the opponent's. */
data class LineGroup(
    /** The moves the lines share. */
    val path: List<Move>,
    /** The lengths of [path] at which the group leaves others, or its whole length when there are none. */
    val heads: List<Int>,
    /** How many games have begun like this. */
    val games: Int,
    val rows: List<Row>,
) {
    /** [forks] are the lengths of the line at which it leaves others of the group. */
    data class Row(val line: OpeningLine, val forks: List<Int>)

    companion object {
        private const val ROWS = 6
        private const val GROUPS = 12

        /** Splits the lines of an opening by the moves they begin with, until the groups are short enough to read. */
        fun of(lines: List<OpeningLine>, tree: GameTree): List<LineGroup> {
            class Part(val head: Int, val items: List<OpeningLine>) {
                /** The number of moves they share. */
                val shared = items.minOf { item -> item.path.zip(items[0].path).takeWhile { (a, b) -> a == b }.size }

                /** One line can end where others go on. */
                val canSplit = items.size > 1 && items.all { it.path.size > shared }
                fun split() = items.groupBy { it.path[shared] }.values.map { Part(shared + 1, it) }
            }
            if (lines.isEmpty()) return emptyList()
            val parts = arrayListOf(Part(0, lines))
            while (true) {
                val (part, split) = parts.filter { it.canSplit && it.items.size > ROWS }.sortedByDescending { it.items.size }
                    .map { it to it.split() }.firstOrNull { (_, split) -> parts.size - 1 + split.size <= GROUPS } ?: break
                parts.remove(part)
                parts += split
            }
            val heads = OpeningLine.forks(parts.map { it.items[0].path.take(it.head) })
            return parts.mapIndexed { index, part ->
                val path = part.items[0].path.take(part.shared)
                val head = if (part.head == 0) part.shared else part.head
                val forks = OpeningLine.forks(part.items.map { it.path })
                LineGroup(path, heads[index].ifEmpty { listOf(head) }, tree[path.take(head).position.key]?.tally?.total ?: 0, part.items.mapIndexed { i, line -> Row(line, forks[i]) })
            }.sortedByDescending { it.games }
        }
    }
}
