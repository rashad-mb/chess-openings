package com.rashadmb.chess.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class Outcome { WIN, DRAW, LOSS }

/** One chess.com game, reduced to what the opening tools need. */
@Serializable
data class Game(
    val url: String,
    /** Seconds since 1970. */
    val date: Long,
    val timeClass: String,
    val side: Side,
    val outcome: Outcome,
    val opponent: String,
    val moves: List<Move>,
) {
    companion object {
        /** How many plies of each game are kept. */
        const val PLIES = 30

        /** Null for variants, games from a set-up position and games without moves. */
        fun of(entry: MonthlyArchive.Entry, username: String): Game? {
            val pgn = entry.pgn
            if (entry.rules != "chess" || pgn == null || "[FEN " in pgn) return null
            val isWhite = entry.white.username.equals(username, ignoreCase = true)
            val me = if (isWhite) entry.white else entry.black
            val them = if (isWhite) entry.black else entry.white
            val moves = parseMoves(pgn, PLIES)
            if (moves.isEmpty()) return null
            return Game(
                url = entry.url,
                date = entry.endTime,
                timeClass = entry.timeClass,
                side = if (isWhite) Side.WHITE else Side.BLACK,
                outcome = if (me.result == "win") Outcome.WIN else if (them.result == "win") Outcome.LOSS else Outcome.DRAW,
                opponent = them.username,
                moves = moves)
        }
    }
}

/** The chess.com "games by month" response. */
@Serializable
data class MonthlyArchive(val games: List<Entry>) {
    @Serializable
    data class Player(val username: String, val result: String)

    @Serializable
    data class Entry(
        val url: String,
        val pgn: String? = null,
        @SerialName("end_time") val endTime: Long,
        @SerialName("time_class") val timeClass: String,
        val rules: String,
        val white: Player,
        val black: Player,
    )
}

/** Reads the main line of a PGN from the starting position, stopping at [limit] plies or at the first unreadable move. */
fun parseMoves(pgn: String, limit: Int): List<Move> {
    val moves = ArrayList<Move>()
    var position = Position.START
    val token = StringBuilder()
    val closers = ArrayDeque<Char>() // open tags, comments and variations

    /** Returns false when reading should stop. */
    fun finish(): Boolean {
        // "12.e4" and "12." both start with the move number.
        val text = token.substring(token.lastIndexOf(".") + 1)
        token.clear()
        if (text.isEmpty() || text[0] == '$') return true
        val move = position.move(text) ?: return false
        moves.add(move)
        position = position.after(move)
        return moves.size < limit
    }

    for (c in pgn) {
        val closer = closers.lastOrNull()
        if (closer != null) {
            if (c == closer) {
                closers.removeLast()
            } else if (closer == ')') {
                if (c == '(') closers.addLast(')')
                if (c == '{') closers.addLast('}')
            }
            continue
        }
        when (c) {
            '[', '{', '(' -> {
                if (!finish()) return moves
                closers.addLast(if (c == '[') ']' else if (c == '{') '}' else ')')
            }
            ' ', '\n', '\r', '\t' -> if (!finish()) return moves
            else -> token.append(c)
        }
    }
    finish()
    return moves
}

/** Opening names by position. */
class OpeningBook(tsv: String) {
    data class Entry(val eco: String, val name: String) {
        /** "Sicilian Defense" for "Sicilian Defense: Najdorf Variation", and "King's Indian Attack" for "King's Indian Attack, with e6". */
        val family get() = name.substringBefore(':').substringBefore(", with ")
    }

    private val entries: Map<Long, Entry> = buildMap {
        for (line in tsv.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size == 3) Position.of(parts[0])?.let { put(it.key, Entry(parts[1], parts[2])) }
        }
    }

    operator fun get(key: Long): Entry? = entries[key]

    /** The last named position on the way. */
    fun name(moves: List<Move>): Entry? {
        var position = Position.START
        var found: Entry? = null
        for (move in moves) {
            position = position.after(move)
            found = entries[position.key] ?: found
        }
        return found
    }
}
