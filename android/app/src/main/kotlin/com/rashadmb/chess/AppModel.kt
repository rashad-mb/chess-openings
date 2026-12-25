package com.rashadmb.chess

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rashadmb.chess.core.Continuation
import com.rashadmb.chess.core.GameTree
import com.rashadmb.chess.core.Habit
import com.rashadmb.chess.core.Mistake
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.OpeningBook
import com.rashadmb.chess.core.OpeningResult
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Repertoire
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Verdict
import com.rashadmb.chess.core.habits
import com.rashadmb.chess.core.mistakes
import com.rashadmb.chess.core.weakOpenings
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

enum class GameRange(val title: String) {
    QUARTER("Last 3 months"), YEAR("Last 12 months"), ALL("All games");

    val start: Instant
        get() = when (this) {
            QUARTER -> ZonedDateTime.now().minusMonths(3).toInstant()
            YEAR -> ZonedDateTime.now().minusYears(1).toInstant()
            ALL -> Instant.EPOCH
        }
}

/** Repertoire lines of one opening family. */
data class Opening(val name: String, val lines: List<List<Move>>)

/** Everything the screens show, and the only place that changes it. */
class AppModel(app: Application) : AndroidViewModel(app) {
    // State

    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val store = Store(app.filesDir)

    var username by mutableStateOf(settings.getString("username", "")!!)
        private set
    var range by mutableStateOf(GameRange.entries.firstOrNull { it.name == settings.getString("range", null) } ?: GameRange.YEAR)
        private set

    /** Null shows every time control. */
    var timeClass by mutableStateOf(settings.getString("timeClass", null))
        private set

    var archive by mutableStateOf(GameArchive())
        private set
    var isSyncing by mutableStateOf(false)
        private set
    var syncStatus by mutableStateOf("")
        private set
    var syncError by mutableStateOf<String?>(null)
        private set

    private var trees by mutableStateOf(Side.entries.associateWith { GameTree(it) })
    var mistakes by mutableStateOf(emptyList<Mistake>())
        private set
    var weakOpenings by mutableStateOf(emptyList<OpeningResult>())
        private set

    /** Moves still waiting for the engine. */
    var unchecked by mutableIntStateOf(0)
        private set

    /** False until saved games have been read into the trees. */
    var isReady by mutableStateOf(false)
        private set

    private var repertoires by mutableStateOf(
        Side.entries.associateWith { store.load(it.file, Repertoire.Json) ?: Repertoire(it) })

    var book by mutableStateOf(OpeningBook(""))
        private set
    private var habits: Map<Side, List<Habit>> = emptyMap()
    private var verdicts by mutableStateOf(emptyMap<String, Verdict>())
    private val suggestions = HashMap<String, List<EngineMove>>()

    /** Engine questions from the screens that are still being answered. */
    private var openRequests = 0
    private var refreshJob: Job? = null
    private var syncJob: Job? = null

    /** Reads what an earlier launch saved. Syncing has to wait for it. */
    private val loading = viewModelScope.launch {
        withContext(Dispatchers.IO) {
            val saved = store.load("games", GameArchive.serializer())
            val checked = store.load("verdicts", verdictMap)
            val names = OpeningBook(app.assets.open("openings.tsv").bufferedReader().use { it.readText() })
            Triple(saved, checked, names)
        }.let { (saved, checked, names) ->
            archive = saved ?: archive
            verdicts = checked ?: verdicts
            book = names
        }
        refresh()
    }

    fun tree(side: Side) = trees.getValue(side)
    fun repertoire(side: Side) = repertoires.getValue(side)
    val gameCount get() = trees.values.sumOf { it.games.size }
    val timeClasses: List<String>
        get() {
            val used = archive.games.mapTo(HashSet()) { it.timeClass }
            return listOf("bullet", "blitz", "rapid", "daily").filter { it in used }
        }

    // Syncing

    fun show(range: GameRange) {
        this.range = range
        settings.edit().putString("range", range.name).apply()
        refresh()
        sync()
    }

    fun show(timeClass: String?) {
        this.timeClass = timeClass
        settings.edit().putString("timeClass", timeClass).apply()
        refresh()
    }

    fun signIn(text: String) {
        val name = text.trim()
        if (name.isEmpty() || name.equals(username, ignoreCase = true)) return
        syncJob?.cancel()
        username = name
        settings.edit().putString("username", name).apply()
        viewModelScope.launch {
            loading.join()
            archive = GameArchive()
            store.save("games", GameArchive.serializer(), archive)
            refresh()
            sync()
        }
    }

    fun syncIfStale() {
        viewModelScope.launch {
            loading.join()
            if (!isSyncing && Instant.now().epochSecond - (archive.synced ?: 0) > 600) sync()
        }
    }

    fun sync() {
        if (username.isEmpty()) return
        syncJob?.cancel()
        isSyncing = true
        syncError = null
        syncStatus = "Looking for games"
        syncJob = viewModelScope.launch {
            loading.join()
            try {
                download()
                archive = archive.synced()
            } catch (e: CancellationException) {
                throw e // A newer sync has taken over.
            } catch (e: Exception) {
                refresh()
                syncError = when (e) {
                    is ChessCom.Failure -> e.message
                    is IOException -> "Couldn't reach chess.com. Check your connection and try again."
                    else -> "chess.com isn't responding properly. Try again later."
                }
            }
            store.save("games", GameArchive.serializer(), archive)
            isSyncing = false
        }
    }

    private suspend fun download() {
        val name = username
        val months = source.months(name).filter { it.end > range.start && !archive.isComplete(it) }
        months.forEachIndexed { index, month ->
            syncStatus = "Loading ${month.title}"
            archive = archive.replacing(month, source.games(name, month))
            // Show the newest games at once, and the rest when everything is in.
            if (index == 0 || index == months.size - 1) refresh()
        }
    }

    // Trees and mistakes

    private fun refresh() {
        refreshJob?.cancel()
        val archive = archive
        val start = range.start.epochSecond
        val timeClass = timeClass
        val book = book
        refreshJob = viewModelScope.launch {
            val weak = ArrayList<OpeningResult>()
            val found = withContext(Dispatchers.Default) {
                val shown = archive.games.filter { it.date >= start && (timeClass == null || it.timeClass == timeClass) }
                Side.entries.associateWith { side ->
                    val tree = GameTree(side, shown)
                    // With few games, a single occurrence is all there is to go on.
                    val isSmall = tree.games.size < 30
                    weak += tree.weakOpenings(book, if (isSmall) 2 else 5)
                    tree to tree.habits(if (isSmall) 1 else 2).take(300)
                }
            }
            trees = found.mapValues { it.value.first }
            habits = found.mapValues { it.value.second }
            weakOpenings = weak.sortedByDescending { it.pointsLost }
            isReady = true
            updateMistakes()
            checkHabits()
        }
    }

    private fun updateMistakes() {
        mistakes = Side.entries
            .flatMap { mistakes(habits[it].orEmpty(), verdicts, repertoire(it)) }
            .sortedWith(Mistake.costliestFirst)
    }

    /** Asks the engine about the most played moves first. */
    private suspend fun checkHabits() {
        val waiting = habits.values.flatten().filter { it.id !in verdicts }.sortedByDescending { it.tally.total }
        unchecked = waiting.size
        waiting.forEachIndexed { index, habit ->
            // Someone is waiting for the engine on another screen, so let them go first.
            while (openRequests > 0) delay(100)
            Engine.judge(habit.move, habit.position)?.let { verdicts = verdicts + (habit.id to it) }
            viewModelScope.ensureActive()
            unchecked = waiting.size - index - 1
            if (index % 10 == 9 || unchecked == 0) {
                updateMistakes()
                store.save("verdicts", verdictMap, verdicts)
            }
        }
    }

    private suspend fun <T> askEngine(question: suspend () -> T): T {
        openRequests++
        try {
            return question()
        } finally {
            openRequests--
        }
    }

    /** The engine's favourite moves, for browsing. */
    suspend fun suggest(position: Position): List<EngineMove> =
        suggestions[position.epd] ?: askEngine { Engine.best(position, 3) }
            .also { if (it.isNotEmpty()) suggestions[position.epd] = it }

    /** What happens after a move with best play from both sides. */
    suspend fun follow(move: Move, position: Position): Continuation = askEngine { Engine.follow(move, position) }

    /** What the engine said about a move while looking for mistakes. */
    fun score(move: Move, position: Position): Int? = verdicts["${position.epd}|${move.uci}"]?.playedScore

    // Repertoire

    private val Side.file get() = if (this == Side.WHITE) "repertoire-white" else "repertoire-black"

    /** How many games make a move common enough to prepare for: 1 in 100, but at least 2. */
    fun commonGames(side: Side) = maxOf(2, tree(side).games.size / 100)

    private fun edit(side: Side, change: (Repertoire) -> Repertoire) {
        val changed = change(repertoire(side))
        repertoires = repertoires + (side to changed)
        store.save(side.file, Repertoire.Json, changed)
    }

    fun add(line: List<Move>, side: Side) {
        edit(side) { it.adding(line) }
        updateMistakes()
    }

    fun remove(move: Move, position: Position, side: Side) {
        edit(side) { it.removing(move, position) }
        updateMistakes()
    }

    fun buildRepertoire(side: Side) {
        edit(side) { it.adding(tree(side), verdicts, commonGames(side)) }
        updateMistakes()
    }

    /** Repertoire lines by opening family, the largest first. */
    fun openings(side: Side): List<Opening> = repertoire(side).lines()
        .groupBy { book.name(it)?.family ?: "Other" }
        .map { (name, lines) -> Opening(name, lines) }
        .sortedWith(compareByDescending<Opening> { it.lines.size }.thenBy { it.name })

    /** The player's own moves in some lines: how many they got right last time, and how many there are. */
    fun progress(side: Side, lines: List<List<Move>>): Pair<Int, Int> {
        val items = lines.flatMapTo(HashSet()) { repertoire(side).answersIn(it) }
        return items.count { it.card!!.isKnown } to items.size
    }

    fun review(move: Move, position: Position, side: Side, correct: Boolean) =
        edit(side) { it.reviewed(move, position.key, correct) }

    /** Writes both repertoires to a file the user has picked. Returns whether that worked. */
    suspend fun backup(to: Uri): Boolean {
        val text = json.encodeToString(Repertoire.backup, Side.entries.map(::repertoire))
        return withContext(Dispatchers.IO) {
            try {
                getApplication<Application>().contentResolver.openOutputStream(to, "wt")!!.use { it.write(text.toByteArray()) }
                true
            } catch (e: IOException) {
                false
            }
        }
    }

    /** Adds the moves from a backup to the repertoires, and returns how many were new, or null when it isn't one. */
    suspend fun restore(from: Uri): Int? {
        val saved = withContext(Dispatchers.IO) {
            try {
                val text = getApplication<Application>().contentResolver.openInputStream(from)!!.bufferedReader().use { it.readText() }
                json.decodeFromString(Repertoire.backup, text)
            } catch (e: IOException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        } ?: return null
        val before = repertoires.values.sumOf { it.count }
        for (item in saved) edit(item.side) { it.merged(item) }
        updateMistakes()
        return repertoires.values.sumOf { it.count } - before
    }

    companion object {
        private val verdictMap = MapSerializer(String.serializer(), Verdict.serializer())

        /** Tests put their own games here. */
        internal var source: GameSource = ChessCom
    }
}

private val json = Json { ignoreUnknownKeys = true }

/** JSON files in the app's private folder. */
private class Store(private val folder: File) {
    private val writer = Executors.newSingleThreadExecutor()

    private fun file(name: String) = AtomicFile(File(folder, "$name.json"))

    fun <T> load(name: String, type: KSerializer<T>): T? = try {
        json.decodeFromString(type, file(name).readFully().decodeToString())
    } catch (e: IOException) {
        null
    } catch (e: SerializationException) {
        Log.w("Store", "Could not read $name", e)
        null
    }

    /** Saves in the background, in the order of the calls. */
    fun <T> save(name: String, type: KSerializer<T>, value: T) = writer.execute {
        val file = file(name)
        val stream = file.startWrite()
        try {
            stream.write(json.encodeToString(type, value).toByteArray())
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            Log.w("Store", "Could not save $name", e)
        }
    }
}
