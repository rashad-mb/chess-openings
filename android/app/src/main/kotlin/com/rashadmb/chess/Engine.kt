package com.rashadmb.chess

import android.os.Process
import android.util.Log
import com.rashadmb.chess.core.Glance
import com.rashadmb.chess.core.Look
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Verdict
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Evaluations from the Lichess cloud where it has the position, otherwise from Stockfish on the phone, one search at a
 * time.
 */
object Engine {
    private const val GLANCE = 9
    private const val QUICK = 14
    private const val CAREFUL = 17

    private val thread = Executors.newSingleThreadExecutor { Thread(it, "engine").apply { isDaemon = true } }.asCoroutineDispatcher()

    init {
        System.loadLibrary("engine")
    }

    @JvmStatic
    private external fun analyse(fen: String, onlyMove: String?, depth: Int, count: Int): Array<String>

    /** Ends the running search, and every following one until it is called with false. */
    @JvmStatic
    private external fun setStop(isStopped: Boolean)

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

    // A long search gives way to all others.
    private val waiting = AtomicInteger()
    private val turns = Any()
    private var isLong = false
    private var isStopped = false

    private suspend fun search(fen: String, only: Move? = null, depth: Int = QUICK, count: Int = 1): List<ScoredMove> {
        waiting.incrementAndGet()
        try {
            synchronized(turns) {
                if (isLong) {
                    isStopped = true
                    setStop(true)
                }
            }
            return withContext(thread) {
                setPriority(if (coroutineContext[Background.Key] != null) Process.THREAD_PRIORITY_BACKGROUND else Process.THREAD_PRIORITY_DEFAULT)
                read(analyse(fen, only?.uci, depth, count))
            }
        } finally {
            waiting.decrementAndGet()
        }
    }

    /** Null when it had to give way. */
    private suspend fun searchLong(fen: String, depth: Int, count: Int): List<ScoredMove>? = withContext(thread) {
        synchronized(turns) {
            if (waiting.get() > 0) return@withContext null
            isLong = true
            isStopped = false
        }
        val found = analyse(fen, null, depth, count)
        synchronized(turns) {
            isLong = false
            setStop(false)
            if (isStopped) null else read(found)
        }
    }

    private fun read(lines: Array<String>) = lines.mapNotNull { text ->
        val parts = text.split(' ')
        val moves = parts.drop(1).mapNotNull(Move::of)
        moves.firstOrNull()?.let { ScoredMove(it, parts[0].toInt(), moves) }
    }

    /**
     * Looks deeper and deeper into a position until it is cancelled, up to a limit that keeps the phone cool, and tells what
     * it [found] each time. Every other search comes first. Lichess has looked deeper than a phone can.
     */
    suspend fun deepen(position: Position, count: Int, found: (List<ScoredMove>) -> Unit) {
        if (Lichess.evaluate(position, count) != null) return
        for (depth in QUICK + 2..22 step 2) {
            val start = System.nanoTime()
            var moves: List<ScoredMove>? = null
            while (moves == null) {
                moves = searchLong(position.fen, depth, count)
                if (moves == null) delay(50)
            }
            if (moves.isEmpty()) return
            found(moves)
            if (System.nanoTime() - start > 2_000_000_000) return
        }
    }

    /** A first impression of a position, to find the moves worth a longer look. Null where the game is over. */
    suspend fun glance(position: Position): Glance? = search(position.fen, depth = GLANCE).firstOrNull()?.let { Glance(it.score, it.move) }

    /** Whether a move is a mistake, and what it allows. Null where the game is over. */
    suspend fun look(move: Move, position: Position): Look? {
        lookInCloud(move, position)?.let { return it }
        val best = search(position.fen, depth = CAREFUL).firstOrNull() ?: return null
        return look(move, position, best.move) { search(it.fen, depth = CAREFUL, count = 3) }
    }

    /** Null unless Lichess knows everything, because its scores can't be compared with those of the engine on the phone. */
    private suspend fun lookInCloud(move: Move, position: Position): Look? {
        val best = Lichess.evaluate(position, 1)?.first() ?: return null
        val wrong = Lichess.evaluate(position.after(move), 3) ?: return null
        val right = if (best.move == move) wrong else Lichess.evaluate(position.after(best.move), 1) ?: return null
        return Look(best.move, -right[0].score, -wrong[0].score, wrong.map { Look.Answer(it.move, it.score) })
    }

    private suspend fun look(move: Move, position: Position, best: Move, answers: suspend (Position) -> List<ScoredMove>): Look {
        fun score(found: List<ScoredMove>, after: Position) = found.firstOrNull()?.let { -it.score } ?: if (after.isCheck) 10_000 else 0
        val after = position.after(move)
        val wrong = answers(after)
        val played = score(wrong, after)
        val right = if (best == move) played else position.after(best).let { score(answers(it), it) }
        return Look(best, right, played, wrong.map { Look.Answer(it.move, it.score) })
    }

    /** The best [count] moves in a position. */
    suspend fun best(position: Position, count: Int): List<ScoredMove> =
        Lichess.evaluate(position, count) ?: search(position.fen, count = count)

    /**
     * Compares a move with the best one. A quick search overrates space and center control, so moves that
     * look bad are searched again more carefully before they count as mistakes.
     */
    suspend fun judge(move: Move, position: Position): Verdict? {
        judgeInCloud(move, position)?.let { return it }
        val verdict = compare(move, position, QUICK) ?: return null
        return if (verdict.cost < Verdict.DOUBT) verdict else compare(move, position, CAREFUL)
    }

    /**
     * Null unless Lichess knows both the position and what the move leads to: its scores and those of the engine on
     * the phone are on different scales, so one can't be compared with the other.
     */
    private suspend fun judgeInCloud(move: Move, position: Position): Verdict? {
        val best = Lichess.evaluate(position, 1)?.first() ?: return null
        if (best.move == move) return Verdict(move, best.score, best.score)
        val reply = Lichess.evaluate(position.after(move), 1)?.first() ?: return null
        return Verdict(best.move, best.score, -reply.score)
    }

    private suspend fun compare(move: Move, position: Position, depth: Int): Verdict? {
        val best = search(position.fen, depth = depth).firstOrNull() ?: return null
        if (best.move == move) return Verdict(move, best.score, best.score)
        val played = search(position.fen, only = move, depth = depth).firstOrNull() ?: return null
        return Verdict(best.move, best.score, played.score)
    }
}
