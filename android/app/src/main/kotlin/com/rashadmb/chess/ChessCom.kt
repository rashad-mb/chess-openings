package com.rashadmb.chess

import android.util.Log
import com.rashadmb.chess.core.Game
import com.rashadmb.chess.core.MonthlyArchive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Archives run on UTC months. */
data class Month(val year: Int, val month: Int) {
    private val value get() = YearMonth.of(year, month)
    val path get() = "%d/%02d".format(Locale.ROOT, year, month)
    val end: Instant get() = value.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant()
    val title: String get() = value.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
}

/** All downloaded games, and when each month was fetched, in seconds since 1970. It never changes; edits return a new one. */
@Serializable
class GameArchive private constructor(
    private val months: Map<String, List<Game>>,
    private val fetched: Map<String, Long>,
    val synced: Long? = null,
    /** Missing in files from before games kept their thinking times. */
    private val format: Int = 1,
) {
    constructor() : this(emptyMap(), emptyMap(), format = CURRENT_FORMAT)

    /** Games from an older version stay until they have been downloaded again. */
    fun upgraded() = if (format == CURRENT_FORMAT) this else GameArchive(months, emptyMap(), null, CURRENT_FORMAT)

    val games: List<Game> get() = months.values.flatten()

    /** A month is complete once it was fetched after it ended, with a day to spare for games still being filed. */
    fun isComplete(month: Month) = (fetched[month.path] ?: 0) > month.end.epochSecond + 86_400

    /** Whether [games] are different from the ones already known for the month. */
    fun isNews(month: Month, games: List<Game>) = months[month.path]?.map { it.url to it.thinking } != games.map { it.url to it.thinking }

    fun replacing(month: Month, games: List<Game>) =
        GameArchive(months + (month.path to games), fetched + (month.path to now()), synced, format)

    fun synced() = GameArchive(months, fetched, now(), format)

    private fun now() = Instant.now().epochSecond

    companion object {
        /** Raised when games keep more than before, so that they are downloaded again. */
        private const val CURRENT_FORMAT = 2
    }
}

/** Where games come from. */
interface GameSource {
    /** Months with games, newest first. */
    suspend fun months(player: String): List<Month>
    suspend fun games(player: String, month: Month): List<Game>
}

/** The public chess.com API. It needs no account, only a username. */
object ChessCom : GameSource {
    class Failure(override val message: String) : Exception(message)

    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun fetch(path: String, player: String): String {
        val name = URLEncoder.encode(player.lowercase(Locale.ROOT), "UTF-8").replace("+", "%20")
        val url = URL("https://api.chess.com/pub/player/$name/games/$path")
        repeat(3) { attempt ->
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", "ChessOpeningLearner/1.0 (Android)")
            try {
                when (connection.responseCode) {
                    200 -> return connection.inputStream.bufferedReader().use { it.readText() }
                    404 -> throw Failure("chess.com has no player called “$player”.")
                    429 -> {}
                    else -> throw Failure("chess.com isn't responding properly. Try again later.")
                }
            } catch (e: IOException) {
                // Connections drop now and then. Only the kind is logged, because the message can hold the username.
                Log.w("ChessCom", "No answer: ${e.javaClass.name}")
                if (attempt > 0) throw e
            } finally {
                connection.disconnect()
            }
            delay(5_000L * (attempt + 1))
        }
        throw Failure("chess.com is busy. Try again in a minute.")
    }

    @Serializable
    private class Archives(val archives: List<String>)

    override suspend fun months(player: String): List<Month> = withContext(Dispatchers.IO) {
        json.decodeFromString<Archives>(fetch("archives", player)).archives.reversed().mapNotNull { url ->
            val parts = url.split('/').takeLast(2).mapNotNull { it.toIntOrNull() }
            if (parts.size == 2) Month(parts[0], parts[1]) else null
        }
    }

    override suspend fun games(player: String, month: Month): List<Game> = withContext(Dispatchers.IO) {
        parse(fetch(month.path, player), player)
    }

    fun parse(text: String, player: String): List<Game> =
        json.decodeFromString<MonthlyArchive>(text).games.mapNotNull { Game.of(it, player) }
}
