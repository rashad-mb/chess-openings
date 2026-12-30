package com.rashadmb.chess

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
import com.rashadmb.chess.core.PlayOn
import com.rashadmb.chess.core.Strategy
import com.rashadmb.chess.core.StrategyBook
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Slip
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Strictness
import com.rashadmb.chess.core.Verdict
import com.rashadmb.chess.core.Fix
import com.rashadmb.chess.core.OpeningLine
import com.rashadmb.chess.core.OpeningMap
import com.rashadmb.chess.core.OpeningPlan
import com.rashadmb.chess.core.Places
import com.rashadmb.chess.core.answerPuzzles
import com.rashadmb.chess.core.frequentPositions
import com.rashadmb.chess.core.habits
import com.rashadmb.chess.core.mistakes
import com.rashadmb.chess.core.ownMoves
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.openingResults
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

    /** What counts as a clean opening in the latest games. */
    var strictness by mutableStateOf(
        Strictness.entries.firstOrNull { it.name == settings.getString("strictness", null) } ?: Strictness.NORMAL)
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

    var puzzleRecords by mutableStateOf(emptyMap<String, PuzzleRecord>())
        private set

    /** Lines that are being made longer, and how far that is. */
    class Extension(val side: Side, val done: Int, val total: Int)

    /** Set while lines are being made longer. */
    var extending by mutableStateOf<Extension?>(null)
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
    private var habits by mutableStateOf(emptyMap<Side, List<Habit>>())
    private var results by mutableStateOf(emptyMap<Side, List<OpeningResult>>())

    /** The best replies to moves that the repertoire has no answer to, by position. */
    private var answers by mutableStateOf(emptyMap<String, Move>())

    private val fixes = Side.entries.associateWith { side -> derivedStateOf { findFixes(side) } }
    private val plans = Side.entries.associateWith { side ->
        derivedStateOf {
            OpeningPlan.all(side, results[side].orEmpty(), fixes.getValue(side).value, openings(side).associate { it.name to it.lines })
        }
    }
    private val lines = Side.entries.associateWith { side ->
        derivedStateOf {
            OpeningLine.all(repertoire(side), tree(side), gaps(side), fixes.getValue(side).value, answers, puzzleRecords, book)
        }
    }
    private val answerPuzzles = Side.entries.associateWith { side ->
        derivedStateOf { answerPuzzles(habits[side].orEmpty(), verdicts, repertoire(side)) }
    }

    /** The drawings of the places. Null until they are loaded. */
    var places by mutableStateOf<Places?>(null)
        private set
    private val drawnMap by derivedStateOf {
        places?.let { OpeningMap.of(Side.entries.associateWith(::plans), ::lines, trees, book, it) }
    }

    /** The openings the player is at most often. Null until the drawings are loaded. */
    val map: OpeningMap? get() = drawnMap

    /** Verdict keys of the player's own moves, for each game. */
    private var steps: Map<String, List<String>> = emptyMap()
    private var verdicts by mutableStateOf(emptyMap<String, Verdict>())
    private val suggestions = HashMap<String, List<ScoredMove>>()
    private val continuations = HashMap<String, Continuation>()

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
                val answers = store.load("answers", moveMap)
                val records = store.load("puzzle-records", recordMap)
                val places = Places(app.assets.open("places.txt").bufferedReader().use { it.readText() })
                val book = OpeningBook(app.assets.open("openings.tsv").bufferedReader().use { it.readText() })
            }
        }
        archive = saved.archive ?: archive
        verdicts = saved.verdicts ?: verdicts
        answers = saved.answers ?: answers
        puzzleRecords = saved.records ?: puzzleRecords
        book = saved.book
        places = saved.places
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

    fun judge(strictness: Strictness) {
        this.strictness = strictness
        settings.edit().putString("strictness", strictness.name).apply()
        updateReviews()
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
            val results = HashMap<Side, List<OpeningResult>>()
            val keys = HashMap<String, List<String>>()
            val found = withContext(Dispatchers.Default) {
                val shown = archive.games.filter { it.date >= start && (timeClass == null || it.timeClass == timeClass) }
                for (game in shown) keys[game.url] = game.ownMoves.map { it.id }
                Side.entries.associateWith { side ->
                    val tree = GameTree(side, shown)
                    // With few games, a single occurrence is all there is to go on.
                    val isSmall = tree.games.size < 30
                    results[side] = tree.openingResults(book)
                    tree to tree.habits(if (isSmall) 1 else 2).take(300)
                }
            }
            trees = found.mapValues { it.value.first }
            habits = found.mapValues { it.value.second }
            this@AppModel.results = results
            steps = keys
            isReady = true
            updateMistakes()
            updateReviews()
            unchecked = uncheckedHabits.size
            // The first check of all moves takes long, so a few games come before it.
            reviewGames(5)
            checkHabits()
            reviewGames(REVIEWED_GAMES)
            findAnswers()
            // Missed chances are rare, so more games are searched for them once everything else is done.
            reviewGames(SEARCHED_GAMES, Mistake.THRESHOLD)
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
        reviews = latest.mapNotNull { GameReview.of(it, book, verdicts, tree(it.side), strictness) }
        unreviewed = latest.size - reviews.size
        chances = MissedChance.find(trees.values.flatMap { it.games }, steps, verdicts)
    }

    /** Judges every move of the latest games. Moves that seem to give away [doubt] or more are searched carefully. */
    private suspend fun reviewGames(count: Int, doubt: Double = GameReview.DOUBT) {
        var hasNews = false
        for (game in latestGames(count)) {
            val waiting = game.ownMoves.filter { verdicts[it.id]?.isSettled(doubt) != true }
            if (waiting.isEmpty()) continue
            val found = HashMap<String, Verdict>()
            try {
                for (item in waiting) {
                    letScreensGoFirst()
                    found[item.id] = inBackground { Engine.judge(item.move, item.position, doubt) } ?: break
                }
            } finally {
                // Also when newer games interrupt this.
                verdicts = verdicts + found
                store.save("verdicts", verdictMap, verdicts)
            }
            hasNews = true
            updateReviews()
        }
        // A careful search can turn a move of the openings into a mistake, or the other way round.
        if (hasNews) updateMistakes()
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

    // Openings and puzzles

    /** Every opening with one color, those with the most to gain first. */
    fun plans(side: Side): List<OpeningPlan> = plans.getValue(side).value

    /** The lines of an opening with what the player knows of them, weakest first. */
    fun lines(side: Side, opening: String): List<OpeningLine> = lines.getValue(side).value[opening].orEmpty()

    private fun findFixes(side: Side): List<Fix> {
        // Leaving the repertoire with a good move isn't a mistake.
        val own = lessons.filter { it.side == side }.mapNotNull { lesson ->
            lesson.mistakes.filter { !isPlayable(it.habit.move, it.habit.position) }
                .ifEmpty { null }?.let { lesson.copy(mistakes = it) }
        }
        return Fix.find(own, chances.filter { it.side == side }, gaps(side), answers, puzzleRecords, book)
    }

    private fun gaps(side: Side) = repertoire(side).gaps(tree(side), commonGames(side))

    /** Finds the best replies to common moves that the repertoire has no answer to. */
    private suspend fun findAnswers() {
        for (side in Side.entries) {
            // Those that cost points come first.
            val open = gaps(side).sortedBy { it.tally.score >= 0.5 }.map { it.path.position }.filter { it.epd !in answers }
            for (position in open.take(20)) {
                letScreensGoFirst()
                val best = inBackground { Engine.best(position, 1, true) }.firstOrNull() ?: continue
                answers = answers + (position.epd to best.move)
                store.save("answers", moveMap, answers)
            }
        }
    }

    /** Positions the player often gets, to find their answer in. */
    fun puzzles(side: Side): List<Puzzle> = answerPuzzles.getValue(side).value

    fun reviewPuzzle(puzzle: Puzzle, correct: Boolean) {
        val record = puzzleRecords[puzzle.id] ?: PuzzleRecord()
        puzzleRecords = puzzleRecords + (puzzle.id to record.reviewed(correct, Instant.now().epochSecond))
        store.save("puzzle-records", recordMap, puzzleRecords)
    }

    /** Puts a move that fixes a mistake into the repertoire, with the way there, unless it has other answers already. */
    fun keep(move: Move, puzzle: Puzzle): Boolean {
        val repertoire = repertoire(puzzle.side)
        if (repertoire.isEmpty || repertoire.answers(puzzle.position.key).isNotEmpty() || !repertoire.agrees(puzzle.path)) return false
        add(puzzle.path + move, puzzle.side)
        return true
    }

    /** How often the player has made the mistake of this game, in this and all other games. */
    fun repeats(review: GameReview): Int {
        val slip = review.slip ?: return 0
        val lesson = lessons.firstOrNull { lesson ->
            lesson.side == review.side && lesson.mistakes.any { it.habit.move == slip.move && it.habit.position.epd == slip.position.epd }
        }
        return lesson?.tally?.total
            ?: tree(review.side)[slip.position.key]?.branches?.firstOrNull { it.move == slip.move }?.tally?.total ?: 1
    }

    /** White's winning chance after some moves, in percent. */
    suspend fun whiteChance(path: List<Move>): Double? = whiteScore(path)?.let(Verdict::winChance)

    /** The evaluation after some moves, in centipawns for White. */
    suspend fun whiteScore(path: List<Move>): Int? {
        val position = path.position
        val mover = if (position.legalMoves().isEmpty()) {
            if (position.isCheck) -10_000 else 0
        } else {
            val known = path.lastOrNull()?.let { verdicts[Verdict.id(it, path.dropLast(1).position)] }
            if (known != null) -known.playedScore else suggest(position).firstOrNull()?.score ?: return null
        }
        return if (position.turn == Side.WHITE) mover else -mover
    }

    // Playing against the engine

    /** The opponent's next move after [path], or null when there is none. */
    suspend fun reply(path: List<Move>, side: Side): Move? {
        val position = path.position
        val played = tree(side)[position.key]?.branches.orEmpty()
        // The engine is only needed where the player's opponents haven't shown what they play.
        val engine = if (played.any { it.tally.total >= 2 }) emptyList() else suggest(position)
        return PlayOn.reply(played, engine, Random.nextDouble())
    }

    /** What the engine says about a move after [path]. */
    suspend fun check(move: Move, path: List<Move>): Check {
        val verdict = verdict(move, path.position, PlayOn.TOLERANCE)
        if (verdict == null || verdict.best == move || verdict.cost < PlayOn.TOLERANCE) return Check(verdict?.playedScore, null)
        val slip = slip(move, path)
        return Check(slip?.played?.score ?: verdict.playedScore, slip?.takeIf { it.cost >= PlayOn.TOLERANCE })
    }

    /** Compares a move after [path] with the engine's favourites. */
    suspend fun slip(move: Move, path: List<Move>): Slip? {
        val position = path.position
        val (best, played) = askEngine { Engine.lines(move, position, 3) } ?: return null
        val others = best.filter { it.move != move }.take(2)
        return if (others.isEmpty()) null else Slip(path, position, others, played)
    }

    /** The table of plans, read when it is first needed. */
    private val strategies by lazy {
        viewModelScope.async(Dispatchers.IO) { StrategyBook(app.assets.open("plans.tsv").bufferedReader().use { it.readText() }) }
    }

    /** What strong players would do next as [side], without moves the engine has something serious against. Null when that isn't clear. */
    suspend fun strategy(position: Position, side: Side): Strategy? {
        if (position.isCheck) return null
        val book = strategies.await()
        val own = position.withTurn(side)
        val sound = HashSet<Move>()
        val unsound = HashSet<Move>()
        repeat(3) {
            val ideas = withContext(Dispatchers.Default) { book.ideas(position, side, unsound) }
            if (ideas.size < StrategyBook.MINIMUM) return null
            // Moves that only become possible later can't be checked yet.
            for (move in ideas.map { it.moves.first() }) if (move !in sound && own.isLegal(move)) {
                val isSound = (verdict(move, own, PlayOn.THRESHOLD)?.cost ?: 0.0) < PlayOn.THRESHOLD
                (if (isSound) sound else unsound).add(move)
            }
            if (ideas.none { it.moves.first() in unsound }) return Strategy(side, ideas)
        }
        return null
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
        verdicts[Verdict.id(move, position)]?.takeIf { it.isSettled(doubt) }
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
        val bad = badMoves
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

    private val badMoves get() = verdicts.filterValues { it.cost >= Mistake.THRESHOLD }.keys

    /** Carries a line that has just been added on to move 12. */
    fun extend(line: List<Move>, side: Side) {
        viewModelScope.launch {
            val longer = askEngine { extended(line, side, tree(side), badMoves) }
            edit(side) { it.adding(longer) }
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
        .ifEmpty { frequentPositions(side) }
        .filter { it.position.legalMoves().isNotEmpty() }
        .groupBy { book.name(it)?.family ?: "Other" }

    /** Without those that only a mistake of the player leads to. */
    private fun frequentPositions(side: Side) = tree(side).frequentPositions(limit = 80).filter { path ->
        var position = Position.START
        path.all { move ->
            val isFine = position.turn != side || isPlayable(move, position)
            position = position.after(move)
            isFine
        }
    }.take(40)

    /** Positions to play on from, whatever the repertoire says. */
    fun frequentStarts(side: Side): Map<String, List<List<Move>>> = frequentPositions(side)
        .filter { it.position.legalMoves().isNotEmpty() }
        .groupBy { book.name(it)?.family ?: "Other" }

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
        private val moveMap = MapSerializer(String.serializer(), Move.serializer())
        private val recordMap = MapSerializer(String.serializer(), PuzzleRecord.serializer())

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

/** What the engine says about a move: its [score] for the player who made it, and the [slip] if it gave something away. */
class Check(val score: Int?, val slip: Slip?)
