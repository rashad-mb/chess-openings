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
import kotlin.random.Random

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

    /** Learns openings without an account. */
    var isGuest by mutableStateOf(settings.getBoolean("guest", false))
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

    /** Whether the engine's lines are open above the board. */
    var showsLines by mutableStateOf(settings.getBoolean("lines", false))
        private set

    /** What chess.com tells about the player. */
    var player by mutableStateOf<Player?>(null)
        private set

    /** Set from the moment the player gives their name until there is something to play. */
    var isStarting by mutableStateOf(false)
        private set
    /** The first search ends at a mistake. Otherwise the app opens with the openings. */
    var hasJustStarted = false
    var startError by mutableStateOf<String?>(null)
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
    private var ownMoves = emptyList<OwnMove>()

    /** Mistakes that keep coming back, costliest first. */
    var holes by mutableStateOf(emptyList<Hole>())
        private set

    /** Mistakes that happened only twice so far, costliest first. */
    var twice by mutableStateOf(emptyList<Hole>())
        private set

    /** How many games the search for holes has looked through, and how many there are. */
    var searched by mutableIntStateOf(0)
        private set
    var searchable by mutableIntStateOf(0)
        private set

    /** Whether the engine still looks for holes. */
    var isSearching by mutableStateOf(true)
        private set

    /** All other mistakes in the opening, costliest first. */
    var mistakes by mutableStateOf(emptyList<Spot>())
        private set
    private var frequent = emptyList<Spot>()
    private var queue = Queue(emptyList())

    /** The order in which positions came up since the launch. */
    private val trained = HashMap<String, Int>()

    /** The branch that is trained on its own. Null for everything. */
    var branch by mutableStateOf<Branch?>(null)
        private set

    /** The position on the board was picked from the list of games. */
    var isVisit by mutableStateOf(false)
        private set

    /** The game on the board. */
    val round = Round(this, viewModelScope)

    /** The lesson on the board of Openings. */
    val lessonRound = Round(this, viewModelScope)

    /** All openings to learn. Null until they are loaded. */
    var courses by mutableStateOf<Courses?>(null)
        private set
    var learning by mutableStateOf(Learning())
        private set

    /** The opening the player is in. Null for the list. */
    var course by mutableStateOf<Course?>(null)
        private set

    /** Positions the player has no steady answer to, by their color, the costliest first. */
    var gaps by mutableStateOf(emptyMap<Side, List<Courses.Gap>>())
        private set

    /** The drawings of the places. Null until they are loaded. */
    var places by mutableStateOf<Places?>(null)
        private set
    private var verdicts = emptyMap<String, Verdict>()
    private var glances = emptyMap<Long, Glance>()
    /** Not yet in [glances], and not saved. */
    private val newGlances = HashMap<Long, Glance>()
    /** The games that the search is through with. */
    private var searchedUrls = HashSet<String>()
    private var looks = emptyMap<String, Look>()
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
                val glances = store.load("glances", glanceMap)
                val looks = store.load("looks", lookMap)
                val player = store.load("player", Player.serializer())
                val places = Places(app.assets.open("places.txt").bufferedReader().use { it.readText() })
                val courses = Courses(app.assets.open("lessons.tsv").bufferedReader().use { it.readText() })
                val learning = store.load("learning", Learning.serializer())
                val book = OpeningBook(app.assets.open("openings.tsv").bufferedReader().use { it.readText() })
            }
        }
        archive = saved.archive ?: archive
        verdicts = saved.verdicts ?: verdicts
        glances = saved.glances ?: glances
        looks = saved.looks ?: looks
        player = saved.player
        book = saved.book
        places = saved.places
        learning = saved.learning ?: learning
        courses = saved.courses
        course = saved.courses[settings.getString("course", null)]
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

    fun toggleLines() {
        showsLines = !showsLines
        settings.edit().putBoolean("lines", showsLines).apply()
        round.updateLines()
        if (lessonRound.lesson != null) lessonRound.updateLines()
    }

    /** The first launch of somebody who wants to learn openings first. */
    fun startAsGuest() {
        isGuest = true
        settings.edit().putBoolean("guest", true).apply()
    }

    fun show(theme: Theme) {
        Palette.theme = theme
        settings.edit().putString("theme", theme.name).apply()
    }

    /** The first launch: checks the name, gets the games, and opens the board as soon as there is something to play. */
    fun start(text: String) {
        val name = text.trim()
        if (name.isEmpty() || isStarting) return
        isStarting = true
        startError = null
        viewModelScope.launch {
            try {
                player = source.player(name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                startError = describe(e)
                isStarting = false
                return@launch
            }
            signIn(name)
            val began = SystemClock.elapsedRealtime()
            // A hole says more than a single mistake, so it gets some time to show up.
            while (syncError == null) {
                val time = SystemClock.elapsedRealtime() - began
                val isOver = isReady && !isSyncing && (gameCount == 0 || !isSearching)
                // The costliest single mistake comes next, and positions without any only if that takes too long as well.
                val isDone = holes.any { !it.isClosed } || isOver || time > PATIENCE && mistakes.isNotEmpty() || time > PATIENCE * 2 && gameCount > 0
                if (isDone && time > 3_000) break
                delay(100)
            }
            if (round.spot == null || round.good == 0) startNext(isFresh = true)
            hasJustStarted = true
            isStarting = false
        }
    }

    fun signIn(text: String) {
        val name = text.trim()
        if (name.isEmpty() || name.equals(username, ignoreCase = true)) return
        syncJob?.cancel()
        username = name
        isReady = false
        isSearching = true
        settings.edit().putString("username", name).remove("hole").apply()
        if (!name.equals(player?.name, ignoreCase = true)) player = null
        isSyncing = true
        viewModelScope.launch {
            loading.join()
            archive = GameArchive()
            store.save("games", GameArchive.serializer(), archive)
            round.clear()
            queue = Queue(emptyList())
            branch = null
            isVisit = false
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
                updatePlayer()
            } catch (e: CancellationException) {
                throw e // A newer sync has taken over.
            } catch (e: Exception) {
                if (hasUnshownGames) refresh()
                syncError = describe(e)
            }
            store.save("games", GameArchive.serializer(), archive)
            isSyncing = false
        }
    }

    private fun describe(e: Exception) = when (e) {
        is ChessCom.Failure -> e.message
        is IOException -> "Couldn't reach chess.com. Check your connection and try again."
        else -> "chess.com isn't responding properly. Try again later."
    }

    /** Ratings, experience and how much the player plays, for features that fit the app to them. */
    private suspend fun updatePlayer() {
        val found = source.player(username).with(archive.games)
        player = found
        store.save("player", Player.serializer(), found)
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

    // Trees

    private fun refresh() {
        hasUnshownGames = false
        refreshJob?.cancel()
        saveResults()
        val glances = glances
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
                    val frequent = trees.values.flatMap { it.frequent() }.sortedByDescending { it.games }
                    val moves = OwnMove.of(shown)
                    val searched = Holes.searched(moves, glances)
                }
            }
            trees = found.trees
            names = found.names
            ownMoves = found.moves
            searchable = found.moves.distinctBy { it.game.url }.size
            searchedUrls = HashSet(found.searched)
            searched = searchedUrls.size
            frequent = found.frequent
            // Everything found earlier still holds. Most of the time, only a few new games are left, or nothing at all.
            val waiting = findHoles()
            isSearching = searched < searchable || waiting.any { it.id !in looks }
            isReady = true
            findGaps()
            updateReviews()
            if (round.spot == null) startNext()
            // The search takes a while, so a few games come before it.
            reviewGames(5)
            lookAtSuspects()
            for (games in STAGES) {
                searchHoles(games)
                // All games together can take very long, and the list of games shouldn't wait for that.
                if (games == LISTED_AFTER) reviewGames(REVIEWED_GAMES)
            }
            isSearching = false
            reviewGames(REVIEWED_GAMES)
            // Someone who seldom repeats a mistake has the ones from their latest games to train.
            reviewGames(SEARCHED_GAMES)
        }
    }

    // Holes

    /** Finds the holes in what the engine has seen so far. */
    private suspend fun findHoles(): List<OwnMove> {
        val moves = ownMoves
        val glances = glances
        val looks = looks
        val verdicts = verdicts
        val book = book
        return withContext(Dispatchers.Default) {
            val suspects = Holes.suspects(moves, glances)
            val holes = Holes.find(moves, suspects, looks) { book.name(it)?.family ?: "Opening" }
            Triple(suspects, holes, mistakes(moves, verdicts, holes.filter { it.isConfirmed }))
        }.let { (suspects, holes, mistakes) ->
            this.holes = holes.filter { it.isConfirmed }
            this.twice = holes.filter { !it.isConfirmed && !it.isClosed }
            this.mistakes = mistakes
            suspects
        }
    }

    /** Goes through the latest games: a quick look at every position, then a longer one at what looks bad in several games. */
    private suspend fun searchHoles(games: Int) {
        val latest = ownMoves.map { it.game }.distinctBy { it.url }.sortedByDescending { it.date }.take(games).mapTo(HashSet()) { it.url }
            .also { it.removeAll(searchedUrls) }
        // Without new games, one look at the results is enough.
        if (latest.isEmpty() && games < Int.MAX_VALUE) return
        suspend fun glance(position: Position): Glance? = glances[position.key] ?: newGlances[position.key] ?: run {
            letScreensGoFirst()
            val found = inBackground { Engine.glance(position) } ?: return@run null
            newGlances[position.key] = found
            if (newGlances.size >= 200) saveResults()
            found
        }
        val byGame = ownMoves.filter { it.game.url in latest }.groupBy { it.game }
        for ((game, moves) in byGame.entries.sortedByDescending { it.key.date }) {
            for (move in moves) {
                val before = glance(move.position) ?: continue
                // The best move can't be a mistake.
                if (before.best != move.move) glance(move.after)
            }
            searchedUrls.add(game.url)
            searched = searchedUrls.size
        }
        saveResults()
        lookAtSuspects()
        // Without a hole, the costliest single mistakes are what there is to train.
        // What costs most at first sight often turns out fine, so more of them follow until a few are certain.
        var limit = SINGLES
        while (limit <= SINGLES * 3 && holes.none { !it.isClosed }) {
            look(Holes.costliest(ownMoves, glances, limit).filter { it.id !in looks })
            if (mistakes.size >= CERTAIN) break
            limit += SINGLES
        }
        updateReviews()
    }

    /** A longer look at what looks bad in several games. */
    private suspend fun lookAtSuspects() =
        look(findHoles().filter { it.id !in looks }.groupBy { it.id }.values.sortedByDescending { it.size }.map { it[0] })

    /** A longer look at each of these moves. */
    private suspend fun look(waiting: List<OwnMove>) {
        // In groups, because every change redraws the screens.
        for (group in waiting.chunked(6)) {
            val found = HashMap<String, Look>()
            try {
                for (item in group) {
                    letScreensGoFirst()
                    inBackground { Engine.look(item.move, item.position) }?.let { found[item.id] = it }
                }
            } finally {
                looks = looks + found
                verdicts = verdicts + found.mapValues { (_, look) -> Verdict(look.best, look.bestScore, look.playedScore) }
                store.save("looks", lookMap, looks)
                store.save("verdicts", verdictMap, verdicts)
            }
            findHoles()
        }
    }

    /** Android may end the app at any time once it is in the background, so what the search has found is saved before. */
    fun saveResults() {
        if (newGlances.isEmpty()) return
        glances = glances + newGlances
        newGlances.clear()
        store.save("glances", glanceMap, glances)
    }

    /** What the board shows during the first search: the mistakes found so far, then the latest games. */
    val replays get() = mistakes.map { Replay(it.id, it.side, book.name(it.path)?.family ?: "Opening", it.path, it.move) } +
        reviews.map { Replay(it.game.url, it.side, it.opening, it.path, it.slip?.move) }

    class Replay(val id: String, val side: Side, val opening: String, val path: List<Move>, val slip: Move?)

    /** How far the search is, from 0 to 1. The number of games is only known when all are in. */
    val searchedShare get() = if (isSyncing || searchable == 0) 0f else searched.toFloat() / searchable

    /** What to say about a position that isn't part of a hole. Null where nothing has to be said. */
    val standIn: Pair<String, String>? get() {
        val spot = round.spot ?: return null
        if (twice.any { hole -> hole.side == spot.side && hole.spots.any { it.id == spot.id && it.move == spot.move } }) {
            return "Happened twice so far" to "Once more, and it counts as repeated."
        }
        if (branch != null || isVisit || holes.any { !it.isClosed }) return null
        val state = when {
            isSearching -> "Still looking for a mistake that repeats"
            holes.isNotEmpty() -> "No repeated mistake left to fix"
            twice.isNotEmpty() -> "No mistake has happened three times yet"
            else -> "No mistake repeats yet"
        }
        return state to when {
            spot.move == null -> "This is a position you often get."
            spot.id == mistakes.firstOrNull()?.id -> "This is your costliest single mistake."
            else -> "This is one of your costliest single mistakes."
        }
    }

    /** The hole a position belongs to. */
    fun hole(spot: Spot?) = holes.firstOrNull { hole -> hole.side == spot?.side && hole.spots.any { it.id == spot.id && it.move == spot.move } }

    // Lessons

    fun open(course: Course?) {
        this.course = course
        settings.edit().apply { if (course != null) putString("course", course.name).putString("lastCourse", course.name) else remove("course") }.apply()
    }

    fun learn(lesson: Lesson) {
        val courses = courses ?: return
        lessonRound.start(lesson, courses.games(lesson, learning, Random.nextDouble() to Random.nextDouble()))
    }

    /** One game without help, in which any answer may come. */
    fun playFull(course: Course) {
        val lesson = course.drawn(Random.nextDouble())
        lessonRound.start(lesson, listOf(LessonGame(lesson, false)), isFull = true)
    }

    fun learn(path: List<Move>) = update(learning.learn(path))
    fun reach(state: Learning.State, lesson: Lesson) {
        update(learning.reach(state, lesson))
        findGaps()
    }

    private fun update(new: Learning) {
        if (new == learning) return
        learning = new
        store.save("learning", Learning.serializer(), new)
    }

    private fun findGaps() {
        gaps = courses?.let { courses -> trees.mapValues { courses.gaps(it.value, learning) } }.orEmpty()
    }

    /** The open mistake that belongs in a lesson. */
    fun hole(lesson: Lesson, course: Course) = holes.firstOrNull { hole -> !hole.isClosed && hole.side == lesson.side && hole.spots.any { course.lesson(it) === lesson } }

    fun isSuggested(course: Course) = gaps[course.side].orEmpty().any { it.course === course }

    /** The lines the player has learned with one color. */
    fun learned(side: Side): List<List<Move>> = courses?.learned(side, learning).orEmpty().map { it.line }

    /**
     * What the tree shows as the next thing to learn: the costliest gap and the opening the player was in last. Without games, all
     * openings are there to choose from.
     */
    fun planned(side: Side): List<List<Move>> {
        val courses = courses ?: return emptyList()
        if (tree(side).games.isEmpty()) return courses.all.filter { it.side == side }.map { it.start }
        val last = courses[settings.getString("lastCourse", null)]?.takeIf { it.side == side }
        return listOfNotNull(gaps[side]?.firstOrNull()?.lesson?.line, last?.next(learning)?.line)
    }

    /** What the tree says about the position after some moves, and where it leads. */
    sealed interface Sign {
        class Mistake(val hole: Hole) : Sign
        class NoAnswer(val gap: Courses.Gap) : Sign
        /** The player left what they had learned in [lesson]. */
        class Left(val lesson: Lesson, val course: Course, val san: String) : Sign
        class Learn(val course: Course) : Sign
    }

    fun sign(side: Side, path: List<Move>): Sign? {
        val courses = courses ?: return null
        val learned = courses.learned(side, learning)
        val before = path.dropLast(1)
        if (path.size % 2 != side.ordinal && learned.none { it.line.startsWith(path) }) {
            val lesson = learned.firstOrNull { it.line.size > before.size && it.line.startsWith(before) }
            if (lesson != null) return Sign.Left(lesson, courses.of(lesson)!!, before.position.san(lesson.line[before.size]))
        }
        val gaps = gaps[side].orEmpty().filter { it.path.startsWith(path) }
        gaps.firstOrNull { it.path.size == path.size }?.let { return Sign.NoAnswer(it) }
        holes.firstOrNull { hole -> !hole.isClosed && hole.side == side && hole.spots.any { it.path.startsWith(path) } }?.let { return Sign.Mistake(it) }
        gaps.firstOrNull()?.let { return Sign.NoAnswer(it) }
        if (path.isEmpty()) return null
        val fits = courses.all.filter { course -> course.side == side && (course.start.startsWith(path) || course.lessons.any { it.line.startsWith(path) }) }
        // At the start there are many, and none of them is meant.
        return (fits.firstOrNull { it.name == settings.getString("lastCourse", null) } ?: fits.singleOrNull() ?: fits.firstOrNull { path.startsWith(it.start) })?.let(Sign::Learn)
    }

    // Latest games

    private fun latestGames(count: Int): List<Game> =
        trees.values.flatMap { it.games.takeLast(count) }.sortedByDescending { it.date }.take(count)

    private fun updateReviews() {
        val latest = latestGames(REVIEWED_GAMES)
        reviews = latest.map { GameReview.of(it, book, verdicts, tree(it.side), strictness) ?: GameReview.unchecked(it, book) }
        unreviewed = reviews.count { !it.isChecked }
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
            findHoles()
        }
    }

    /**
     * Runs engine work that nobody is waiting for, then rests as long as it took, or longer when the phone is warm or
     * saving power. When it is hot, or the app isn't on the screen, the work waits.
     */
    private suspend fun <T> inBackground(work: suspend () -> T): T {
        while (!isVisible) delay(1000)
        coolDown()
        // On the first launch, somebody is waiting for it.
        if (isStarting) return work()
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

    /** What to train in a branch, or without one when the player has no hole: single mistakes, then positions that often go badly. */
    private fun spots(branch: Branch?): List<Spot> {
        val open = holes.filter { !it.isClosed }.flatMap { it.spots.take(Queue.SPOTS) }
        if (branch == null) return (open + mistakes.take(20) + frequent.take(20)).distinctBy { it.id }
            // What was just trained doesn't come up again at once.
            .sortedBy { trained[it.id] ?: 0 }
            .ifEmpty { latestGames(1).map { Spot(it.side, it.moves.take(4)) } }
        return ((open + mistakes).filter { it in branch } + tree(branch.side).frequent(branch.path)).distinctBy { it.id }
            .ifEmpty { listOf(Spot(branch.side, branch.path)) }
    }

    /** The next open hole after the one that was trained, or everything else where there is none. */
    private fun refill(): Queue {
        if (branch != null) return Queue(spots(branch))
        val open = holes.filter { !it.isClosed }
        if (open.isEmpty()) return Queue(spots(null))
        val next = open[(open.indexOfFirst { it.id == queue.hole } + 1) % open.size]
        if (next.id != queue.hole) return Queue.of(next)
        // The only one left doesn't come up twice in a row, so the mistakes trained longest ago go in between.
        val others = (mistakes + frequent).filter { other -> next.spots.none { it.id == other.id } }.distinctBy { it.id }
        return Queue(others.sortedBy { trained[it.id] ?: 0 }.take(Queue.PAUSE) + next.spots.take(Queue.SPOTS), next.id)
    }

    private fun take(queue: Queue) {
        this.queue = queue
        if (branch == null) settings.edit().putString("hole", queue.hole).apply()
        val spot = queue.spots.firstOrNull() ?: return
        trained[spot.id] = (trained.values.maxOrNull() ?: 0) + 1
        round.start(spot)
    }

    /** What was on the board the last time comes first. */
    private fun startNext(isFresh: Boolean = false) {
        if (isFresh) trained.clear()
        val open = holes.filter { !it.isClosed }
        val last = settings.getString("hole", null).takeIf { !isFresh }
        take(open.firstOrNull { it.id == last }?.let(Queue::of) ?: run {
            queue = Queue(emptyList())
            refill()
        })
    }

    fun next() {
        if (isVisit) return leaveScope()
        // Without a hole so far, the search may have found one in the meantime.
        if (branch == null && queue.hole == null && holes.any { !it.isClosed }) return take(refill())
        take(queue.next(round.isMissed || round.isAided, ::refill))
    }

    fun train(hole: Hole) {
        branch = null
        isVisit = false
        take(Queue.of(hole))
    }

    /** From now on, only positions of a branch come up. */
    fun train(branch: Branch) {
        this.branch = branch
        isVisit = false
        take(Queue(spots(branch)))
    }

    /** Trains what happened in a game. */
    fun visit(review: GameReview) {
        isVisit = true
        round.start(review.spot(repeats(review)))
    }

    /** Back from a single game, or from a branch, to the mix of all openings. */
    fun leaveScope() {
        if (isVisit && queue.spots.isNotEmpty()) {
            isVisit = false
            return take(queue)
        }
        isVisit = false
        branch = null
        startNext()
    }

    /** The mistakes after some moves, those in open holes first. */
    fun mistakes(side: Side, path: List<Move>) =
        (holes.filter { !it.isClosed }.flatMap { it.spots } + mistakes).filter { it.side == side && it.path.startsWith(path) }

    /** Whether an open hole lies after some moves. */
    fun hasHole(side: Side, path: List<Move>) = holes.any { hole -> !hole.isClosed && hole.side == side && hole.spots.any { it.path.startsWith(path) } }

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

    /** Looks deeper and deeper into a position until it is cancelled. */
    suspend fun deepen(position: Position, found: (List<ScoredMove>) -> Unit) = Engine.deepen(position, 3) {
        suggestions[position.epd] = it
        found(it)
    }

    /** Whether the opponent threatens [answer] already, so that a move has to stop it. */
    suspend fun isThreat(answer: Move, position: Position): Boolean {
        if (position.isCheck) return false
        val turned = position.withTurn(position.turn.other)
        if (!turned.isLegal(answer)) return false
        val now = suggest(position).firstOrNull() ?: return false
        val passed = suggest(turned).firstOrNull { it.move == answer } ?: return false
        return Verdict.winChance(passed.score) - Verdict.winChance(-now.score) >= Holes.MISTAKE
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
     * What to do next as [side]: what strong players do in this structure, without what loses something here. Where that says
     * too little, the engine's line fills it up.
     */
    suspend fun plan(position: Position, side: Side): List<Idea> {
        // Taking a check back is not a plan.
        if (position.isCheck) return emptyList()
        val own = position.withTurn(side)
        if (own.isCheck || own.legalMoves().isEmpty()) return emptyList()
        val ideas = soundIdeas(own, side)
        if (ideas.size >= StrategyBook.ENOUGH) return ideas
        val line = ArrayList<Move>()
        var now = position
        for (round in 0 until 3) {
            val next = suggest(now).firstOrNull() ?: break
            line.addAll(next.line)
            for (move in next.line) now = now.after(move)
        }
        return withContext(Dispatchers.Default) { StrategyBook.fill(ideas, position, side, line) }
    }

    private suspend fun soundIdeas(own: Position, side: Side): List<Idea> {
        val book = strategies.await()
        val sound = HashSet<Move>()
        val unsound = HashSet<Move>()
        repeat(4) {
            val ideas = withContext(Dispatchers.Default) { book.ideas(own, side, unsound) }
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

        /** The search for holes starts with so many of the latest games, to show the first ones early. */
        private val STAGES = listOf(10, 30, 100, 400, Int.MAX_VALUE)
        private const val LISTED_AFTER = 100

        /** So many single mistakes get a longer look when there is no hole. */
        private const val SINGLES = 8

        /** So many of them have to be certain before the search goes on. */
        private const val CERTAIN = 3

        /** So long the first launch waits for a hole, in milliseconds. */
        private const val PATIENCE = 45_000
        private const val SEARCHED_GAMES = 100
        private val verdictMap = MapSerializer(String.serializer(), Verdict.serializer())
        private val glanceMap = MapSerializer(Long.serializer(), Glance.serializer())
        private val lookMap = MapSerializer(String.serializer(), Look.serializer())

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
