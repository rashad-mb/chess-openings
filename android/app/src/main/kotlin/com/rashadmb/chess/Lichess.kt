package com.rashadmb.chess

import android.util.Log
import com.rashadmb.chess.core.CloudEvaluation
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.ScoredMove
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Evaluations that Lichess has already worked out, so that the phone doesn't have to. Free, and needs no account.
 * https://lichess.org/api#tag/Analysis/operation/apiCloudEval
 */
object Lichess {
    private data class Request(val position: String, val count: Int)

    /** Positions asked for since the app started, how many of them Lichess had, and why it isn't asked at the moment. */
    data class Usage(val asked: Int, val found: Int, val problem: String?)

    /** Tests replace it. */
    var server = "https://lichess.org"

    private val json = Json { ignoreUnknownKeys = true }

    /** Lichess allows one request at a time. This also guards everything below. */
    private val turn = Mutex()

    /** Null for positions that Lichess doesn't have. */
    private val known = HashMap<Request, List<ScoredMove>?>()

    /** No requests until then, because Lichess asked for a break or can't be reached. In [System.nanoTime]. */
    private var pausedUntil = System.nanoTime()
    private var breaks = 0
    private var reason = ""
    private val isPaused get() = System.nanoTime() - pausedUntil < 0

    suspend fun usage() = turn.withLock { Usage(known.size, known.values.count { it != null }, reason.takeIf { isPaused }) }

    /** The best [count] moves, or null when the phone has to work them out itself. */
    suspend fun evaluate(position: Position, count: Int): List<ScoredMove>? = turn.withLock {
        val request = Request(position.epd, count)
        if (request !in known && !isPaused) withContext(Dispatchers.IO) { fetch(request, position) }
        known[request]
    }

    private fun fetch(request: Request, position: Position) {
        val fen = URLEncoder.encode(position.fen, "UTF-8")
        val connection = URL("$server/api/cloud-eval?fen=$fen&multiPv=${request.count}").openConnection() as HttpURLConnection
        // The engine on the phone is quicker than a slow connection.
        connection.connectTimeout = 4_000
        connection.readTimeout = 4_000
        connection.setRequestProperty("User-Agent", "ChessOpeningLearner/1.0 (Android)")
        connection.setRequestProperty("Accept", "application/json")
        try {
            when (connection.responseCode) {
                200 -> {
                    val text = connection.inputStream.bufferedReader().use { it.readText() }
                    breaks = 0
                    val found = try {
                        json.decodeFromString<CloudEvaluation>(text).moves(position)
                    } catch (_: SerializationException) {
                        emptyList()
                    }
                    val isComplete = found.isNotEmpty() && found.size >= minOf(request.count, position.legalMoves().size)
                    known[request] = if (isComplete) found.take(request.count) else null
                }
                400, 404 -> {
                    breaks = 0
                    known[request] = null
                }
                else -> {
                    // Too many requests, or trouble on their side: a minute, then longer and longer.
                    breaks = minOf(breaks + 1, 6)
                    Log.i("Lichess", "Status ${connection.responseCode} after ${known.size} positions")
                    pause(60L shl (breaks - 1), "Lichess has asked for a break (${connection.responseCode}).")
                }
            }
        } catch (e: IOException) {
            Log.i("Lichess", "${e.javaClass.name} after ${known.size} positions")
            pause(60, "Lichess can't be reached at the moment.")
        } finally {
            connection.disconnect()
        }
    }

    private fun pause(seconds: Long, why: String) {
        reason = why
        pausedUntil = System.nanoTime() + seconds * 1_000_000_000
    }
}
