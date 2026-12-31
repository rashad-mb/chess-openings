package com.rashadmb.chess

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
import com.rashadmb.chess.core.Moment
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.pretty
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

    private val lines = listOf(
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

    private val today = YearMonth.now(ZoneOffset.UTC)

    override suspend fun months(player: String) = listOf(Month(today.year, today.monthValue))

    override suspend fun games(player: String, month: Month): List<Game> {
        var time = Instant.now().epochSecond - 9_000_000
        return lines.flatMap { line ->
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

/** Goes through every screen with the real engine, and saves a picture of each in build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class ScreensTest {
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

    private val folder = File(System.getProperty("screenshots")!!)

    @Before fun prepare() {
        folder.mkdirs()
    }

    private fun snap(name: String) {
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

    private fun waitUntil(milliseconds: Long, condition: () -> Boolean) = app.waitUntil(milliseconds) {
        // Android's clock stands still in tests, but the breaks between searches need it.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        condition()
    }

    private fun waitFor(matcher: SemanticsMatcher, milliseconds: Long = 30_000) = try {
        waitUntil(milliseconds) { app.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        snap("failed")
        throw AssertionError("Never saw ${matcher.description}", e)
    }

    private fun tap(text: String, substring: Boolean = false) {
        waitFor(hasText(text, substring))
        app.onAllNodesWithText(text, substring).onFirst().performClick()
    }

    private fun tab(name: String) {
        app.onNode(hasText(name) and hasClickAction() and isSelectable()).performClick()
        app.waitForIdle()
    }

    private fun closeSheet() {
        app.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onFirst().performSemanticsAction(SemanticsActions.Dismiss)
        app.waitForIdle()
    }

    private fun square(name: String, side: Side) {
        val x = if (side == Side.WHITE) name[0] - 'a' else 'h' - name[0]
        val y = if (side == Side.WHITE) '8' - name[1] else name[1] - '1'
        app.onNode(hasContentDescription("Board", substring = true)).performTouchInput {
            click(Offset((x + 0.5f) * width / 8, (y + 0.5f) * height / 8))
        }
        app.waitForIdle()
    }

    /** Without blocking the main thread, which a screen's search may need to finish. */
    private fun ranked(position: Position, count: Int): List<ScoredMove> {
        val search = CoroutineScope(Dispatchers.Default).async { Engine.best(position, count) }
        waitUntil(60_000) { search.isCompleted }
        return runBlocking { search.await() }
    }

    private val round get() = app.activity.model.round

    private fun waitForTurn() = try {
        waitUntil(60_000) { round.phase == Round.Phase.ASKING || round.phase == Round.Phase.ENDED }
    } catch (e: ComposeTimeoutException) {
        snap("failed")
        throw AssertionError("Stuck in ${round.phase}: ${round.text}", e)
    }

    private fun play(move: Move) {
        square(squareName(move.from), round.side)
        square(squareName(move.to), round.side)
    }

    private fun best() = ranked(round.path.position, 3).first().move

    @Test fun walkthrough() {
        snap("1-sign-in")
        app.onNode(hasSetTextAction()).performTextInput("someone")
        tap("Load my games")

        // The board opens on a position at once, and mistakes follow as soon as they are known.
        waitFor(hasText("Next game"), 120_000)
        val model = app.activity.model
        waitUntil(120_000) { model.unreviewed == 0 && model.mistakes.count { it.games > 1 } > 1 }
        assertTrue(model.mistakes.zipWithNext().all { (a, b) -> a.weight >= b.weight })
        waitForTurn()
        repeat(5) {
            if (round.moment!!.move?.uci != "e5f7") {
                tap("Next game")
                waitForTurn()
            }
        }

        // 5. Nxf7 in the Blackburne Shilling Gambit loses to the queen on g2.
        val moment = round.moment!!
        assertEquals("e5f7", moment.move?.uci)
        assertEquals("You played Nxf7 here in ${moment.games} games. What’s better?", round.text)
        val start = round.path
        snap("2-board")
        play(moment.move!!)
        waitUntil(60_000) { round.phase == Round.Phase.PUNISHING && round.shown.size == start.size + 2 }
        snap("3-punished")
        assertTrue(round.text, round.text.startsWith("After Qxg2 "))
        waitForTurn()
        assertEquals("taken back", start, round.shown)
        assertTrue(round.isMissed)

        // The plan leaves out the move that is being asked for, and the hint comes in two steps.
        tap("Plan")
        waitUntil(60_000) { round.plan != null }
        snap("4-plan")
        tap("Hint")
        waitUntil(60_000) { round.hintStep == 1 }
        snap("5-hint-piece")
        tap("Hint")
        waitUntil(60_000) { round.hintStep == 2 }
        snap("6-hint-move")
        assertTrue(!round.canHint)

        tap("Engine")
        play(best())
        waitForTurn()
        assertEquals(1, round.good)
        assertTrue(round.text, round.text.startsWith("Better. Nxf7 ran into …Qxg2."))
        snap("7-engine")
        val before = round.path
        app.onAllNodesWithContentDescription("Good").onFirst().performClick()
        waitUntil(60_000) { round.phase == Round.Phase.PREVIEWING && round.shown.size > start.size + 1 }
        snap("8-line")
        waitForTurn()
        assertEquals("the board is back", before, round.shown)

        while (round.phase != Round.Phase.ENDED) {
            play(best())
            waitForTurn()
        }
        assertEquals(Round.GOAL, round.good)
        waitUntil(60_000) { round.text.endsWith("What you missed comes back later.") }
        waitUntil(60_000) { round.comparison?.played == null }
        snap("9-end")
        // It comes back as the third game from here.
        repeat(2) {
            tap("Next game")
            waitForTurn()
            assertTrue(round.moment!!.id != moment.id)
            play(best())
            waitForTurn()
        }
        tap("Next game")
        waitForTurn()
        assertEquals(moment.id, round.moment!!.id)
        tap("Engine")

        tab("My games")
        waitFor(hasText("Clean opening"))
        snap("10-games")
        tap("Mistakes")
        app.waitForIdle()
        snap("11-mistakes")
        app.onNodeWithContentDescription("Strictness").performClick()
        app.waitForIdle()
        app.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        waitFor(hasText("A move counts as a mistake when it costs 10 points of your winning chance."))
        snap("12-strictness")
        closeSheet()
        app.waitForIdle()
        tap("Be3")
        waitFor(hasText("From My games"))
        waitForTurn()
        snap("13-from-my-games")
        app.onNodeWithContentDescription("Leave").performClick()
        waitForTurn()
        assertTrue(!round.isVisit)

        tab("Lines")
        waitFor(hasText("All openings"))
        snap("14-lines")
        tap("e4")
        app.waitForIdle()
        tap("e5")
        waitUntil(10_000) { app.onAllNodesWithText("Italian Game", substring = true).fetchSemanticsNodes().isNotEmpty() }
        snap("15-lines-inside")
        tab("Black")
        tap("e4")
        app.waitForIdle()
        snap("16-lines-black")
        tap("Train")
        waitForTurn()
        assertEquals(Side.BLACK, round.side)
        assertEquals("e2e4", round.path[0].uci)
        assertEquals(1, round.moment!!.path.count { it.uci == "e2e4" })
        snap("17-branch")
        val first = round.moment!!
        tap("Next game")
        waitForTurn()
        assertEquals("the next game stays in the branch", "e2e4", round.path[0].uci)
        assertTrue(round.moment!!.id != first.id)

        app.onNodeWithContentDescription("Profile").performClick()
        waitFor(hasText("Theme"))
        snap("18-profile")
        tap("Walnut")
        app.waitForIdle()
        assertEquals(Theme.WALNUT, Palette.theme)
        closeSheet()
        app.waitForIdle()
        snap("19-walnut")
        app.runOnUiThread { model.show(Theme.GRAPHITE) }
    }
}
