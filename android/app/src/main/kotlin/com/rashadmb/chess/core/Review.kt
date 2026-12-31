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
        moves.take(OPENING).forEachIndexed { ply, move ->
            if (position.turn == side) result.add(GameMove(ply, move, position))
            position = position.after(move)
        }
        return result
    }

/** Only the first 12 moves count as the opening. */
const val OPENING = 24

/**
 * How good the moves of an opening must be for it to count as clean. [move] is the winning chance that a single move may
 * not give away.
 */
enum class Strictness(val label: String, val move: Double) {
    RELAXED("Only big mistakes", 25.0), NORMAL("Normal", Holes.MISTAKE), STRICT("Smaller ones too", Verdict.COSTLY);

    val explanation get() = "A move counts as a mistake when it costs ${move.toInt()} points of your winning chance."
}

/** How the opening of one game went. */
data class GameReview(
    val game: Game,
    val opening: String,
    /** The costliest move. Null if the opening was clean. */
    val slip: Slip?,
    /** White's winning chance before the slip, or where the opening ends without one. In percent. */
    val whiteChance: Double,
    /** False while some of the moves haven't been judged. */
    val isChecked: Boolean = true,
) {
    data class Slip(val path: List<Move>, val move: Move, val verdict: Verdict)

    val side get() = game.side

    /** What to look at after this game. */
    fun spot(repeats: Int) = Spot(side, path, slip?.move, games = repeats)

    /** Before the slip, or where the opening ends: after move 12, or at the end of a shorter game. */
    val path get() = slip?.path ?: game.moves.take(OPENING)

    companion object {
        fun unchecked(game: Game, book: OpeningBook) = GameReview(game, name(game, book), null, 50.0, false)

        private fun name(game: Game, book: OpeningBook) = book.name(game.moves)?.family ?: "Opening"

        /** Null while some of the moves haven't been judged. [tree] tells which dubious moves work for the player. */
        fun of(game: Game, book: OpeningBook, verdicts: Map<String, Verdict>, tree: GameTree, strictness: Strictness): GameReview? {
            var worst: Slip? = null
            var chance = 50.0
            fun white(score: Int) = Verdict.winChance(score).let { if (game.side == Side.WHITE) it else 100 - it }
            for (item in game.ownMoves) {
                val verdict = verdicts[item.id] ?: return null
                if (worst == null) chance = white(verdict.playedScore)
                if (verdict.best == item.move || verdict.cost < strictness.move || verdict.cost <= (worst?.verdict?.cost ?: 0.0)) continue
                val tally = tree[item.position.key]?.branches?.firstOrNull { it.move == item.move }?.tally
                if (tally?.worksInPractice(verdict) == true) continue
                worst = Slip(game.moves.take(item.ply), item.move, verdict)
                chance = white(verdict.bestScore)
            }
            return GameReview(game, name(game, book), worst, chance)
        }
    }
}

/** A slightly inferior move that has kept winning over many games is a style, not a failure. */
fun Tally.worksInPractice(verdict: Verdict) = verdict.cost < 2 * Verdict.DOUBT && total >= 20 && score > 0.5
