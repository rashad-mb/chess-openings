package com.rashadmb.chess.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.pow
import kotlinx.serialization.Serializable

/** One of the player's own moves in a game. */
class OwnMove(val game: Game, val ply: Int, val move: Move, val position: Position, val after: Position) {
    val id by lazy(LazyThreadSafetyMode.PUBLICATION) { Verdict.id(move, position) }

    /** What the opponent answered in the game. */
    val reply get() = game.moves.getOrNull(ply + 1)

    companion object {
        /** All own moves of [games] in the opening, from the player's second move on. */
        fun of(games: List<Game>): List<OwnMove> {
            // The same positions come up again and again.
            val known = HashMap<Position, Position>()
            val next = HashMap<Pair<Position, Move>, Position>()
            return games.flatMap { game ->
                var position = Position.START
                game.moves.take(OPENING).mapIndexedNotNull { ply, move ->
                    val before = position
                    position = next.getOrPut(before to move) { before.after(move).let { known.getOrPut(it) { it } } }
                    if (before.turn == game.side && ply >= 2) OwnMove(game, ply, move, before, position) else null
                }
            }
        }
    }
}

/** What a quick look says about a position: the score for the side to move, and its best move. Small, because there are many. */
@JvmInline
@Serializable
value class Glance(val raw: Int) {
    constructor(score: Int, best: Move) : this(score * 32768 + best.raw)

    val score get() = Math.floorDiv(raw, 32768)
    val best get() = Move(Math.floorMod(raw, 32768))
}

/**
 * What a longer look says about a move. Both scores are for the player, and both come from positions in which the opponent
 * is to move, because engines favour the side to move.
 */
@Serializable
data class Look(val best: Move, val bestScore: Int, val playedScore: Int, val answers: List<Answer>) {
    /** [score] is for the opponent. */
    @Serializable
    data class Answer(val move: Move, val score: Int)

    /** Percentage points of winning chance given away. */
    val cost get() = Verdict.winChance(bestScore) - Verdict.winChance(playedScore)
}

/** A position in which the player goes wrong: they are to move after [path], and usually play [move], which allows [answer]. */
@Serializable
data class Spot(val side: Side, val path: List<Move>, val move: Move? = null, val answer: Move? = null, val games: Int = 1) {
    /** The same for every way into the position. */
    val id by lazy(LazyThreadSafetyMode.PUBLICATION) { path.position.epd }
}

/** A mistake that keeps coming back: moves that allow the same answer, whatever the position. */
@Serializable
data class Hole(
    val id: String,
    val side: Side,
    val name: String,
    /** The positions it happens in, most frequent first. */
    val spots: List<Spot>,
    /** Every game that came near it, oldest first. True where the player fell in. */
    val games: List<Boolean>,
    /** How often the opponent found the answer. */
    val punished: Int,
    /** So many games in a row the player must stay out before it counts as closed. */
    val needed: Int,
    val cost: Double,
) {
    val fell get() = games.count { it }
    val streak get() = games.size - 1 - games.lastIndexOf(true)
    val isClosed get() = streak >= needed

    /** What happened only twice is no habit yet. */
    val isConfirmed get() = fell >= Holes.GAMES
}

/**
 * How the app finds holes. The same rules for every player; nothing in here knows an opening, a player or a position.
 *
 * 1. Look at the player's own moves in the first 12 moves of their games.
 * 2. A quick look at each. Whatever seems to cost something in a game that was still open is a suspect.
 * 3. A longer look at the suspects whose answer turned up in two games. Only a move that costs 15 points of winning
 *    chance or more is a mistake.
 * 4. Mistakes that allow the same answer (same piece to the same square, taking the same thing) are one hole. A quiet answer
 *    says less, so there the player's own move has to be the same too.
 * 5. A hole needs three games. What happened twice is kept apart from them. The costliest comes first: recent games count more, unpunished ones half.
 * 6. Every game that comes within one move of the hole is an occasion: the player fell in, or stayed out. Where that would be
 *    mostly games that went elsewhere, only its exact positions count.
 *    What the player no longer meets isn't a hole any more.
 * 7. A hole is closed once the player stayed out so often in a row that luck is unlikely.
 */
object Holes {
    /** Winning chance a move must give away. Below that the engine often only dislikes a style, such as a slow setup. */
    const val MISTAKE = 15.0
    private const val OPEN = 300
    const val GAMES = 3
    private const val TWICE = 2
    private const val NEAR = 4.0
    private const val SELDOM = 0.1
    private const val LUCK = 0.1
    private const val HALF_LIFE = 120.0
    private const val DAY = 86_400.0

    /** In days. */
    private const val FORGOTTEN = 90
    private val STREAK = 3..15

    /** What makes two answers the same. */
    private fun key(move: OwnMove, answer: Move): String {
        fun name(s: Square) = move.after[s].kind!!.number.toString() + squareName(s)
        val target = move.after[answer.to]
        return "${move.after.turn.ordinal} ${move.after[answer.from].kind!!.number}${squareName(answer.to)} " +
            (target.kind?.let { "x${it.number}" } ?: name(move.move.to))
    }

    /** What a move seems to cost, or null where that isn't enough or [glances] don't know. */
    private fun suspicion(move: OwnMove, glances: Map<Long, Glance>): Double? {
        val before = glances[move.position.key]?.takeIf { abs(it.score) < OPEN } ?: return null
        val after = glances[move.after.key]?.takeIf { it.best.raw != 0 } ?: return null
        return (Verdict.winChance(before.score) - Verdict.winChance(-after.score)).takeIf { it >= MISTAKE }
    }

    /** The games in which a quick look has been taken at every move that needs one. */
    fun searched(moves: List<OwnMove>, glances: Map<Long, Glance>): Set<String> {
        val games = moves.mapTo(HashSet()) { it.game.url }
        for (move in moves) {
            if (move.game.url !in games) continue
            // The best move can't be a mistake, and a game that is over has no score.
            val before = glances[move.position.key]
            val isKnown = before != null && (before.best == move.move || move.after.key in glances || move.after.legalMoves().isEmpty())
            if (!isKnown) games.remove(move.game.url)
        }
        return games
    }

    /** The moves that seem to cost most, all games taken together, whether they come back or not. */
    fun costliest(moves: List<OwnMove>, glances: Map<Long, Glance>, limit: Int): List<OwnMove> = moves
        .groupBy { it.id }.values
        .mapNotNull { all -> suspicion(all[0], glances)?.let { all[0] to it * all.size } }
        .sortedWith(compareByDescending<Pair<OwnMove, Double>> { it.second }.thenBy { it.first.id }).take(limit).map { it.first }

    /** The moves worth a longer look. Moves without [glances] are left out. */
    fun suspects(moves: List<OwnMove>, glances: Map<Long, Glance>): List<OwnMove> {
        val found = moves.mapNotNull { move ->
            if (suspicion(move, glances) == null) null else move to key(move, glances.getValue(move.after.key).best)
        }
        val games = found.groupBy({ it.second }, { it.first.game.url }).mapValues { it.value.toSet().size }
        return found.filter { games.getValue(it.second) >= TWICE }.map { it.first }
    }

    private class Mistake(val move: OwnMove, val cost: Double, val answers: Map<String, Move>)

    /** All holes in [moves], also those that happened only twice, costliest first. [name] gives the opening of a line. */
    fun find(moves: List<OwnMove>, suspects: List<OwnMove>, looks: Map<String, Look>, name: (List<Move>) -> String): List<Hole> {
        var left = suspects.mapNotNull { move ->
            val look = looks[move.id]?.takeIf { abs(it.bestScore) < OPEN && it.cost >= MISTAKE && it.answers.isNotEmpty() } ?: return@mapNotNull null
            val top = Verdict.winChance(look.answers[0].score)
            Mistake(move, look.cost, look.answers.filter { top - Verdict.winChance(it.score) <= NEAR }.associate { key(move, it.move) to it.move })
        }
        val byGame = moves.groupBy { it.game.url }
        val now = moves.maxOfOrNull { it.game.date } ?: 0
        val holes = ArrayList<Hole>()
        // The answer that explains most games comes first, then the next one among what is left.
        while (true) {
            val games = HashMap<String, HashSet<String>>()
            for (item in left) for (key in item.answers.keys) games.getOrPut(key) { HashSet() }.add(item.move.game.url)
            val (key, _) = games.entries.filter { it.value.size >= TWICE }.maxWithOrNull(compareBy({ it.value.size }, { it.key })) ?: break
            val (own, other) = left.partition { key in it.answers }
            hole(key, own, byGame, now, name)?.let(holes::add)
            left = other
        }
        return holes.sortedWith(compareByDescending<Hole> { it.cost }.thenBy { it.id })
    }

    private fun hole(key: String, own: List<Mistake>, byGame: Map<String, List<OwnMove>>, now: Long, name: (List<Move>) -> String): Hole? {
        val wrong = own.mapTo(HashSet()) { it.move.id }
        val exact = own.mapTo(HashSet()) { it.move.position.key }
        val near = exact + own.mapNotNull { item -> byGame.getValue(item.move.game.url).firstOrNull { it.ply == item.move.ply - 2 }?.position?.key }
        fun occasions(positions: Set<Long>) = byGame.values
            .mapNotNull { moves ->
                val isIn = moves.any { it.id in wrong }
                if (isIn || moves.any { it.position.key in positions }) moves[0].game to isIn else null
            }.sortedWith(compareBy({ it.first.date }, { it.first.url }))

        var occasions = occasions(near)
        if (occasions.count { it.second } < occasions.size * SELDOM) occasions = occasions(exact)
        if (now - occasions.last().first.date > FORGOTTEN * DAY) return null
        val games = occasions.map { it.second }
        val rate = games.count { it }.toDouble() / (games.lastIndexOf(true) + 1)
        val needed = ceil(ln(LUCK) / ln(1 - minOf(0.99, rate))).toInt().coerceIn(STREAK)
        var cost = 0.0
        var punished = 0
        for (item in own) {
            val isHit = item.move.reply == item.answers[key]
            if (isHit) punished++
            cost += item.cost * 0.5.pow((now - item.move.game.date) / DAY / HALF_LIFE) * if (isHit) 1.0 else 0.5
        }
        val spots = own.groupBy { it.move.id }.values.sortedByDescending { items -> items.distinctBy { it.move.game.url }.size }.map { items ->
            val latest = items.maxBy { it.move.game.date }
            val move = latest.move
            Spot(move.game.side, move.game.moves.take(move.ply), move.move, latest.answers[key], items.distinctBy { it.move.game.url }.size)
        }.distinctBy { it.id }
        val names = own.groupingBy { name(it.move.game.moves) }.eachCount()
        return Hole(key, own[0].move.game.side, names.maxWith(compareBy({ it.value }, { it.key })).key, spots, games, punished, needed, cost)
    }
}
