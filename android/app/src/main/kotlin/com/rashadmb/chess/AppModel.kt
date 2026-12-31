package com.rashadmb.chess

import android.app.Application
import android.content.Context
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
import com.rashadmb.chess.core.*
import com.rashadmb.chess.ui.Palette
import com.rashadmb.chess.ui.Theme
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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

/** Everything the screens show, and the only place that changes it. */
class AppModel(app: Application) : AndroidViewModel(app) {
    // State

    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    init {
        Palette.theme = Theme.entries.firstOrNull { it.name == settings.getString("theme", null) } ?: Theme.GRAPHITE
    }

    private val store = Store(app.filesDir)

    var username by mutableStateOf(settings.getString("username", "")!!)
        private set
    var range by mutableStateOf(GameRange.entries.firstOrNull { it.name == settings.getString("range", null) } ?: GameRange.YEAR)
        private set

    /** Null shows every time control. */
    var timeClass by mutableStateOf(settings.getString("timeClass", null))
        private set

    /** What counts as a clean opening in the latest games. */
    var strictness by mutableStateOf(
        Strictness.entries.firstOrNull { it.name == settings.getString("strictness", null) } ?: Strictness.NORMAL)
        private set

    /** Which of the two helpers is open under the board. */
    var helper by mutableStateOf(Helper.entries.firstOrNull { it.name == settings.getString("helper", null) })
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
    /** The latest games, as far as they have been looked at. */
    var reviews by mutableStateOf(emptyList<GameReview>())
        private set
    /** Latest games still waiting for the engine. */
    var unreviewed by mutableIntStateOf(0)
        private set

    /** False until saved games have been read into the trees. */
    var isReady by mutableStateOf(false)
        private set

    var book by mutableStateOf(OpeningBook(""))
        private set
    private var names by mutableStateOf(emptyMap<Side, OpeningNames>())
    private var habits = emptyList<Habit>()

    /** What the player keeps getting wrong with both colors, costliest first. */
    var mistakes by mutableStateOf(emptyList<Moment>())
        private set
    private var frequent = emptyList<Moment>()

    /** Remembers what was solved and what was missed. */
    private var schedule = Schedule()

    /** The game on the board. */
    val round = Round(this, viewModelScope)

    /** The drawings of the places. Null until they are loaded. */
    var places by mutableStateOf<Places?>(null)
        private set
    private var verdicts = emptyMap<String, Verdict>()
    private val suggestions = HashMap<String, List<ScoredMove>>()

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
                val schedule = store.load("schedule", Schedule.serializer())
                val places = Places(app.assets.open("places.txt").bufferedReader().use { it.readText() })
                val book = OpeningBook(app.assets.open("openings.tsv").bufferedReader().use { it.readText() })
            }
        }
        archive = saved.archive ?: archive
        verdicts = saved.verdicts ?: verdicts
        schedule = saved.schedule ?: schedule
        book = saved.book
        places = saved.places
        refresh()
    }

    fun tree(side: Side) = trees.getValue(side)
    fun names(side: Side) = names[side] ?: OpeningNames(book, tree(side))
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

    fun judge(strictness: Strictness) {
        this.strictness = strictness
        settings.edit().putString("strictness", strictness.name).apply()
        updateReviews()
    }

    fun open(helper: Helper?) {
        this.helper = helper
        settings.edit().putString("helper", helper?.name).apply()
    }

    fun show(theme: Theme) {
        Palette.theme = theme
        settings.edit().putString("theme", theme.name).apply()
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
            val found = withContext(Dispatchers.Default) {
                val shown = archive.games.filter { it.date >= start && (timeClass == null || it.timeClass == timeClass) }
                object {
                    val trees = Side.entries.associateWith { GameTree(it, shown) }
                    val names = trees.mapValues { OpeningNames(book, it.value) }
                    val habits = trees.values.flatMap { it.habits() }.sortedByDescending { it.tally.total }
                    val frequent = trees.values.flatMap { Moment.frequent(it) }.sortedByDescending { it.weight }
                }
            }
            trees = found.trees
            names = found.names
            habits = found.habits
            frequent = found.frequent
            isReady = true
            updateMistakes()
            updateReviews()
            if (round.moment == null) startNext()
            // The first check of all moves takes long, so a few games come before it.
            reviewGames(5)
            checkHabits()
            reviewGames(REVIEWED_GAMES)
            // Someone who seldom repeats a mistake has the ones from their latest games to train.
            reviewGames(SEARCHED_GAMES)
        }
    }

    private fun updateMistakes() {
        mistakes = Moment.mistakes(habits, verdicts)
    }

    // Latest games

    private fun latestGames(count: Int): List<Game> =
        trees.values.flatMap { it.games.takeLast(count) }.sortedByDescending { it.date }.take(count)

    private fun updateReviews() {
        val latest = latestGames(REVIEWED_GAMES)
        reviews = latest.mapNotNull { GameReview.of(it, book, verdicts, tree(it.side), strictness) }
        unreviewed = latest.size - reviews.size
    }

    /** Judges every move of the latest games. */
    private suspend fun reviewGames(count: Int) {
        for (game in latestGames(count)) {
            val waiting = game.ownMoves.filter { it.id !in verdicts }
            if (waiting.isEmpty()) continue
            val found = HashMap<String, Verdict>()
            try {
                for (item in waiting) {
                    letScreensGoFirst()
                    found[item.id] = inBackground { Engine.judge(item.move, item.position) } ?: break
                }
            } finally {
                // Also when newer games interrupt this.
                verdicts = verdicts + found
                store.save("verdicts", verdictMap, verdicts)
            }
            updateReviews()
            updateMistakes()
        }
    }

    /** Asks the engine about the most played moves first. */
    private suspend fun checkHabits() {
        val waiting = habits.take(CHECKED_MOVES).filter { it.id !in verdicts }
        // In groups, because every change redraws the screens.
        for (group in waiting.chunked(10)) {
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
            updateMistakes()
            // These moves are in the latest games too.
            updateReviews()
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

    // Training

    /** The mistakes, and then the positions the player often gets and doesn't do well in. */
    private fun moments(branch: Branch?): List<Moment> {
        if (branch == null) return (mistakes + frequent).distinctBy { it.id }.ifEmpty { latestGames(1).map { Moment(it.side, it.moves.take(4), Moment.Reason.PICKED) } }
        val own = mistakes.filter { it in branch }
        return (own + Moment.frequent(tree(branch.side), branch.path)).distinctBy { it.id }
            .ifEmpty { listOf(Moment(branch.side, branch.path, Moment.Reason.PICKED)) }
    }

    /** Remembers how the game on the board went. A game without a move is passed over with [isSkipped]. */
    private fun close(isSkipped: Boolean) {
        val moment = round.moment ?: return
        if (round.isTouched) schedule = schedule.closed(moment, round.isMissed, round.good > 0, round.slips)
        else if (isSkipped && !round.isVisit) schedule = schedule.skipped(moment)
        store.save("schedule", Schedule.serializer(), schedule)
    }

    private fun startNext() {
        val (next, changed) = schedule.next(moments(round.branch), round.moment, round.branch)
        schedule = changed
        if (next != null) round.start(next)
    }

    fun next() {
        close(isSkipped = true)
        startNext()
    }

    /** From now on, only positions of a branch come up. */
    fun train(branch: Branch) {
        close(isSkipped = false)
        // The position it was picked in comes first, if it is one to train.
        val here = moments(branch).firstOrNull { it.path.size == branch.path.size }
        round.clear(branch)
        if (here != null) round.start(here) else startNext()
    }

    /** Trains what happened in a game. The one that was on the board comes back after it. */
    fun visit(review: GameReview) {
        close(isSkipped = false)
        round.start(review.moment(repeats(review)), isVisit = true)
    }

    /** Back from a single game, or from a branch, to the mix of all openings. */
    fun leaveScope() {
        close(isSkipped = false)
        round.clear(if (round.isVisit) round.branch else null)
        startNext()
    }

    /** The mistakes after some moves. */
    fun mistakes(side: Side, path: List<Move>) = mistakes.filter { it.side == side && it.path.startsWith(path) }

    /** How often the player has made the mistake of this game, in this and all other games. */
    fun repeats(review: GameReview): Int {
        val slip = review.slip ?: return 0
        return tree(review.side)[slip.path.position.key]?.branches?.firstOrNull { it.move == slip.move }?.tally?.total ?: 1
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

    /** The best three moves. Empty where the game is over. */
    suspend fun suggest(position: Position): List<ScoredMove> =
        suggestions[position.epd] ?: askEngine { Engine.best(position, 3) }
            .also { if (it.isNotEmpty()) suggestions[position.epd] = it }

    /** What the engine says about a move. */
    suspend fun verdict(move: Move, position: Position): Verdict? =
        verdicts[Verdict.id(move, position)] ?: askEngine { Engine.judge(move, position) }

    /** The opponent's next move after [path], or null when there is none. */
    suspend fun reply(path: List<Move>, side: Side): Move? {
        val position = path.position
        val played = tree(side)[position.key]?.branches.orEmpty()
        // The engine is only needed where the player's opponents haven't shown what they play.
        val engine = if (played.any { it.tally.total >= 2 }) emptyList() else suggest(position)
        return reply(played, engine, Random.nextDouble())
    }

    /** What the side that has just moved is up to. Null when that is nothing. */
    suspend fun threat(position: Position): Threat? {
        if (position.isCheck) return null
        val now = suggest(position).firstOrNull() ?: return null
        val passed = suggest(position.withTurn(position.turn.other)).firstOrNull() ?: return null
        return Comments.threat(position, now.score, passed)
    }

    /** The table of plans, read when it is first needed. */
    private val strategies by lazy {
        viewModelScope.async(Dispatchers.IO) { StrategyBook(app.assets.open("plans.tsv").bufferedReader().use { it.readText() }) }
    }

    /**
     * What strong players would do next as [side], without the moves in [hidden] and those that lose something. Empty when
     * that isn't clear.
     */
    suspend fun plan(position: Position, side: Side, hidden: Set<Move>): List<Idea> {
        if (position.isCheck) return emptyList()
        val book = strategies.await()
        val own = position.withTurn(side)
        val sound = HashSet<Move>()
        val unsound = HashSet(hidden)
        repeat(4) {
            val ideas = withContext(Dispatchers.Default) { book.ideas(position, side, unsound) }
            if (ideas.size < StrategyBook.MINIMUM) return emptyList()
            // Moves that only become possible later can't be checked yet.
            for (move in ideas.map { it.moves.first() }) if (move !in sound && own.isLegal(move)) {
                val isSound = (verdict(move, own)?.cost ?: 0.0) < Verdict.COSTLY
                (if (isSound) sound else unsound).add(move)
            }
            if (ideas.none { it.moves.first() in unsound }) return ideas
        }
        return emptyList()
    }

    companion object {
        private const val REVIEWED_GAMES = 40
        private const val CHECKED_MOVES = 500
        private const val SEARCHED_GAMES = 100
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
