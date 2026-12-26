package com.rashadmb.chess.core

/** One of the player's moves in a game. [id] is the key of the verdict. */
class GameMove(val ply: Int, val move: Move, val position: Position) {
    val id = Verdict.id(move, position)
}

/** The player's own moves in the opening. */
val Game.ownMoves: List<GameMove>
    get() {
        val result = ArrayList<GameMove>()
        var position = Position.START
        moves.take(Mistake.PLIES).forEachIndexed { ply, move ->
            if (position.turn == side) result.add(GameMove(ply, move, position))
            position = position.after(move)
        }
        return result
    }

/**
 * How good the moves of an opening must be for it to count as clean. [move] is the winning chance that a single move may
 * not give away.
 */
enum class Strictness(val label: String, val move: Double) {
    RELAXED("Relaxed", 10.0), NORMAL("Normal", 6.0), STRICT("Strict", 4.0);

    val explanation get() = "An opening is clean when no move costs ${move.toInt()} or more points of your winning chance."
}

/** How the opening of one game went. */
data class GameReview(
    val game: Game,
    val opening: String,
    /** The costliest move. Null if the opening was clean. */
    val slip: Slip?,
    /** White's winning chance after the slip, or where the opening ends without one. In percent. */
    val whiteChance: Double,
) {
    data class Slip(val path: List<Move>, val position: Position, val move: Move, val verdict: Verdict)

    val side get() = game.side

    /** Where the opening stands: after move 12, or at the end of a shorter game. */
    val end get() = game.moves.take(Mistake.PLIES)

    /** Sums up the opening in a few words. */
    val title: String
        get() {
            val name = slip?.position?.san(slip.move) ?: return "Clean opening"
            return if (slip.verdict.cost < Mistake.THRESHOLD) "$name was inaccurate" else "$name was the mistake"
        }

    companion object {
        /** Moves that seem to cost this much are searched carefully, because in truth they may cost enough to count. */
        const val DOUBT = 3.0

        /** Null while some of the moves haven't been judged. [tree] tells which dubious moves work for the player. */
        fun of(game: Game, book: OpeningBook, verdicts: Map<String, Verdict>, tree: GameTree, strictness: Strictness): GameReview? {
            var worst: Slip? = null
            var chance = 50.0
            var worstChance = 50.0
            for (item in game.ownMoves) {
                val verdict = verdicts[item.id]?.takeIf { it.isSettled(DOUBT) } ?: return null
                val own = Verdict.winChance(verdict.playedScore)
                chance = if (game.side == Side.WHITE) own else 100 - own
                if (verdict.best == item.move || verdict.cost < strictness.move || verdict.cost <= (worst?.verdict?.cost ?: 0.0)) continue
                val tally = tree[item.position.key]?.branches?.firstOrNull { it.move == item.move }?.tally
                if (tally?.worksInPractice(verdict) == true) continue
                worst = Slip(game.moves.take(item.ply), item.position, item.move, verdict)
                worstChance = chance
            }
            return GameReview(game, book.name(game.moves)?.family ?: "Opening", worst, if (worst == null) chance else worstChance)
        }
    }
}

/** An opponent's mistake that the player didn't punish. */
data class MissedChance(
    val side: Side,
    /** Ends with the opponent's mistake. */
    val path: List<Move>,
    val position: Position,
    /** What the player did instead of punishing it. */
    val move: Move,
    val verdict: Verdict,
    /** Links to the games in which it happened, latest first. */
    val games: List<String>,
    /** When it last happened, in seconds since 1970. */
    val latest: Long,
) {
    val id = Verdict.id(move, position)
    val weight get() = games.size * verdict.cost

    /** Learned once the position was solved after the last time the chance was missed. */
    fun isLearned(records: Map<String, PuzzleRecord>): Boolean {
        val record = records[position.epd] ?: return false
        return record.streak > 0 && record.last > latest
    }

    companion object {
        /** The player must have stood clearly better after the opponent's mistake. */
        private const val ADVANTAGE = 60.0

        /**
         * Looks for them wherever two of the player's moves in a row have been judged, those missed most often and at
         * the highest price first. [steps] holds the verdict keys of the player's own moves for each game.
         */
        fun find(games: List<Game>, steps: Map<String, List<String>>, verdicts: Map<String, Verdict>): List<MissedChance> {
            class Found(val game: Game, val index: Int) {
                val games = ArrayList<Game>()
            }
            val found = LinkedHashMap<String, Found>()
            for (game in games) {
                val keys = steps[game.url] ?: continue
                for (index in 1 until keys.size) {
                    val now = verdicts[keys[index]] ?: continue
                    val before = verdicts[keys[index - 1]] ?: continue
                    val chance = Verdict.winChance(now.bestScore)
                    // The opponent's move is what brought the advantage.
                    val isGift = chance - Verdict.winChance(before.playedScore) >= Mistake.THRESHOLD
                    if (now.cost >= Mistake.THRESHOLD && chance >= ADVANTAGE && isGift) {
                        found.getOrPut(keys[index]) { Found(game, index) }.games.add(game)
                    }
                }
            }
            return found.map { (key, item) ->
                val path = item.game.moves.take(item.game.side.ordinal + 2 * item.index)
                val latestFirst = item.games.sortedByDescending { it.date }
                MissedChance(
                    item.game.side, path, path.position, item.game.moves[path.size], verdicts.getValue(key),
                    latestFirst.map { it.url }, latestFirst[0].date)
            }.sortedWith(compareByDescending<MissedChance> { it.weight }.thenBy { it.id })
        }
    }
}
