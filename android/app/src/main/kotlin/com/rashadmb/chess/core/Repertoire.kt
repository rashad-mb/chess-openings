package com.rashadmb.chess.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** How well the player knows one of their own moves. */
@Serializable
data class Card(
    /** Right answers in a row. */
    val streak: Int = 0,
    val misses: Int = 0,
) {
    val isKnown get() = streak > 0

    fun reviewed(correct: Boolean) = if (correct) copy(streak = streak + 1) else Card(0, misses + 1)
}

@Serializable
data class RepertoireMove(
    /** The position the move is played in. */
    val epd: String,
    val move: Move,
    /** Null for the opponent's moves. */
    val card: Card? = null,
) {
    val id get() = "$epd|${move.uci}"
}

/**
 * One color's repertoire: a graph of positions. It never changes; edits return a new one.
 * Its JSON is the same as on the iPhone, so that a backup can move between the apps.
 */
@Serializable(with = Repertoire.Json::class)
class Repertoire private constructor(val side: Side, private val moves: Map<Long, List<RepertoireMove>>) {
    constructor(side: Side) : this(side, emptyMap())

    @Serializable
    private class Saved(val side: Int, val moves: List<RepertoireMove>)

    object Json : KSerializer<Repertoire> {
        private val saved = Saved.serializer()
        override val descriptor: SerialDescriptor = SerialDescriptor("Repertoire", saved.descriptor)
        override fun serialize(encoder: Encoder, value: Repertoire) =
            encoder.encodeSerializableValue(saved, Saved(value.side.ordinal, value.moves.values.flatten()))

        override fun deserialize(decoder: Decoder): Repertoire {
            val from = decoder.decodeSerializableValue(saved)
            val moves = LinkedHashMap<Long, List<RepertoireMove>>()
            for (item in from.moves) Position.of(item.epd)?.key?.let { moves[it] = moves[it].orEmpty() + item }
            return Repertoire(Side.entries[from.side], moves)
        }
    }

    // Reading

    val isEmpty get() = moves.isEmpty()

    /** How many of the player's own moves are stored. */
    val count get() = moves.values.sumOf { items -> items.count { it.card != null } }

    fun moves(key: Long): List<RepertoireMove> = moves[key].orEmpty()

    /** The player's own moves at a position. */
    fun answers(key: Long): List<RepertoireMove> = moves(key).filter { it.card != null }
    fun contains(move: Move, key: Long) = moves(key).any { it.move == move }

    /** Whether every move of the player on the way is stored. */
    fun covers(line: List<Move>): Boolean {
        var position = Position.START
        for (move in line) {
            if (position.turn == side && !contains(move, position.key)) return false
            position = position.after(move)
        }
        return true
    }

    /** Whether a line only plays moves of the player that are stored, or where nothing is stored yet. */
    fun agrees(line: List<Move>): Boolean {
        var position = Position.START
        for (move in line) {
            if (position.turn == side && answers(position.key).let { it.isNotEmpty() && it.none { item -> item.move == move } }) return false
            position = position.after(move)
        }
        return true
    }

    // Editing

    /**
     * Adds every move of a line from the starting position. A last move by the opponent is left out, unless the
     * repertoire already goes on from there.
     */
    fun adding(line: List<Move>): Repertoire {
        val moves = LinkedHashMap(moves)
        val end = line.position
        val isOpen = end.turn == side && answers(end.key).isEmpty()
        var position = Position.START
        for (move in if (isOpen) line.dropLast(1) else line) {
            val items = moves[position.key].orEmpty()
            if (items.none { it.move == move }) {
                moves[position.key] = items + RepertoireMove(position.epd, move, if (position.turn == side) Card() else null)
            }
            position = position.after(move)
        }
        return Repertoire(side, moves)
    }

    /** Removes a move and everything that can no longer be reached without it. */
    fun removing(move: Move, position: Position): Repertoire {
        val without = Repertoire(side, moves + (position.key to moves(position.key).filter { it.move != move }))
        val reachable = without.walk().mapTo(HashSet()) { it.key }
        return Repertoire(side, without.moves.filter { it.key in reachable && it.value.isNotEmpty() })
    }

    fun reviewed(move: Move, key: Long, correct: Boolean): Repertoire {
        val items = moves[key] ?: return this
        return Repertoire(side, moves + (key to items.map { if (it.move == move) it.copy(card = it.card?.reviewed(correct)) else it }))
    }

    // Walking

    class Stop(val key: Long, val position: Position, val path: List<Move>)

    /** Every position in the repertoire once, nearest first, by its shortest path. */
    fun walk(): List<Stop> {
        val stops = arrayListOf(Stop(Position.START.key, Position.START, emptyList()))
        val seen = hashSetOf(stops[0].key)
        var next = 0
        while (next < stops.size) {
            val stop = stops[next++]
            for (item in moves(stop.key)) {
                val position = stop.position.after(item.move)
                if (seen.add(position.key)) stops.add(Stop(position.key, position, stop.path + item.move))
            }
        }
        return stops
    }

    /** [path] ends with the opponent's move that has no answer. */
    data class Gap(val path: List<Move>, val tally: Tally)

    /** Opponent moves from the player's games that the repertoire has no answer to, most common first. */
    fun gaps(tree: GameTree, minimum: Int): List<Gap> {
        if (isEmpty) return emptyList()
        return walk()
            .filter { it.position.turn != side && it.path.size < Mistake.PLIES }
            .flatMap { stop ->
                tree[stop.key]?.branches.orEmpty()
                    .filter { it.tally.total >= minimum && answers(stop.position.after(it.move).key).isEmpty() }
                    .map { Gap(stop.path + it.move, it.tally) }
            }
            .sortedWith(compareByDescending<Gap> { it.tally.total }.thenBy { it.path.size })
    }

    /** Complete lines. Together they contain every move; a line that transposes into another ends there. */
    fun lines(): List<List<Move>> {
        val stops = walk()
        val shortest = stops.associate { it.key to it.path }
        return stops.flatMap { stop ->
            moves(stop.key).mapNotNull { item ->
                val path = stop.path + item.move
                val next = stop.position.after(item.move).key
                path.takeIf { moves(next).isEmpty() || shortest[next] != path }
            }
        }
    }

    /** Fills the repertoire with the player's most played moves, replacing those the engine calls bad. */
    fun adding(tree: GameTree, verdicts: Map<String, Verdict>, minimum: Int): Repertoire {
        var result = this
        val queue = ArrayDeque(listOf(Position.START to emptyList<Move>()))
        val seen = HashSet<Long>()
        while (queue.isNotEmpty()) {
            val (position, path) = queue.removeFirst()
            val key = position.key
            if (path.size >= DEPTH || !seen.add(key)) continue
            val node = tree[key] ?: continue
            val branches = node.branches.filter { it.tally.total >= minimum }
            if (position.turn != side) {
                branches.forEach { queue.addLast(position.after(it.move) to path + it.move) }
                continue
            }
            var choices = result.answers(key).map { it.move }
            val favourite = branches.firstOrNull()?.move
            if (choices.isEmpty() && favourite != null) {
                val verdict = verdicts["${position.epd}|${favourite.uci}"]
                choices = listOf(if (verdict != null && verdict.cost >= Mistake.THRESHOLD) verdict.best else favourite)
            }
            for (move in choices) {
                result = result.adding(path + move)
                queue.addLast(position.after(move) to path + move)
            }
        }
        return result
    }

    /**
     * Lines that stop early although nothing more is stored after them. White's lines end one half-move before
     * [DEPTH], because nothing answers a last move by Black.
     */
    fun shortLines(): List<List<Move>> = lines().filter { line ->
        line.size < DEPTH - 1 && line.position.let { moves(it.key).isEmpty() && it.legalMoves().isNotEmpty() }
    }

    /**
     * Other move orders from the player's games that leave the repertoire and come back to it later,
     * most common first. Moves in [bad] don't count.
     */
    fun moveOrders(tree: GameTree, bad: Set<String>, minimum: Int = 2): List<List<Move>> {
        val known = walk().mapTo(HashSet()) { it.key }
        val count = LinkedHashMap<List<Move>, Int>()
        for (game in tree.games) {
            var position = Position.START
            var isInside = true
            for ((ply, move) in game.moves.take(DEPTH).withIndex()) {
                val next = position.after(move)
                val isOwn = position.turn == side
                if (isInside && !contains(move, position.key)) {
                    // Only the opponent's order is interesting; the player's own detours are mistakes.
                    if (isOwn) break
                    isInside = next.key in known
                    if (isInside) count.merge(game.moves.take(ply + 1), 1, Int::plus)
                } else if (!isInside) {
                    if (isOwn && "${position.epd}|${move.uci}" in bad) break
                    if (next.key in known) {
                        count.merge(game.moves.take(ply + 1), 1, Int::plus)
                        isInside = true
                    }
                }
                position = next
            }
        }
        return count.entries.filter { it.value >= minimum }
            .sortedWith(compareByDescending<Map.Entry<List<Move>, Int>> { it.value }.thenBy { it.key.size })
            .map { it.key }
    }

    // Training

    /** The player's own moves in a line. */
    fun answersIn(line: List<Move>): List<RepertoireMove> {
        var position = Position.START
        return line.mapNotNull { move ->
            val key = position.key
            position = position.after(move)
            answers(key).firstOrNull { it.move == move }
        }
    }

    /** The unfinished line with the most moves the player doesn't know yet, or null when all are [finished]. */
    fun nextLine(lines: List<List<Move>>, finished: Set<List<Move>>): List<Move>? = lines
        .filter { it !in finished }
        .maxByOrNull { line -> answersIn(line).count { !it.card!!.isKnown } }

    // Backup

    /** Adds the moves of another copy. Where both have a move, the better known one counts. */
    fun merged(other: Repertoire): Repertoire {
        val result = LinkedHashMap(moves)
        for ((key, items) in other.moves) for (item in items) {
            val mine = result[key].orEmpty()
            val known = mine.firstOrNull { it.move == item.move }
            result[key] = when {
                known == null -> mine + item
                known.card != null && item.card != null && item.card.streak > known.card.streak ->
                    mine.map { if (it === known) it.copy(card = item.card) else it }
                else -> mine
            }
        }
        return Repertoire(side, result)
    }

    companion object {
        /** Lines are built up to move 12. */
        const val DEPTH = 24

        /** A backup holds the repertoires of both colors. */
        val backup = ListSerializer(Json)
    }
}
