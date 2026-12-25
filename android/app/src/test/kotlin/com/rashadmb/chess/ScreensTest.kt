package com.rashadmb.chess

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.inspector.WindowInspector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.rashadmb.chess.core.Game
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.PlayOn
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.parseMoves
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.squareName
import com.rashadmb.chess.ui.PlayOnSession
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
        }.shuffled(Random(1)).map { (line, outcome) ->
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

    private fun scrollTo(text: String) = app.onNode(hasScrollAction()).performScrollToNode(hasText(text))
    private fun back() = app.onNodeWithContentDescription("Back").performClick()
    private fun close() = app.onNodeWithContentDescription("Close").performClick()

    private fun tab(name: String) {
        app.onNode(hasText(name) and hasClickAction() and isSelectable()).performClick()
    }

    private fun square(name: String, side: Side) {
        val x = if (side == Side.WHITE) name[0] - 'a' else 'h' - name[0]
        val y = if (side == Side.WHITE) '8' - name[1] else name[1] - '1'
        app.onNode(hasContentDescription("Board", substring = true)).performTouchInput {
            click(Offset((x + 0.5f) * width / 8, (y + 0.5f) * height / 8))
        }
        app.waitForIdle()
    }

    @Test fun walkthrough() {
        snap("1-sign-in")
        app.onNode(hasSetTextAction()).performTextInput("someone")
        tap("Load my games")

        // Mistakes: 3... fxe5 in the Damiano Defense gets the king chased around.
        waitFor(hasText("Costliest first", substring = true), 120_000)
        waitFor(hasText("fxe5"))
        snap("2-mistakes")
        tap("fxe5")
        waitFor(hasText("Play ", substring = true))
        snap("3-mistake")
        tap("After fxe5")
        waitFor(hasText("Compared with the better move", substring = true))
        app.mainClock.advanceTimeBy(4_000)
        snap("4-play-it-out")
        app.onNodeWithContentDescription("Forward one move").performClick()
        app.onNodeWithContentDescription("Play again").performClick()
        // The two lines can differ in length, so switch at the end of each.
        for (page in listOf("After Qe7", "After fxe5", "After Qe7")) {
            val forward = app.onNodeWithContentDescription("Forward one move")
            while (SemanticsProperties.Disabled !in forward.fetchSemanticsNode().config) forward.performClick()
            tap(page)
            waitFor(hasContentDescription("Forward one move") and isEnabled())
        }

        // Solving the position moves the mistake to the practised ones.
        tap("Practise this position")
        waitFor(hasText("Find the best move", substring = true))
        snap("4a-puzzle")
        val better = app.activity.model.lessons.first { it.main.habit.move.uci == "f6e5" }.main.better.uci
        square("f6", Side.BLACK)
        square("e5", Side.BLACK)
        waitFor(hasText("fxe5 isn't it", substring = true))
        waitFor(hasText("fxe5 allows", substring = true))
        snap("4b-puzzle-wrong")
        tap("Next")
        square(better.take(2), Side.BLACK)
        square(better.substring(2, 4), Side.BLACK)
        waitFor(hasText("is right", substring = true))
        snap("4c-puzzle-right")
        tap("Next")
        waitFor(hasText("Done"))
        tap("Finish")
        app.onNodeWithContentDescription("Back").performClick()
        app.onNode(hasScrollAction()).performScrollToNode(hasText("Practised, and not repeated since"))
        snap("4d-practised")
        scrollTo("Weak openings")
        snap("4e-findings")
        tap("Weak openings")
        waitFor(hasText("Below 50%", substring = true))
        snap("5a-weak-openings")
        back()

        scrollTo("Missed chances")
        tap("Missed chances")
        tap("g5? Qh5#!", substring = true)
        waitFor(hasText("Punish g5 with Qh5#"))
        waitFor(hasText("is checkmate", substring = true))
        snap("5c-missed-chance")
        tap("Practise this position")
        waitFor(hasText("your opponent has just made a mistake", substring = true))
        close()
        back()
        snap("5b-missed-chances")
        back()

        tab("Games")
        waitFor(hasText("The first move that really hurt"), 120_000)
        snap("5f-games")
        app.onAllNodes(hasText("against opponent", substring = true)).onFirst().performClick()
        waitFor(hasText("Game on chess.com"))
        snap("5g-game")
        back()

        tab("Tree")
        square("e2", Side.WHITE)
        square("e4", Side.WHITE)
        waitFor(hasText("e5"))
        tap("e5")
        waitFor(hasContentDescription("1. e4"))
        waitUntil(20_000) { app.onAllNodes(hasText("+", substring = true)).fetchSemanticsNodes().size > 1 }
        snap("6-tree")

        tab("Repertoire")
        tab("Black")
        snap("7-no-repertoire")
        tap("Build from my games")
        waitFor(hasText("Browse and add"))
        // Building goes on to carry the lines to move 12.
        waitUntil(120_000) { app.activity.model.extending == null }
        snap("8-repertoire")
        tap("Browse and add")
        app.onNodeWithContentDescription("Back").performClick()

        tab("Train")
        tab("Black")
        snap("9-train")
        tap("All Black openings")
        waitFor(hasText("Your move"))
        app.onNodeWithText("Hint").performClick()
        snap("10-training")
        square("h7", Side.BLACK)
        square("h5", Side.BLACK)
        waitFor(hasText("isn't your move here", substring = true))
        waitFor(hasText("h5 allows", substring = true) or hasText("h5 is playable", substring = true))
        snap("11-training-wrong")
        close()

        // A game that is over, like the mate in the Italian Game, is no place to play on from.
        for (side in Side.entries) {
            val starts = app.activity.model.playOnStarts(side).values.flatten()
            assertTrue(starts.isNotEmpty() && starts.all { it.position.legalMoves().isNotEmpty() })
        }

        // Playing on: the worst move has to stop the game, the engine's moves lead to the end.
        tap("Play on")
        waitFor(hasText("Your line ends here. What now?"))
        app.onNodeWithText("Hint").performClick()
        snap("11a-play-on")
        val session = app.activity.nav.playOn!!
        assertEquals("Train still shows the color from before the training", Side.BLACK, session.side)
        fun play(move: Move) {
            square(squareName(move.from), Side.BLACK)
            square(squareName(move.to), Side.BLACK)
        }
        fun ask() = waitUntil(60_000) { session.phase == PlayOnSession.Phase.Asking || session.phase == PlayOnSession.Phase.Finished }
        fun ranked(count: Int): List<ScoredMove> {
            // Without blocking the main thread, which a screen's search may need to finish.
            val search = CoroutineScope(Dispatchers.Default).async { Engine.best(session.position, count) }
            waitUntil(60_000) { search.isCompleted }
            return runBlocking { search.await() }
        }
        play(ranked(60).last { it.move.promotion == null }.move)
        waitFor(hasText("is a mistake", substring = true))
        waitFor(hasText("Compared with the better move", substring = true) or hasText("allows", substring = true))
        snap("11b-play-on-mistake")
        tap("Try again")
        // A playable move doesn't stop the game, but doesn't count either. The engine judges a little differently each
        // time, so some of these moves may turn out good, or stop the game.
        while (session.inaccuracies.isEmpty() && session.phase != PlayOnSession.Phase.Finished) {
            val position = session.position
            val doubtful = CoroutineScope(Dispatchers.Default).async {
                val moves = Engine.best(position, 60).map { it.move }.filter { it.promotion == null }
                moves.drop(1).firstOrNull { (Engine.judge(it, position, PlayOn.TOLERANCE)?.cost ?: 0.0) in 4.0..7.0 } ?: moves[0]
            }
            waitUntil(120_000) { doubtful.isCompleted }
            val move = runBlocking { doubtful.await() }
            val good = session.good
            play(move)
            waitUntil(60_000) { session.phase !is PlayOnSession.Phase.Checking }
            if (session.phase is PlayOnSession.Phase.Stopped) {
                tap("Try again")
            } else if (session.inaccuracies.isNotEmpty()) {
                ask()
                waitFor(hasText("${position.san(move)} is playable, but", substring = true))
                waitFor(hasText("$good of 8 good moves"))
                snap("11c-play-on-playable")
            }
            ask()
        }
        while (session.phase != PlayOnSession.Phase.Finished) {
            val move = ranked(1).first().move
            val before = session.path
            play(move)
            if (session.path == before) {
                snap("failed")
                throw AssertionError("Couldn't play ${session.position.san(move)} after ${before.size} moves, ${session.phase}")
            }
            ask()
        }
        waitFor(hasText("on the way", substring = true))
        snap("11d-play-on-done")
        close()

        app.onNode(hasText("Mistakes") and isSelectable()).performClick()
        app.onNodeWithContentDescription("Filter").performClick()
        snap("12-filter")
        tap("Last 3 months")
        app.onNodeWithContentDescription("Account").performClick()
        waitFor(hasText("Export repertoire"))
        snap("13-account")
    }
}
