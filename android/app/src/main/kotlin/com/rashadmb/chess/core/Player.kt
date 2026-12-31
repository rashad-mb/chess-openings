package com.rashadmb.chess.core

import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** What chess.com tells about the player. It is kept on the phone, to fit the app to them. */
@Serializable
data class Player(
    val name: String,
    /** In seconds since 1970. */
    val joined: Long? = null,
    val status: String? = null,
    val league: String? = null,
    /** By time control, such as "blitz". */
    val ratings: Map<String, Rating> = emptyMap(),
    /** The best puzzle rating. */
    val puzzles: Int? = null,
    /** Games by month and time control, such as "2026-12" and "blitz", as far as they were loaded. */
    val activity: Map<String, Map<String, Int>> = emptyMap(),
) {
    @Serializable
    data class Rating(val now: Int, val best: Int?, val win: Int, val draw: Int, val loss: Int) {
        val games get() = win + draw + loss
    }

    enum class Level { BEGINNER, INTERMEDIATE, ADVANCED, EXPERT }

    /** The time control with the most games, not counting daily chess unless there is nothing else. */
    val favorite: String? get() = ratings.maxWithOrNull(compareBy({ it.key != "daily" }, { it.value.games }))?.key

    /** By the best of the current ratings. */
    val level: Level? get() = ratings.values.maxOfOrNull { it.now }?.let {
        if (it < 1000) Level.BEGINNER else if (it < 1500) Level.INTERMEDIATE else if (it < 2000) Level.ADVANCED else Level.EXPERT
    }

    val since: Int? get() = joined?.let { Instant.ofEpochSecond(it).atZone(ZoneOffset.UTC).year }

    fun with(games: List<Game>) = copy(activity = games
        .groupBy { Instant.ofEpochSecond(it.date).atZone(ZoneOffset.UTC).toLocalDate().toString().take(7) }
        .mapValues { month -> month.value.groupingBy { it.timeClass }.eachCount() }.toSortedMap())

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        @Serializable
        private class Profile(val joined: Long? = null, val status: String? = null, val league: String? = null)

        @Serializable
        private class Points(val rating: Int = 0)

        @Serializable
        private class Results(val win: Int = 0, val draw: Int = 0, val loss: Int = 0)

        @Serializable
        private class Stats(val last: Points? = null, val best: Points? = null, val record: Results? = null)

        @Serializable
        private class Tactics(val highest: Points? = null)

        /** From the "player" and "stats" responses of chess.com. */
        fun of(name: String, profile: String, stats: String): Player {
            val about = json.decodeFromString<Profile>(profile)
            val all = json.decodeFromString<JsonObject>(stats)
            val ratings = listOf("bullet", "blitz", "rapid", "daily").mapNotNull { kind ->
                val found = all["chess_$kind"]?.let { json.decodeFromJsonElement(Stats.serializer(), it) } ?: return@mapNotNull null
                val record = found.record ?: Results()
                found.last?.let { kind to Rating(it.rating, found.best?.rating, record.win, record.draw, record.loss) }
            }.toMap()
            val puzzles = all["tactics"]?.let { json.decodeFromJsonElement(Tactics.serializer(), it) }?.highest?.rating
            return Player(name, about.joined, about.status, about.league, ratings, puzzles)
        }
    }
}
