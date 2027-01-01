package com.rashadmb.chess

import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.rashadmb.chess.core.Game
import com.rashadmb.chess.core.Learning
import com.rashadmb.chess.core.Player
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.parseMoves
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.squareName
import com.rashadmb.chess.ui.Palette
import com.rashadmb.chess.ui.Theme
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Games of a player who doesn't exist. */
private object MadeUpGames : GameSource {
    /** The moves, the color, and how often the line was won, drawn and lost. */
    private class Line(val moves: String, val side: Side, val won: Int, val drawn: Int, val lost: Int)

    /** Someone who seldom repeats a mistake: one happened twice, another once. */
    private val careful = listOf(
        Line("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. c3 Nf6 5. d3 d6 6. O-O O-O 7. Re1 a6", Side.WHITE, 9, 2, 6),
        Line("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. d3 Bc5 5. O-O d6 6. Nxe5 dxe5", Side.WHITE, 0, 0, 2),
        Line("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nd4 4. Nxe5 Qg5 5. Nxf7 Qxg2 6. Rf1 Qxe4+ 7. Be2 Nf3#", Side.WHITE, 0, 0, 1),
        Line("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6 5. d3 d6", Side.BLACK, 8, 2, 7))

    private val busy = listOf(
        Line("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. c3 Nf6 5. d3 d6 6. O-O O-O 7. Re1 a6", Side.WHITE, 9, 2, 6),
        Line("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nf6 4. Ng5 d5 5. exd5 Nxd5 6. Nxf7 Kxf7 7. Qf3+ Ke6", Side.WHITE, 6, 0, 4),
        Line("1. e4 e5 2. Nf3 Nc6 3. Bc4 Nd4 4. Nxe5 Qg5 5. Nxf7 Qxg2 6. Rf1 Qxe4+ 7. Be2 Nf3#", Side.WHITE, 0, 0, 5),
        Line("1. e4 c5 2. Nf3 d6 3. Bc4 Nf6 4. d3 Nc6 5. O-O g6 6. Ng5 e6", Side.WHITE, 5, 1, 9),
        Line("1. e4 c5 2. Nf3 Nc6 3. Bc4 e6 4. O-O Nf6 5. e5 d5", Side.WHITE, 3, 0, 5),
        Line("1. e4 f6 2. d4 g5 3. Nc3 a6 4. Nf3 b6", Side.WHITE, 0, 0, 3), // misses Qh5#
        Line("1. e4 e6 2. d4 d5 3. e5 c5 4. dxc5 Bxc5 5. Nf3 Qb6 6. Be3 Bxe3", Side.WHITE, 2, 1, 7),
        Line("1. e4 d5 2. exd5 Qxd5 3. Nc3 Qa5 4. d4 Nf6 5. Nf3 Bf5", Side.WHITE, 7, 1, 2),
        Line("1. e4 e5 2. Nf3 Nc6 3. Bb5 a6 4. Bxc6 dxc6 5. Nxe5 Qd4", Side.BLACK, 6, 1, 5),
        Line("1. e4 e5 2. Nf3 f6 3. Nxe5 fxe5 4. Qh5+ Ke7", Side.BLACK, 1, 0, 6),
        Line("1. e4 e5 2. Nf3 Nc6 3. Bc4 Bc5 4. O-O Nf6 5. d3 d6", Side.BLACK, 8, 2, 7),
        Line("1. d4 d5 2. c4 e6 3. Nc3 Nf6 4. Bg5 Nbd7 5. cxd5 exd5 6. Nxd5 Nxd5", Side.BLACK, 7, 1, 1),
        Line("1. d4 d5 2. Bf4 Nf6 3. e3 Bf5 4. c4 e6 5. Qb3 b6 6. Nc3 Bd6", Side.BLACK, 3, 2, 8),
        Line("1. d4 d5 2. Nf3 Nf6 3. Bf4 Bf5 4. e3 e6 5. Bd3 Bxd3", Side.BLACK, 6, 1, 3))

    override suspend fun player(name: String): Player {
        if (name != "someone" && name != "careful") throw ChessCom.Failure("chess.com has no player called “$name”.")
        return Player(name, 1_577_836_800, ratings = mapOf("blitz" to Player.Rating(1610, 1702, 600, 60, 540)))
    }

    private val today = YearMonth.now(ZoneOffset.UTC)

    override suspend fun months(player: String) = listOf(Month(today.year, today.monthValue))

    override suspend fun games(player: String, month: Month): List<Game> {
        var time = Instant.now().epochSecond - 9_000_000
        return (if (player == "careful") careful else busy).flatMap { line ->
            val outcomes = List(line.won) { Outcome.WIN } + List(line.drawn) { Outcome.DRAW } + List(line.lost) { Outcome.LOSS }
            outcomes.map { line to it }
        }.shuffled(Random(1)).let { all ->
            // The latest games have a mistake that happened before.
            all + all.filter { it.first.moves.startsWith("1. e4 e5 2. Nf3 f6") }.take(2)
        }.map { (line, outcome) ->
            time += 40_000
            val moves = parseMoves(line.moves, Game.PLIES)
            Game("https://www.chess.com/game/live/$time", time, "blitz", line.side, outcome, "opponent", moves)
        }
    }
}

/** What the tests need to go through the screens with the real engine. Pictures of them go to build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
abstract class Screens {
    private lateinit var lichess: FakeLichess
    val app = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() {
            AppModel.source = MadeUpGames
            lichess = FakeLichess { 404 to "" }
        }

        override fun after() = lichess.close()
    }).around(app)

    protected val folder = File(System.getProperty("screenshots")!!)

    @Before fun prepare() {
        folder.mkdirs()
    }

    protected fun snap(name: String) {
        app.waitForIdle()
        val screen = app.activity.window.decorView
        val image = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
        app.runOnUiThread {
            // Menus and sheets are windows of their own.
            for (view in WindowInspector.getGlobalWindowViews()) {
                val at = IntArray(2).also(view::getLocationOnScreen)
                Canvas(image).apply { translate(at[0].toFloat(), at[1].toFloat()) }.let(view::draw)
            }
        }
        File(folder, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun waitUntil(milliseconds: Long, condition: () -> Boolean) = app.waitUntil(milliseconds) {
        // Android's clock stands still in tests, but the breaks between searches need it.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        condition()
    }

    protected fun waitFor(matcher: SemanticsMatcher, milliseconds: Long = 30_000) = try {
        waitUntil(milliseconds) { app.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        snap("failed")
        throw AssertionError("Never saw ${matcher.description}", e)
    }

    protected fun tap(text: String, substring: Boolean = false) {
        waitFor(hasText(text, substring))
        app.onAllNodesWithText(text, substring).onFirst().performClick()
    }

    protected fun tab(name: String) {
        app.onNode(hasText(name) and hasClickAction() and isSelectable()).performClick()
        app.waitForIdle()
    }

    protected fun openGames() {
        tab("Tree")
        app.onNodeWithContentDescription("My games").performClick()
        app.waitForIdle()
    }

    protected fun closeSheet() {
        app.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onFirst().performSemanticsAction(SemanticsActions.Dismiss)
        app.waitForIdle()
    }

    protected fun square(name: String, side: Side) {
        val x = if (side == Side.WHITE) name[0] - 'a' else 'h' - name[0]
        val y = if (side == Side.WHITE) '8' - name[1] else name[1] - '1'
        app.onNode(hasContentDescription("Board", substring = true)).performTouchInput {
            click(Offset((x + 0.5f) * width / 8, (y + 0.5f) * height / 8))
        }
        app.waitForIdle()
    }

    /** Without blocking the main thread, which a screen's search may need to finish. */
    protected fun ranked(position: Position, count: Int): List<ScoredMove> {
        val search = CoroutineScope(Dispatchers.Default).async { Engine.best(position, count) }
        waitUntil(60_000) { search.isCompleted }
        return runBlocking { search.await() }
    }

    protected val round get() = app.activity.model.let { if (it.lessonRound.lesson != null) it.lessonRound else it.round }

    protected fun waitForTurn() = try {
        waitUntil(60_000) { round.phase == Round.Phase.ASKING || round.phase == Round.Phase.ENDED }
    } catch (e: ComposeTimeoutException) {
        snap("failed")
        throw AssertionError("Stuck in ${round.phase}: ${round.note}", e)
    }

    protected fun play(move: Move) {
        square(squareName(move.from), round.side)
        square(squareName(move.to), round.side)
    }

    protected fun best() = ranked(round.path.position, 3).first().move
}

/** Somebody with an account: every screen but the lessons. */
class ScreensTest : Screens() {
    @Test fun walkthrough() {
        waitFor(hasText("You fix it on the board"))
        snap("1-start")
        app.onNode(hasSetTextAction()).performTextInput("nobody")
        tap("Find my mistakes")
        waitFor(hasText("chess.com has no player called “nobody”."))
        app.onNode(hasSetTextAction()).performTextReplacement("someone")
        tap("Find my mistakes")
        waitFor(hasText("Playing since"))
        snap("2-searching")
        // The board opens with the first hole. 5. Nxf7 in the Blackburne Shilling Gambit loses to the queen on g2.
        waitFor(hasText("Next"), 120_000)
        val model = app.activity.model
        // While the search goes on, the list already has all games.
        openGames()
        assertEquals("all games at once", minOf(40, model.gameCount), model.reviews.size)
        snap("2-games-loading")
        reopened(model)
        tab("Mistakes")
        waitUntil(180_000) { !model.isSearching && model.unreviewed == 0 }
        reopened(model)
        assertTrue(model.holes.zipWithNext().all { (a, b) -> a.cost >= b.cost })
        val hole = model.holes.first { it.spots[0].move?.uci == "e5f7" }
        assertEquals(5, hole.fell)
        app.runOnUiThread { model.train(hole) }
        val spot = hole.spots[0]
        waitUntil(60_000) { round.note.label == "You played Nxf7 in" }
        waitUntil(60_000) { round.warning != null }
        snap("3-mistake")
        waitUntil(60_000) { round.note.label == "Costs" }
        snap("4-price")
        waitForTurn()
        assertEquals("the board is back", spot.path, round.shown)
        assertTrue("${round.note}", round.note.label in listOf("Don’t allow", "Stop") && round.note.value == "Qxg2")
        snap("5-task")

        // The same mistake again is punished and taken back.
        play(spot.move!!)
        waitUntil(60_000) { round.phase == Round.Phase.SHOWING && round.shown.size >= spot.path.size + 2 }
        waitForTurn()
        assertEquals("taken back", spot.path, round.shown)
        assertTrue(round.isMissed)

        tap("Hint")
        waitUntil(60_000) { round.hintStep == 1 }
        snap("6-hint-piece")
        tap("Hint")
        waitUntil(60_000) { round.hintStep == 2 }
        snap("7-hint-move")
        assertTrue(!round.canHint)

        // The lines always belong to the position on the board.
        tap("Engine")
        waitUntil(60_000) { round.lines?.isOld == false }
        assertEquals(round.shown, round.lines!!.path)
        play(best())
        waitUntil(60_000) { round.note.label == "Avoids" }
        waitForTurn()
        waitUntil(60_000) { round.lines?.let { !it.isOld && it.path == round.shown } == true }
        assertEquals(1, round.good)
        snap("8-engine")
        val before = round.path
        app.onAllNodesWithContentDescription("Board", substring = true)
        app.runOnUiThread { round.preview(round.lines!!.moves[0]) }
        waitUntil(60_000) { round.phase == Round.Phase.SHOWING && round.shown.size > before.size + 1 }
        waitForTurn()
        assertEquals("the board is back", before, round.shown)
        tap("Engine")

        app.onNodeWithContentDescription("Back a move").performClick()
        waitUntil(10_000) { round.isBack }
        app.onNodeWithContentDescription("Forward a move").performClick()
        waitUntil(10_000) { !round.isBack }

        while (round.phase != Round.Phase.ENDED) {
            play(best())
            waitForTurn()
        }
        assertEquals(Round.GOAL, round.good)
        waitUntil(60_000) { round.note.value == "no longer works" }
        snap("9-closed")
        waitUntil(60_000) { round.plan.size > 1 }
        app.waitForIdle()
        waitUntil(10_000) { app.mainClock.currentTime > 0 }
        snap("10-plan")

        // It was missed, so it comes back after two others.
        repeat(2) {
            tap("Next")
            waitForTurn()
            assertTrue(round.spot!!.id != spot.id)
        }
        tap("Next")
        waitForTurn()
        assertEquals(spot.id, round.spot!!.id)

        tap("All mistakes")
        app.waitForIdle()
        snap("11-holes")
        tap("Gone")
        app.waitForIdle()
        snap("12-closed")
        app.onNodeWithContentDescription("Back").performClick()
        waitFor(hasText("All mistakes"))

        openGames()
        waitFor(hasText("Clean opening"))
        snap("13-games")
        tap("Went wrong")
        app.waitForIdle()
        snap("14-mistakes")
        app.onNodeWithContentDescription("Strictness").performClick()
        app.waitForIdle()
        app.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        waitFor(hasText("A move counts as a mistake when it costs 10 points of your winning chance."))
        snap("15-strictness")
        closeSheet()
        app.waitForIdle()
        // The engine's scores vary a little, and so does which games have one.
        val slip = model.reviews.first { it.slip != null }.slip!!
        tap((if (slip.path.size % 2 == 0) "" else "…") + slip.path.position.san(slip.move))
        waitFor(hasText("From My games"))
        waitForTurn()
        snap("16-from-my-games")
        app.onNodeWithContentDescription("Leave").performClick()
        waitForTurn()
        assertTrue(!model.isVisit)

        tab("Tree")
        waitFor(hasText("All openings"))
        snap("17-lines")
        tap("e4")
        app.waitForIdle()
        tap("e5")
        waitUntil(10_000) { app.onAllNodesWithText("Italian Game", substring = true).fetchSemanticsNodes().isNotEmpty() }
        snap("18-lines-inside")
        tab("Black")
        tap("e4")
        app.waitForIdle()
        snap("19-lines-black")
        tap("Train")
        waitForTurn()
        assertEquals(Side.BLACK, round.side)
        assertEquals("e2e4", round.path[0].uci)
        snap("20-branch")
        val first = round.spot!!
        tap("Next")
        waitForTurn()
        assertEquals("the next one stays in the branch", "e2e4", round.path[0].uci)
        assertTrue(round.spot!!.id != first.id)

        app.onNodeWithContentDescription("Profile").performClick()
        waitFor(hasText("Theme"))
        snap("21-profile")
        tap("Walnut")
        app.waitForIdle()
        assertEquals(Theme.WALNUT, Palette.theme)
        closeSheet()
        app.waitForIdle()
        snap("22-walnut")
        app.runOnUiThread { model.show(Theme.GRAPHITE) }
        withoutAHole(model)
    }

    /** What a model that starts now, as after closing the app, knows of what [model] has found. */
    private fun reopened(model: AppModel) {
        val searched = model.searched
        val isDone = !model.isSearching
        lateinit var second: AppModel
        app.runOnUiThread {
            model.saveResults()
            second = AppModel(app.activity.application)
        }
        waitUntil(30_000) { second.isReady }
        println("Reopened: ${second.searched} of ${second.searchable} games, before $searched, done $isDone")
        assertTrue("the search goes on where it stopped", second.searched >= searched)
        if (isDone) {
            assertEquals("nothing is left to search", false, second.isSearching)
            assertEquals(model.holes, second.holes)
        }
        app.runOnUiThread { second.viewModelScope.cancel() }
    }

    private fun withoutAHole(model: AppModel) {
        app.runOnUiThread { model.start("careful") }
        for (i in 1..4) {
            val until = System.currentTimeMillis() + 1_500
            waitUntil(5_000) { System.currentTimeMillis() > until }
            if (model.isStarting) snap("29-searching-$i")
        }
        waitUntil(120_000) { !model.isStarting }
        tab("Mistakes")
        assertEquals("a mistake comes first, not just any position", model.mistakes[0].move, round.spot!!.move)
        assertEquals(emptyList<Any>(), model.holes)
        waitForTurn()
        snap("30-costliest")
        waitUntil(180_000) { !model.isSearching }
        assertEquals(listOf(2), model.twice.map { it.fell })
        tap("All mistakes")
        waitFor(hasText("Happened twice so far"))
        snap("31-twice")
        app.runOnUiThread { model.train(model.twice[0]) }
        tab("Mistakes")
        waitForTurn()
        waitFor(hasText("Once more, and it counts as repeated."))
        val repeated = round.spot!!.id
        app.runOnUiThread { model.next() }
        waitForTurn()
        assertTrue("not the same one again", round.spot!!.id != repeated)
        assertTrue("the other mistake", round.spot!!.move != null)
        waitFor(hasText("No mistake has happened three times yet"))
        snap("32-single")
        tab("Tree")
        waitFor(hasText("All openings"))
        snap("33-lines")
    }
}

/** Somebody without an account learns an opening. Each class runs in a process of its own, because Robolectric keeps the model. */
class LessonScreensTest : Screens() {
    @Test fun lessons() {
        tap("I’m new to openings")
        waitFor(hasText("Italian Game"))
        val model = app.activity.model
        snap("40-openings")
        tap("Italian Game")
        waitFor(hasText("Learn it"))
        snap("41-opening")
        val lesson = model.courses!!["Italian Game"]!!.lessons[0]
        tap("Learn it")
        waitForTurn()
        assertEquals("guided at first", lesson.line.size, round.games[0].lesson.line.size)
        assertTrue(round.games[0].isGuided)
        assertTrue("the first goal is in words: ${round.note}", round.note.value.length > 9)
        snap("42-goal")

        // Engine lines and hints are there, as with the mistakes.
        tap("Engine")
        waitUntil(60_000) { round.lines?.isOld == false }
        snap("43-engine")
        tap("Engine")
        // Another good move isn't punished, but taken back.
        play(Move.of("d2d4")!!)
        waitUntil(60_000) { round.phase == Round.Phase.SHOWING }
        waitForTurn()
        assertEquals(0, round.path.size)
        tap("Hint")
        waitUntil(60_000) { round.hintStep == 1 }
        tap("Hint")
        waitUntil(60_000) { round.hintStep == 2 }
        assertEquals(lesson.line[0], round.hint)
        snap("44-hint")

        fun playLine(stop: Int = 99) {
            while (round.phase != Round.Phase.ENDED && round.path.size < stop) {
                val game = round.games[round.game]
                play(game.lesson.line[round.path.size])
                waitUntil(60_000) { round.phase != Round.Phase.ASKING }
                if (round.arrows.isNotEmpty() && round.path.size == 5) snap("45-reason")
                waitForTurn()
            }
        }
        // A costly move is punished and taken back.
        playLine(2)
        waitForTurn()
        play(Move.of("g2g4")!!)
        waitUntil(60_000) { round.note.isGood == false }
        snap("46-punished")
        waitForTurn()
        assertEquals(2, round.path.size)
        playLine()
        assertEquals(Round.Phase.ENDED, round.phase)
        assertEquals(Learning.State.KNOWN, model.learning.state(lesson))
        assertEquals(lesson.planText, round.note.value)
        waitUntil(60_000) { round.plan.size > 1 }
        app.waitForIdle()
        snap("47-plan")

        tap("Play on")
        waitForTurn()
        play(best())
        waitUntil(60_000) { round.phase == Round.Phase.ASKING && round.path.size > lesson.line.size + 2 }
        snap("48-play-on")
        // Goes back, touches the board, and plays on from there.
        val end = round.path.size
        app.onNodeWithContentDescription("Back a move").performClick()
        waitUntil(10_000) { round.isBack }
        assertTrue("the player's turn", round.shown.size % 2 == 0)
        val from = round.shown
        app.runOnUiThread { round.touch() }
        assertEquals("stays there", from, round.shown)
        play(ranked(from.position, 3).last().move)
        waitUntil(60_000) { round.phase == Round.Phase.ASKING && !round.isBack }
        assertEquals(from, round.path.take(from.size))
        assertTrue(round.path.size <= end)
        tap("Done")
        waitFor(hasText("players choose", substring = true))
        // The windows light up one by one.
        app.mainClock.advanceTimeBy(2_000)
        snap("49-lit")
        tap("Game")
        app.waitForIdle()
        snap("50-whole-game")
        tab("Openings")
        waitFor(hasText("Dutch Defense"))

        tab("Tree")
        waitFor(hasText("All openings"))
        snap("51-tree")
        tap("e4")
        app.waitForIdle()
        tap("e5")
        app.waitForIdle()
        snap("52-tree-inside")
        tap("Learn")
        waitFor(hasText("You are White"))
        tab("Mistakes")
        waitFor(hasText("Find the mistakes you keep making"))
        snap("53-no-account")
    }
}
