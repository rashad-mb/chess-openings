package com.rashadmb.chess

import android.os.Process
import android.util.Log
import com.rashadmb.chess.core.Continuation
import com.rashadmb.chess.core.Mistake
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Verdict
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Evaluations from the Lichess cloud where it has the position, otherwise from Stockfish on the phone, one search at a
 * time.
 */
object Engine {
    private const val QUICK = 14
    private const val CAREFUL = 17

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "engine").apply { isDaemon = true } }.asCoroutineDispatcher()

    init {
        System.loadLibrary("engine")
    }

    @JvmStatic
    private external fun analyse(fen: String, onlyMove: String?, depth: Int, count: Int): Array<String>

    /** Set for work that nobody is waiting for. It runs slower but keeps the phone cool. */
    object Background : AbstractCoroutineContextElement(Key) {
        object Key : CoroutineContext.Key<Background>
    }

    private var priority = Process.THREAD_PRIORITY_DEFAULT

    /**
     * Phones run threads of background priority on their slower, much cooler cores. Stockfish searches on a thread of
     * its own, which got the name "engine" from the one that started it.
     */
    private fun setPriority(wanted: Int) {
        if (wanted == priority) return
        val threads = File("/proc/self/task").listFiles().orEmpty().filter {
            try {
                File(it, "comm").readText().trim() == "engine"
            } catch (_: IOException) {
                false // It ended in the meantime.
            }
        }
        try {
            for (item in threads) Process.setThreadPriority(item.name.toInt(), wanted)
        } catch (e: RuntimeException) {
            Log.w("Engine", "Could not change the priority", e)
        }
        // Stockfish starts its thread with the first search, so there may be only one until then.
        if (threads.size > 1) priority = wanted
    }

    private suspend fun search(fen: String, only: Move? = null, depth: Int = QUICK, count: Int = 1): List<ScoredMove> =
        withContext(thread) {
            val isBackground = coroutineContext[Background.Key] != null
            setPriority(if (isBackground) Process.THREAD_PRIORITY_BACKGROUND else Process.THREAD_PRIORITY_DEFAULT)
            analyse(fen, only?.uci, depth, count).mapNotNull { text ->
                val parts = text.split(' ')
                val moves = parts.drop(1).mapNotNull(Move::of)
                moves.firstOrNull()?.let { ScoredMove(it, parts[0].toInt(), moves) }
            }
        }

    suspend fun best(position: Position, count: Int, carefully: Boolean = false): List<ScoredMove> =
        Lichess.evaluate(position, count) ?: search(position.fen, depth = if (carefully) CAREFUL else QUICK, count = count)

    /** The next few moves after [move], with best play from both sides. */
    suspend fun follow(move: Move, position: Position): Continuation {
        val reply = Lichess.evaluate(position.after(move), 1)?.first()
        val moves = if (reply != null) listOf(move) + reply.line
        else search(position.fen, only = move, depth = CAREFUL).firstOrNull()?.line ?: listOf(move)
        var line = Continuation(position, moves)
        // The engine sometimes cuts its line short, so ask again from where it stopped, until things have settled.
        while (line.moves.size < 16 && line.settled(8).moves.size == line.moves.size) {
            val more = best(line.position(line.moves.size), 1).firstOrNull() ?: break
            line = Continuation(position, line.moves + more.line)
        }
        return line.settled(8)
    }

    /**
     * The best moves in a position, and what follows a certain [move]. All of them are searched carefully and on the
     * same scale, so their scores can be compared.
     */
    suspend fun lines(move: Move, position: Position, count: Int): Pair<List<ScoredMove>, ScoredMove>? {
        val known = Lichess.evaluate(position, count)
        if (known != null) {
            known.firstOrNull { it.move == move }?.let { return known to it }
            val reply = Lichess.evaluate(position.after(move), 1)?.firstOrNull()
            if (reply != null) return known to ScoredMove(move, -reply.score, listOf(move) + reply.line)
        }
        val best = search(position.fen, depth = CAREFUL, count = count)
        val played = best.firstOrNull { it.move == move }
            ?: search(position.fen, only = move, depth = CAREFUL).firstOrNull() ?: return null
        return best to played
    }

    /**
     * Compares a move with the best one. A quick search overrates space and center control, so moves that
     * look bad, giving away [doubt] or more, are searched again more carefully before they count as mistakes.
     */
    suspend fun judge(move: Move, position: Position, doubt: Double = Mistake.THRESHOLD): Verdict? {
        judgeInCloud(move, position)?.let { return it }
        val verdict = compare(move, position, QUICK) ?: return null
        return if (verdict.cost < doubt) verdict else compare(move, position, CAREFUL)
    }

    /**
     * Null unless Lichess knows both the position and what the move leads to: its scores and those of the engine on
     * the phone are on different scales, so one can't be compared with the other.
     */
    private suspend fun judgeInCloud(move: Move, position: Position): Verdict? {
        val best = Lichess.evaluate(position, 1)?.first() ?: return null
        if (best.move == move) return Verdict(move, best.score, best.score, isCareful = true)
        val reply = Lichess.evaluate(position.after(move), 1)?.first() ?: return null
        return Verdict(best.move, best.score, -reply.score, isCareful = true)
    }

    private suspend fun compare(move: Move, position: Position, depth: Int): Verdict? {
        val isCareful = depth == CAREFUL
        val best = search(position.fen, depth = depth).firstOrNull() ?: return null
        if (best.move == move) return Verdict(move, best.score, best.score, isCareful)
        val played = search(position.fen, only = move, depth = depth).firstOrNull() ?: return null
        return Verdict(best.move, best.score, played.score, isCareful)
    }
}
