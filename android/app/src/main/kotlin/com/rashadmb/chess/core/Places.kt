package com.rashadmb.chess.core

/** A drawing of a place at night, made by tools/places/export.js, which also describes the format. */
class PlaceDrawing(val openings: List<String>, val crop: List<Float>, val items: List<Item>) {
    sealed interface Item {
        /** Items that move together. */
        class Group(
            val matrix: List<Float>, val pivotX: Float, val pivotY: Float, val duration: Float, val delay: Float,
            val alternates: Boolean, val isLinear: Boolean, val frames: List<Frame>, val items: List<Item>, val clip: String?,
        ) : Item {
            /** Where the group is after some seconds. */
            fun frame(seconds: Float): Frame {
                if (duration <= 0 || frames.size == 1) return frames[0]
                val turns = (seconds - delay) / duration
                var time = turns - kotlin.math.floor(turns)
                if (alternates && kotlin.math.floor(turns).toInt() % 2 != 0) time = 1 - time
                val next = frames.indexOfFirst { it.time > time }
                if (next < 0) return frames.last()
                if (next == 0) return frames[0]
                val a = frames[next - 1]
                val b = frames[next]
                val part = (time - a.time) / (b.time - a.time)
                return a.mix(b, if (isLinear) part else part * part * (3 - 2 * part))
            }
        }

        /** [width] is null for a filled shape, otherwise that of its line. */
        class Shape(val paint: Paint, val opacity: Float, val width: Float?, val path: String) : Item

        /** Windows light up in the order of their numbers. */
        class Window(val number: Int, val path: String) : Item

        /** What a lit window throws on the water. */
        class Shine(val number: Int, val opacity: Float, val path: String) : Item
    }

    data class Frame(
        val time: Float, val x: Float, val y: Float, val degrees: Float, val scaleX: Float, val scaleY: Float, val skew: Float, val opacity: Float,
    ) {
        fun mix(b: Frame, part: Float): Frame {
            fun mix(a: Float, b: Float) = a + (b - a) * part
            return Frame(
                mix(time, b.time), mix(x, b.x), mix(y, b.y), mix(degrees, b.degrees), mix(scaleX, b.scaleX), mix(scaleY, b.scaleY),
                mix(skew, b.skew), mix(opacity, b.opacity))
        }
    }

    /** Colors are ARGB. A gradient has two [ends] and more than one stop. */
    class Paint(val ends: List<Float>, val stops: List<Pair<Float, Int>>)

    val windows = items.count { it is Item.Window }
}

/** All drawings, and which opening lives where. */
class Places(text: String) {
    private val drawn: List<PlaceDrawing>

    /** For openings without a drawing of their own. */
    private val villages: List<PlaceDrawing>

    init {
        val all = ArrayList<PlaceDrawing>()
        val lines = text.lineSequence().filter { it.isNotEmpty() }.map { it.split('\t') }.toList()
        var at = 0
        while (at < lines.size) {
            val head = lines[at++]
            val items = ArrayList<PlaceDrawing.Item>()
            while (at < lines.size && lines[at][0] != "place") {
                val (item, next) = item(lines, at)
                item?.let(items::add)
                at = next
            }
            all.add(PlaceDrawing(head[1].split(';').filter { it.isNotEmpty() }, numbers(head[2]), items))
        }
        drawn = all.filter { it.openings.isNotEmpty() }
        villages = all.filter { it.openings.isEmpty() }
    }

    fun isDrawn(opening: String) = drawn.any { place -> place.openings.any(opening::startsWith) }

    fun of(opening: String): PlaceDrawing = drawn.firstOrNull { place -> place.openings.any(opening::startsWith) }
        ?: villages[opening.encodeToByteArray().fold(7) { sum, byte -> (sum * 31 + (byte.toInt() and 0xFF)) % 99_991 } % villages.size]

    private fun numbers(text: String) = text.split(' ').map { it.toFloat() }

    private fun paint(text: String): PlaceDrawing.Paint {
        fun color(hex: String) = hex.toLong(16).let { ((it and 0xFF) shl 24 or (it shr 8)).toInt() }
        val parts = text.split('|')
        if (parts.size == 1) return PlaceDrawing.Paint(emptyList(), listOf(0f to color(text)))
        return PlaceDrawing.Paint(numbers(parts[0]), parts.drop(1).map { stop -> stop.split(' ').let { it[0].toFloat() to color(it[1]) } })
    }

    /** Reads the item in line [at], and returns it with the number of the line after it. */
    private fun item(lines: List<List<String>>, at: Int): Pair<PlaceDrawing.Item?, Int> {
        val line = lines[at]
        return when (line[0]) {
            "fill" -> PlaceDrawing.Item.Shape(paint(line[1]), line[2].toFloat(), null, line[3]) to at + 1
            "line" -> PlaceDrawing.Item.Shape(paint(line[1]), line[2].toFloat(), line[3].toFloat(), line[4]) to at + 1
            "window" -> PlaceDrawing.Item.Window(line[1].toInt(), line[2]) to at + 1
            "shine" -> PlaceDrawing.Item.Shine(line[1].toInt(), line[2].toFloat(), line[3]) to at + 1
            "open" -> {
                val items = ArrayList<PlaceDrawing.Item>()
                var clip: String? = null
                var next = at + 1
                while (lines[next][0] != "close") {
                    if (lines[next][0] == "clip") clip = lines[next++][1]
                    else item(lines, next).let { (item, after) ->
                        item?.let(items::add)
                        next = after
                    }
                }
                val pivot = numbers(line[2])
                val time = line[3].split(' ')
                val frames = line[4].split('|').map { frame ->
                    val n = numbers(frame)
                    PlaceDrawing.Frame(n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7])
                }
                PlaceDrawing.Item.Group(
                    numbers(line[1]), pivot[0], pivot[1], time[0].toFloat(), time[1].toFloat(), time[2] == "1", time[3] == "linear", frames, items, clip) to next + 1
            }
            else -> null to at + 1
        }
    }
}

/** The openings screen: the places the player is at most often, and one that is close by. */
data class OpeningMap(val stops: List<Stop>, val others: Int, val nearby: Nearby?) {
    /** One opening, with either color. */
    data class Stop(
        val name: String,
        /** The color it is played with more often. */
        val side: Side,
        val games: Int,
        /** Points per game, from 0 to 1. */
        val score: Double,
        /** How much of its lines the player knows, from 0 to 1. */
        val known: Double,
    ) {
        /** A place needs some games before its lights go on. */
        val isLit get() = games >= LIT
    }

    /** An opening that the player hardly plays, one move away from a position they often get. */
    data class Nearby(val name: String, val side: Side, val path: List<Move>)

    companion object {
        const val STOPS = 5
        const val LIT = 10

        fun of(
            plans: Map<Side, List<OpeningPlan>>, lines: (Side, String) -> List<OpeningLine>, trees: Map<Side, GameTree>, book: OpeningBook,
            places: Places,
        ): OpeningMap {
            val stops = plans.values.flatten().groupBy { it.name }.map { (name, both) ->
                val games = both.sumOf { it.tally.total }
                val all = both.flatMap { lines(it.side, name) }
                Stop(
                    name, both.maxBy { it.tally.total }.side, games,
                    if (games == 0) 0.0 else both.sumOf { it.tally.score * it.tally.total } / games,
                    if (all.isEmpty()) 0.0 else all.count { it.status == OpeningLine.Status.KNOWN }.toDouble() / all.size)
            }.filter { it.games > 0 || lines(it.side, it.name).isNotEmpty() }.sortedWith(compareByDescending<Stop> { it.games }.thenBy { it.name })
            val shown = stops.filter { it.games > 1 }.ifEmpty { stops }.take(STOPS)
            return OpeningMap(shown, stops.size - shown.size, nearby(stops.associate { it.name to it.games }, trees, book, places))
        }

        private fun nearby(games: Map<String, Int>, trees: Map<Side, GameTree>, book: OpeningBook, places: Places): Nearby? {
            for ((node, tree) in trees.values.flatMap { tree -> tree.nodes.map { it to tree } }
                .filter { (node, tree) -> node.ply in 2..6 && node.tally.total >= LIT && (node.ply % 2 == 0) == (tree.side == Side.WHITE) }
                .sortedWith(compareByDescending<Pair<GameTree.Node, GameTree>> { it.first.tally.total }.thenBy { it.first.ply })) {
                val path = tree.path(node)
                val position = path.position
                val here = book.name(path)?.family
                // Nearly every 1. d4 opening passes through the Queen's Pawn Game, so it would be suggested to everyone.
                val names = position.legalMoves().mapNotNull { move ->
                    val name = book[position.after(move).key]?.family ?: return@mapNotNull null
                    if (name == here || name == "Queen's Pawn Game" || !places.isDrawn(name) || (games[name] ?: 0) >= LIT) null else Nearby(name, tree.side, path + move)
                }
                names.minByOrNull { it.name }?.let { return it }
            }
            return null
        }
    }
}

/** The name on a sign: "Sicilian" for "Sicilian Defense". */
fun signName(opening: String): String {
    val short = opening.replace(Regex(" (Defense|Opening|Game|System)$"), "")
    if (short == "Petrov's") return "Petrov"
    return if (short.endsWith("'s") || short in listOf("Center", "Indian", "Modern", "Old Indian")) opening else short
}
