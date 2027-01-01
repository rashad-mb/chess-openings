package com.rashadmb.chess.core

import kotlinx.serialization.Serializable

/** One answer by the opponent, learned in a small game from the first move. */
class Lesson(
    val side: Side,
    /** The opponent's move this is about, and what happens with it. */
    val name: String,
    val title: String,
    /** So many of 100 players rated 400 to 1000 play it. Null where too few games reach the position. */
    val share: Int?,
    /** The opponent's move stands after so many others. */
    val ply: Int,
    val line: List<Move>,
    /** What comes after the line. */
    val plan: List<Move>,
    val planText: String,
) {
    /**
     * What the player does in one position. [goal] is said before the move, without giving it away, and [reason] after it,
     * with [arrows] for what it does. [other] is about another good move here, where the usual words don't fit.
     */
    data class Step(val goal: String, val reason: String, val arrows: List<Move>, val other: String?)

    val id = id(line)

    /** Whether a position in which the player goes wrong is on the way of this lesson. */
    fun covers(spot: Spot) = spot.side == side && spot.path.size < line.size && line.startsWith(spot.path)

    companion object {
        /** The name of a position on the way, under which a step is known. */
        fun id(path: List<Move>) = path.joinToString(" ") { it.uci }
    }
}

/** An opening to learn, in chapters of lessons. [start] are the moves that make it. */
class Course(val name: String, val side: Side, val start: List<Move>, val chapters: List<Chapter>) {
    class Chapter(val name: String, val title: String, val lessons: List<Lesson>)

    val lessons = chapters.flatMap { it.lessons }

    /** The next one to learn or to repeat without help, or null when all are done. */
    fun next(learning: Learning): Lesson? = lessons.firstOrNull { learning.state(it) != Learning.State.KNOWN }

    /**
     * How much of the opening is the player's own, from 0 to 1: half a share for a lesson learned, a full one for a lesson
     * done without help.
     */
    fun share(learning: Learning): Double = lessons.sumOf { learning.state(it).ordinal / 2.0 } / maxOf(1, lessons.size)

    /** The answers, each as often as real players give it. */
    fun drawn(random: Double): Lesson {
        val weights = lessons.map { (it.share ?: 5) + 1.0 }
        var left = random * weights.sum()
        for ((lesson, weight) in lessons zip weights) {
            left -= weight
            if (left <= 0) return lesson
        }
        return lessons.last()
    }

    /** The lesson in which a mistake belongs: the first one that gets to its position. */
    fun lesson(spot: Spot): Lesson? = lessons.firstOrNull { it.covers(spot) && spot.path.size > it.ply } ?: lessons.firstOrNull { it.covers(spot) }
}

/** What the player has learned. [steps] are the moves they have found without help, by the way to them. */
@Serializable
data class Learning(private val lessons: Map<String, State> = emptyMap(), private val steps: Set<String> = emptySet()) {
    enum class State { NEW, LEARNED, KNOWN }

    fun state(lesson: Lesson) = lessons[lesson.id] ?: State.NEW
    fun knows(path: List<Move>) = Lesson.id(path) in steps
    fun reach(state: State, lesson: Lesson) = if (state > state(lesson)) copy(lessons = lessons + (lesson.id to state)) else this
    fun learn(path: List<Move>) = copy(steps = steps + Lesson.id(path))
}

/** One of the small games a lesson consists of. [isGuided]: with a goal before every new move. Otherwise the player finds all moves alone. */
data class LessonGame(val lesson: Lesson, val isGuided: Boolean)

/**
 * All openings to learn. Resources/lessons.tsv has them in a form that is easy to read and change:
 *   opening  name  side  its moves
 *   chapter  name  title
 *   lesson   name  title  share  ply  line  plan  plan in words
 *   move     line up to it  goal  reason  arrows  about other good moves
 */
class Courses(tsv: String) {
    val all: List<Course>
    private val steps = HashMap<String, Lesson.Step>()

    init {
        class Draft(val name: String, val title: String) { val lessons = ArrayList<Lesson>() }

        val found = ArrayList<Course>()
        var head: List<String>? = null
        val chapters = ArrayList<Draft>()
        fun side() = if (head!![2] == "White") Side.WHITE else Side.BLACK
        fun close() = head?.let { f -> found.add(Course(f[1], side(), moves(f[3]), chapters.map { Course.Chapter(it.name, it.title, it.lessons) })) }
        for (line in tsv.lineSequence()) {
            val f = line.split('\t')
            when (f[0]) {
                "opening" -> {
                    close()
                    head = f
                    chapters.clear()
                }
                "chapter" -> chapters.add(Draft(f[1], f[2]))
                "lesson" -> chapters.last().lessons.add(
                    Lesson(side(), f[1], f[2], f[3].toInt().takeIf { it > 0 }, f[4].toInt(), moves(f[5]), squares(f[6]), f[7]))
                "move" -> steps[Lesson.id(moves(f[1]))] = Lesson.Step(f[2], f[3], squares(f.getOrElse(4) { "" }), f.getOrNull(5))
            }
        }
        close()
        all = found
    }

    private fun moves(text: String): List<Move> {
        var position = Position.START
        return text.split(' ').mapNotNull { san -> position.move(san)?.also { position = position.after(it) } }
    }

    private fun squares(text: String) = text.split(' ').mapNotNull(Move::of)

    operator fun get(name: String?): Course? = all.firstOrNull { it.name == name }

    /** [path] ends with the player's move. */
    fun step(path: List<Move>): Lesson.Step? = steps[Lesson.id(path)]

    fun of(lesson: Lesson): Course? = all.firstOrNull { lesson in it.lessons }

    /**
     * The games of a lesson. First one in which the player learns the answer, then others without help, in which an answer
     * learned earlier may come as well. [random] are two numbers from 0 to 1.
     */
    fun games(lesson: Lesson, learning: Learning, random: Pair<Double, Double>): List<LessonGame> {
        val course = of(lesson)
        val old = course?.lessons.orEmpty().filter { it !== lesson && learning.state(it) != Learning.State.NEW }
        // Answers from the same chapter look alike, so they come first.
        val near = old.filter { item -> course!!.chapters.any { item in it.lessons && lesson in it.lessons } }
        val pool = near.ifEmpty { old }
        val games = arrayListOf(LessonGame(lesson, false))
        if (pool.isNotEmpty()) {
            games.add(if (random.second < 0.5) 0 else 1, LessonGame(pool[minOf(pool.lastIndex, (random.first * pool.size).toInt())], false))
        }
        return if (learning.state(lesson) == Learning.State.NEW) listOf(LessonGame(lesson, true)) + games else games
    }

    /** What the player has learned with one color. */
    fun learned(side: Side, learning: Learning): List<Lesson> =
        all.filter { it.side == side }.flatMap { it.lessons }.filter { learning.state(it) != Learning.State.NEW }

    /**
     * A position early in the game that the player gets often, does badly in and has no steady answer to. [course] fills it,
     * beginning with [lesson]. [tried] is how its move has done for the player so far, or null if they have hardly played it.
     */
    data class Gap(val path: List<Move>, val tally: Tally, val course: Course, val lesson: Lesson, val tried: Tally?)

    /** The gaps with one color, those that cost the most points first. */
    fun gaps(tree: GameTree, learning: Learning): List<Gap> {
        val learned = learned(tree.side, learning)
        fun leads(lesson: Lesson, path: List<Move>) = lesson.line.size > path.size && lesson.line.startsWith(path)
        return tree.nodes.mapNotNull { node ->
            val tally = node.tally
            if (node.ply % 2 != tree.side.ordinal || node.ply !in 1..LATEST || tally.total < MANY || tally.score >= 0.5 ||
                (node.branches.firstOrNull()?.tally?.total ?: 0) >= STEADY * tally.total) return@mapNotNull null
            val path = tree.path(node)
            if (learned.any { leads(it, path) }) return@mapNotNull null
            all.filter { it.side == tree.side }.mapNotNull { course ->
                val lesson = course.lessons.firstOrNull { learning.state(it) == Learning.State.NEW && leads(it, path) } ?: return@mapNotNull null
                val move = course.lessons.first { leads(it, path) }.line[path.size]
                Gap(path, tally, course, lesson, node.branches.firstOrNull { it.move == move }?.tally?.takeIf { it.total > 2 })
                // Without games to go by, an opening that is tried out does worse than one that works.
            }.maxByOrNull { it.tried?.score ?: 0.2 }
        }.sortedWith(compareByDescending<Gap> { it.tally.total * (1 - it.tally.score) }.thenBy { Lesson.id(it.path) })
    }

    private companion object {
        /** Whoever plays one move so often has an answer. */
        const val STEADY = 0.6
        const val MANY = 8
        const val LATEST = 7
    }
}
