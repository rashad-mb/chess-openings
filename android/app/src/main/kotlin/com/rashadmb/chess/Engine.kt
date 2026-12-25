package com.rashadmb.chess

import com.rashadmb.chess.core.Continuation
import com.rashadmb.chess.core.Mistake
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Verdict
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

data class EngineMove(
    val move: Move,
    /** Centipawns for the player who moves. */
    val score: Int,
    /** The moves expected from here, starting with [move]. */
    val line: List<Move>,
)

/** Stockfish, one search at a time. */
object Engine {
    private const val QUICK = 14
    private const val CAREFUL = 17

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "engine").apply { isDaemon = true } }.asCoroutineDispatcher()

    init {
        System.loadLibrary("engine")
    }

    @JvmStatic
    private external fun analyse(fen: String, onlyMove: String?, depth: Int, count: Int): Array<String>

    private suspend fun search(fen: String, only: Move? = null, depth: Int = QUICK, count: Int = 1): List<EngineMove> =
        withContext(thread) {
            analyse(fen, only?.uci, depth, count).mapNotNull { text ->
                val parts = text.split(' ')
                val moves = parts.drop(1).mapNotNull(Move::of)
                moves.firstOrNull()?.let { EngineMove(it, parts[0].toInt(), moves) }
            }
        }

    suspend fun best(position: Position, count: Int, carefully: Boolean = false) =
        search(position.fen, depth = if (carefully) CAREFUL else QUICK, count = count)

    /** The next few moves after [move], with best play from both sides. */
    suspend fun follow(move: Move, position: Position): Continuation {
        val found = search(position.fen, only = move, depth = CAREFUL).firstOrNull()
        var line = Continuation(position, found?.line ?: listOf(move))
        // The engine sometimes cuts its line short, so ask again from where it stopped, until things have settled.
        while (line.moves.size < 16 && line.settled(8).moves.size == line.moves.size) {
            val more = search(line.position(line.moves.size).fen).firstOrNull() ?: break
            line = Continuation(position, line.moves + more.line)
        }
        return line.settled(8)
    }

    /**
     * Compares a move with the best one. A quick search overrates space and center control, so moves that
     * look bad are searched again more carefully before they count as mistakes.
     */
    suspend fun judge(move: Move, position: Position): Verdict? {
        val verdict = compare(move, position, QUICK) ?: return null
        return if (verdict.cost < Mistake.THRESHOLD) verdict else compare(move, position, CAREFUL)
    }

    private suspend fun compare(move: Move, position: Position, depth: Int): Verdict? {
        val best = search(position.fen, depth = depth).firstOrNull() ?: return null
        if (best.move == move) return Verdict(move, best.score, best.score)
        val played = search(position.fen, only = move, depth = depth).firstOrNull() ?: return null
        return Verdict(best.move, best.score, played.score)
    }
}
