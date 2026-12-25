package com.rashadmb.chess

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rashadmb.chess.core.Candidate
import com.rashadmb.chess.core.Continuation
import com.rashadmb.chess.core.Game
import com.rashadmb.chess.core.GameReview
import com.rashadmb.chess.core.GameTree
import com.rashadmb.chess.core.Habit
import com.rashadmb.chess.core.Lesson
import com.rashadmb.chess.core.MissedChance
import com.rashadmb.chess.core.Mistake
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.OpeningBook
import com.rashadmb.chess.core.OpeningResult
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.PuzzleRecord
import com.rashadmb.chess.core.Repertoire
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Verdict
import com.rashadmb.chess.core.familiarLines
import com.rashadmb.chess.core.habits
import com.rashadmb.chess.core.mistakes
import com.rashadmb.chess.core.ownMoves
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.puzzleCandidates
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.SetSerializer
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
    var lessons by mutableStateOf(emptyList<Lesson>())
        private set

    /** Positions from the player's games, found in the background. */
    private var foundPuzzles by mutableStateOf(emptyList<Puzzle>())
    var puzzleRecords by mutableStateOf(emptyMap<String, PuzzleRecord>())
        private set

    /** Lines that are being made longer, and how far that is. */
    class Extension(val side: Side, val done: Int, val total: Int)

    /** Set while lines are being made longer. */
    var extending by mutableStateOf<Extension?>(null)
        private set
    var weakOpenings by mutableStateOf(emptyList<OpeningResult>())
        private set

    /** The latest games, as far as they have been looked at. */
    var reviews by mutableStateOf(emptyList<GameReview>())
        private set
    var chances by mutableStateOf(emptyList<MissedChance>())
        private set

    /** Latest games still waiting for the engine. */
    var unreviewed by mutableIntStateOf(0)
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

    /** Verdict keys of the player's own moves, for each game. */
    private var steps: Map<String, List<String>> = emptyMap()
    private var verdicts by mutableStateOf(emptyMap<String, Verdict>())
    private val suggestions = HashMap<String, List<ScoredMove>>()
    private val continuations = HashMap<String, Continuation>()

    /** Positions that were already looked at for puzzles. */
    private var searchedForPuzzles = emptySet<String>()

    /** How many positions were looked at for puzzles since the app started. */
    private val puzzleSearches = HashMap<Side, Int>()

    /** Downloaded games that aren't in the trees yet. */
    private var hasUnshownGames = false

    /** Set while the app is on the screen. Android lets it run on without, but the engine shouldn't. */
    var isVisible = false

    /** Engine questions from the screens that are still being answered. */
    private var openRequests = 0
    private var refreshJob: Job? = null
    private var syncJob: Job? = null

    /** Reads what an earlier launch saved. Syncing has to wait for it. */
    private val loading = viewModelScope.launch {
        val saved = withContext(Dispatchers.IO) {
            object {
                val archive = store.load("games", GameArchive.serializer())
                val verdicts = store.load("verdicts", verdictMap)
                val puzzles = store.load("puzzles", puzzleList)
                val records = store.load("puzzle-records", recordMap)
                val searched = store.load("puzzles-searched", idSet)
                val book = OpeningBook(app.assets.open("openings.tsv").bufferedReader().use { it.readText() })
            }
        }
        archive = saved.archive ?: archive
        verdicts = saved.verdicts ?: verdicts
        foundPuzzles = saved.puzzles ?: foundPuzzles
        puzzleRecords = saved.records ?: puzzleRecords
        searchedForPuzzles = saved.searched ?: searchedForPuzzles
        book = saved.book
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
            foundPuzzles = emptyList()
            searchedForPuzzles = emptySet()
            puzzleSearches.clear()
            savePuzzles()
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
                // Left over from a sync that was interrupted.
                if (hasUnshownGames) refresh()
            } catch (e: CancellationException) {
                throw e // A newer sync has taken over.
            } catch (e: Exception) {
                if (hasUnshownGames) refresh()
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
        var isFirst = true
        months.forEachIndexed { index, month ->
            syncStatus = "Loading ${month.title}"
            val games = source.games(name, month)
            // Most syncs bring nothing new, and then all results still hold.
            if (archive.isNews(month, games)) hasUnshownGames = true
            archive = archive.replacing(month, games)
            // Show the newest games at once, and the rest when everything is in.
            if (hasUnshownGames && (isFirst || index == months.size - 1)) {
                refresh()
                isFirst = false
            }
        }
    }

    // Trees and mistakes

    private fun refresh() {
        hasUnshownGames = false
        refreshJob?.cancel()
        val archive = archive
        val start = range.start.epochSecond
        val timeClass = timeClass
        val book = book
        refreshJob = viewModelScope.launch {
            val weak = ArrayList<OpeningResult>()
            val keys = HashMap<String, List<String>>()
            val found = withContext(Dispatchers.Default) {
                val shown = archive.games.filter { it.date >= start && (timeClass == null || it.timeClass == timeClass) }
                for (game in shown) keys[game.url] = game.ownMoves.map { it.id }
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
            steps = keys
            isReady = true
            updateMistakes()
            updateReviews()
            unchecked = uncheckedHabits.size
            // The first check of all moves takes long, so a few games come before it.
            reviewGames(5)
            checkHabits()
            reviewGames(REVIEWED_GAMES)
            findPuzzles()
            // Missed chances are rare, so more games are searched for them once everything else is done.
            reviewGames(SEARCHED_GAMES)
        }
    }

    private fun updateMistakes() {
        val mistakes = Side.entries.flatMap { mistakes(habits[it].orEmpty(), verdicts, repertoire(it)) }
        lessons = Lesson.group(mistakes, book, trees)
    }

    // Latest games

    private fun latestGames(count: Int): List<Game> =
        trees.values.flatMap { it.games.takeLast(count) }.sortedByDescending { it.date }.take(count)

    private fun updateReviews() {
        val latest = latestGames(REVIEWED_GAMES)
        reviews = latest.mapNotNull { GameReview.of(it, book, verdicts) }
        unreviewed = latest.size - reviews.size
        chances = MissedChance.find(trees.values.flatMap { it.games }, steps, verdicts)
    }

    /** Judges every move of the latest games up to the first that really hurt. */
    private suspend fun reviewGames(count: Int) {
        for (game in latestGames(count)) {
            if (GameReview.of(game, book, verdicts) != null) continue
            val found = HashMap<String, Verdict>()
            try {
                for (item in game.ownMoves) {
                    val verdict = verdicts[item.id] ?: run {
                        letScreensGoFirst()
                        inBackground { Engine.judge(item.move, item.position)?.also { found[item.id] = it } }
                    }
                    if (verdict == null || GameReview.isSlip(item.move, verdict)) break
                }
            } finally {
                // Also when newer games interrupt this.
                verdicts = verdicts + found
                store.save("verdicts", verdictMap, verdicts)
            }
            updateReviews()
        }
        updateReviews()
    }

    private val uncheckedHabits get() = habits.values.flatten().filter { it.id !in verdicts }

    /** Asks the engine about the most played moves first. */
    private suspend fun checkHabits() {
        val waiting = uncheckedHabits.sortedByDescending { it.tally.total }
        unchecked = waiting.size
        // In groups, because every change redraws the screens.
        for ((index, group) in waiting.chunked(10).withIndex()) {
            val found = HashMap<String, Verdict>()
            try {
                for (habit in group) {
                    letScreensGoFirst()
                    inBackground { Engine.judge(habit.move, habit.position)?.let { found[habit.id] = it } }
                }
            } finally {
                // Also when newer games interrupt this.
                verdicts = verdicts + found
                store.save("verdicts", verdictMap, verdicts)
            }
            unchecked = maxOf(0, waiting.size - (index + 1) * 10)
            updateMistakes()
        }
    }

    /**
     * Runs engine work that nobody is waiting for, then rests as long as it took, or longer when the phone is warm or
     * saving power. When it is hot, or the app isn't on the screen, the work waits.
     */
    private suspend fun <T> inBackground(work: suspend () -> T): T {
        while (!isVisible) delay(1000)
        coolDown()
        val start = SystemClock.elapsedRealtime()
        val value = withContext(Engine.Background) { work() }
        val isStrained = heat > PowerManager.THERMAL_STATUS_NONE || power.isPowerSaveMode
        delay((SystemClock.elapsedRealtime() - start) * if (isStrained) 4 else 1)
        return value
    }

    private val power get() = getApplication<Application>().getSystemService(PowerManager::class.java)

    /** Android tells how warm the phone is since version 10. */
    private val heat get() = if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else 0

    /** Waits while the phone is hot. */
    private suspend fun coolDown() {
        while (heat >= PowerManager.THERMAL_STATUS_SEVERE) delay(5000)
    }

    /** Someone may be waiting for the engine on a screen. */
    private suspend fun letScreensGoFirst() {
        while (openRequests > 0) delay(100)
    }

    // Puzzles

    /** Puzzles from the player's mistakes, and from positions of the openings they play most. */
    fun puzzles(side: Side): List<Puzzle> {
        // Leaving the repertoire with a good move isn't wrong, so it makes no puzzle.
        val own = lessons.filter { it.side == side }.flatMap { it.mistakes }
            .filter { !isPlayable(it.habit.move, it.habit.position) }.map { Puzzle(it) }
        val known = own.mapTo(HashSet()) { it.id }
        return own + foundPuzzles.filter { it.side == side && it.id !in known }
    }

    fun reviewPuzzle(puzzle: Puzzle, correct: Boolean) {
        val record = puzzleRecords[puzzle.id] ?: PuzzleRecord()
        puzzleRecords = puzzleRecords + (puzzle.id to record.reviewed(correct, Instant.now().epochSecond))
        store.save("puzzle-records", recordMap, puzzleRecords)
    }

    private fun savePuzzles() {
        store.save("puzzles", puzzleList, foundPuzzles)
        store.save("puzzles-searched", idSet, searchedForPuzzles)
    }

    /**
     * Keeps a small stock of new puzzles for both colors. Each start of the app only looks at some positions, because
     * most of them make no puzzle and the engine is what warms up the phone.
     */
    private suspend fun findPuzzles() {
        fun isStocked(side: Side) = (puzzleSearches[side] ?: 0) >= 60 ||
            foundPuzzles.count { it.side == side && it.id !in puzzleRecords } >= 15
        if (Side.entries.all(::isStocked)) return
        val trees = trees
        val book = book
        val candidates = withContext(Dispatchers.Default) { trees.mapValues { it.value.puzzleCandidates(book) } }
        for ((side, positions) in candidates) {
            for (candidate in positions) {
                if (candidate.position.epd in searchedForPuzzles) continue
                if (isStocked(side)) break
                letScreensGoFirst()
                val puzzle = inBackground { makePuzzle(candidate, side) }
                val searched = puzzleSearches.merge(side, 1, Int::plus)!!
                searchedForPuzzles = searchedForPuzzles + candidate.position.epd
                if (puzzle != null) foundPuzzles = foundPuzzles + puzzle
                if (puzzle != null || searched % 20 == 0) savePuzzles()
            }
        }
        savePuzzles()
    }

    private suspend fun makePuzzle(candidate: Candidate, side: Side): Puzzle? {
        // The quick search drops most positions; the careful one confirms the rest.
        val best = listOf(false, true).map { carefully ->
            val found = Engine.best(candidate.position, 2, carefully)
            val first = found.firstOrNull() ?: return null
            if (!Puzzle.isInstructive(first.move, first.score, found.getOrNull(1)?.score, candidate.path.lastOrNull())) return null
            first.move
        }.last()
        return Puzzle(side, candidate.path, best, candidate.played.takeIf { it != best }, candidate.games)
    }

    // Engine

    private suspend fun <T> askEngine(question: suspend () -> T): T {
        openRequests++
        try {
            return question()
        } finally {
            openRequests--
        }
    }

    /** The engine's favourite moves, for browsing. */
    suspend fun suggest(position: Position): List<ScoredMove> =
        suggestions[position.epd] ?: askEngine { Engine.best(position, 3) }
            .also { if (it.isNotEmpty()) suggestions[position.epd] = it }

    /** What happens after a move with best play from both sides. */
    suspend fun follow(move: Move, position: Position): Continuation {
        val key = Verdict.id(move, position)
        return continuations[key] ?: askEngine { Engine.follow(move, position) }.also { continuations[key] = it }
    }

    /** Winning chance that a move gives away, in percentage points. */
    suspend fun cost(move: Move, position: Position): Double = verdict(move, position)?.cost ?: 0.0

    /** Moves that give away [doubt] or more have been searched carefully. */
    suspend fun verdict(move: Move, position: Position, doubt: Double = Mistake.THRESHOLD): Verdict? =
        verdicts[Verdict.id(move, position)]?.takeIf { it.cost !in doubt..<Mistake.THRESHOLD }
            ?: askEngine { Engine.judge(move, position, doubt) }

    /** Whether the engine has nothing serious against a move that isn't in the repertoire. */
    private fun isPlayable(move: Move, position: Position) =
        (verdicts[Verdict.id(move, position)]?.cost ?: 0.0) < Mistake.THRESHOLD

    /** Said instead of an explanation when a move only differs from the repertoire. */
    fun playableNote(move: Move, better: Move, position: Position): String? {
        if (!repertoire(position.turn).contains(better, position.key) || !isPlayable(move, position)) return null
        return "${position.san(move)} is playable, but your repertoire has ${position.san(better)} here."
    }

    /** What the engine said about a move while looking for mistakes. */
    fun score(move: Move, position: Position): Int? = verdicts[Verdict.id(move, position)]?.playedScore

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
        extendLines(side)
    }

    /**
     * Adds the opponents' other move orders, and carries short lines on to move 12: with the moves from the
     * player's games where there are any, otherwise with the engine's.
     */
    fun extendLines(side: Side) {
        if (extending != null) return
        val tree = tree(side)
        val bad = verdicts.filterValues { it.cost >= Mistake.THRESHOLD }.keys
        for (line in repertoire(side).moveOrders(tree, bad).take(30)) edit(side) { it.adding(line) }
        val short = repertoire(side).shortLines()
        extending = Extension(side, 0, short.size)
        viewModelScope.launch {
            askEngine {
                short.forEachIndexed { index, start ->
                    coolDown()
                    val line = extended(start, side, tree, bad)
                    edit(side) { it.adding(line) }
                    extending = Extension(side, index + 1, short.size)
                }
            }
            extending = null
            updateMistakes()
        }
    }

    private suspend fun extended(start: List<Move>, side: Side, tree: GameTree, bad: Set<String>): List<Move> {
        var line = start
        while (line.size < Repertoire.DEPTH) {
            val position = line.position
            // It has come back to a position with an answer.
            if (position.turn == side && repertoire(side).answers(position.key).isNotEmpty()) break
            val played = tree[position.key]?.branches?.firstOrNull()
                ?.takeIf { it.tally.total >= 2 && Verdict.id(it.move, position) !in bad }?.move
            line = line + (played ?: Engine.best(position, 1).firstOrNull()?.move ?: break)
        }
        return line
    }

    /** Repertoire lines by opening family, the largest first. */
    fun openings(side: Side): List<Opening> = repertoire(side).lines()
        .groupBy { book.name(it)?.family ?: "Other" }
        .map { (name, lines) -> Opening(name, lines) }
        .sortedWith(compareByDescending<Opening> { it.lines.size }.thenBy { it.name })

    /** Places to play on from: where the repertoire's lines end, or where the player's games stop being familiar. */
    fun playOnStarts(side: Side): Map<String, List<List<Move>>> = repertoire(side).lines().filter { it.size >= 6 }
        .ifEmpty { tree(side).familiarLines() }
        .filter { it.position.legalMoves().isNotEmpty() }
        .groupBy { book.name(it)?.family ?: "Other" }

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
        private const val REVIEWED_GAMES = 20
        private const val SEARCHED_GAMES = 100
        private val verdictMap = MapSerializer(String.serializer(), Verdict.serializer())
        private val puzzleList = ListSerializer(Puzzle.serializer())
        private val recordMap = MapSerializer(String.serializer(), PuzzleRecord.serializer())
        private val idSet = SetSerializer(String.serializer())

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
