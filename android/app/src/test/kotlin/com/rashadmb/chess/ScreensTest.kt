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
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.OpeningLine
import com.rashadmb.chess.core.PlayOn
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.parseMoves
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.squareName
import com.rashadmb.chess.ui.PlayOnSession
import com.rashadmb.chess.ui.Screen
import com.rashadmb.chess.ui.TrainingSession
import com.rashadmb.chess.ui.lastMove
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

    private fun scrollTo(text: String) = app.onNode(hasScrollAction()).performScrollToNode(hasText(text))
    private fun back() = app.onNodeWithContentDescription("Back").performClick()
    private fun close() = app.onNodeWithContentDescription("Close").performClick()

    private fun tab(name: String) {
        app.onNode(hasText(name) and hasClickAction() and isSelectable()).performClick()
    }

    private fun openOpening(name: String) {
        val place = hasContentDescription("$name, ", substring = true) and hasClickAction()
        if (app.onAllNodes(place).fetchSemanticsNodes().isNotEmpty()) {
            app.onNode(place).performClick()
        } else {
            tap("Others")
            tab("Black")
            scrollTo(name)
            tap(name)
        }
        waitFor(hasContentDescription("More"))
        app.waitForIdle()
    }

    /** With Black, whether or not the opening has White lines as well. */
    private fun tapEither(alone: String, black: String) {
        waitUntil(30_000) { listOf(alone, black).any { app.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } }
        app.onNode(hasText(alone) or hasText(black)).performClick()
    }

    private fun tapPractice() = tapEither("Practice", "Practice Black")

    private fun editLines() {
        app.onNodeWithContentDescription("More").performClick()
        tapEither("Edit lines", "Edit Black lines")
    }

    /** From an opening back to the map. */
    private fun backToMap() {
        while (app.activity.nav.stack.isNotEmpty()) {
            back()
            app.waitForIdle()
        }
    }

    /** Plays the lines that were just started to the end, always with the right move. */
    private fun practise(side: Side, picture: String) {
        val nav = app.activity.nav
        val session = nav.training!!
        val seen = HashSet<String>()
        // A failure shows where it got stuck.
        repeat(1500) {
            waitUntil(60_000) {
                nav.training == null || when (session.phase) {
                    TrainingSession.Phase.Playing, TrainingSession.Phase.Searching, TrainingSession.Phase.Ending, is TrainingSession.Phase.Checking -> false
                    else -> true
                }
            }
            if (nav.training == null) return
            val phase = session.phase
            val puzzle = session.puzzle
            val name = when {
                phase is TrainingSession.Phase.Planning -> "plan"
                phase is TrainingSession.Phase.Learned -> if (phase.isKept) "kept" else "learned"
                phase == TrainingSession.Phase.Asking && puzzle != null -> if (puzzle.mistake == null) "no-answer" else "mistake"
                else -> null
            }
            if (name == "kept" || name == "learned") waitUntil(60_000) { app.onAllNodesWithText("Working out why").fetchSemanticsNodes().isEmpty() }
            if (name != null && seen.add(name)) snap("$picture-$name")
            when (phase) {
                is TrainingSession.Phase.Planning -> {
                    if (phase.theirs != null && seen.add("theirs")) {
                        tap("Their plan")
                        snap("$picture-their-plan")
                    }
                    tap(if (!session.isLast) "Next line" else if (session.lines.size == 1) "Done" else "Finish")
                }
                is TrainingSession.Phase.Learned -> tap("Go on")
                TrainingSession.Phase.Finished -> {
                    assertEquals(session.lines.size, session.finished)
                    snap("$picture-done")
                    tap("Finish")
                }
                else -> session.expected!!.let {
                    square(squareName(it.from), side)
                    square(squareName(it.to), side)
                }
            }
            app.waitForIdle()
        }
        snap("failed")
        throw AssertionError("Practice never ended, ${session.phase} after ${session.path.size} moves, ${session.finished} of ${session.lines.size}")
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

    @Test fun walkthrough() {
        snap("1-sign-in")
        app.onNode(hasSetTextAction()).performTextInput("someone")
        tap("Load my games")

        // Openings: 3... fxe5 in the Damiano Defense gets the king chased around.
        waitFor(hasContentDescription("Italian Game, ", substring = true), 120_000)
        val model = app.activity.model
        waitUntil(240_000) { model.unchecked == 0 && model.unreviewed == 0 }
        val map = model.map!!
        assertTrue(map.stops.all { it.isLit })
        assertTrue(map.stops.zipWithNext().all { (a, b) -> a.games >= b.games })
        snap("2-openings-no-lines")
        val damiano = model.plans(Side.BLACK).first { plan -> plan.fixes.any { it.puzzle.mistake?.uci == "f6e5" } }
        openOpening(damiano.name)
        snap("3-opening-no-lines")

        // The costliest mistakes can be looked at next to the lines.
        editLines()
        waitFor(hasText("Build Black lines from my games"))
        snap("5a-no-lines")
        tap("fxe5")
        waitFor(hasText("Play ", substring = true))
        tap("After fxe5")
        waitFor(hasText("fxe5 allows", substring = true))
        app.mainClock.advanceTimeBy(4_000)
        snap("4-play-it-out")
        back()
        back()

        // Lines are made from the games and carried on to move 12.
        tap("Build my lines")
        snap("3-opening-extending")
        waitUntil(180_000) { model.extending == null }
        backToMap()
        snap("2-openings")
        tap("Others")
        snap("2-others")
        tab("Black")
        back()

        // The lines answer 2. Nf3 with the more common Nc6, so the mistake after 2... f6 is a line of its own.
        openOpening(damiano.name)
        val line = model.lines(Side.BLACK, damiano.name).first { line -> line.puzzles.values.any { it.mistake?.uci == "f6e5" } }
        assertEquals(OpeningLine.Status.SHAKY, line.status)
        snap("3-opening-mistake")
        tapPractice()
        while (app.activity.nav.training!!.puzzle?.mistake?.uci != "f6e5") {
            val session = app.activity.nav.training!!
            waitUntil(60_000) { session.phase == TrainingSession.Phase.Asking || session.phase is TrainingSession.Phase.Learned }
            if (session.phase is TrainingSession.Phase.Learned) tap("Go on")
            else if (session.puzzle?.mistake?.uci != "f6e5") session.expected!!.let {
                square(squareName(it.from), Side.BLACK)
                square(squareName(it.to), Side.BLACK)
            }
        }
        waitFor(hasText("fxe5 here", substring = true))
        snap("6a-mistake")
        square("f6", Side.BLACK)
        square("e5", Side.BLACK)
        waitFor(hasText("fxe5 isn't it", substring = true))
        waitFor(hasText("allows", substring = true) or hasText("loses", substring = true) or hasText("lets", substring = true))
        snap("6b-mistake-again")
        practise(Side.BLACK, "6c")
        assertTrue("the mistake is fixed", model.plans(Side.BLACK).flatMap { it.fixes }.none { it.puzzle.mistake?.uci == "f6e5" })
        backToMap()

        // Without an answer to 2. Bf4, that is a line of its own.
        val bishop = parseMoves("1. d4 d5 2. Bf4", Game.PLIES)
        for (answer in model.repertoire(Side.BLACK).answers(bishop.position.key)) {
            app.runOnUiThread { model.remove(answer.move, bishop.position, Side.BLACK) }
        }
        assertTrue(model.plans(Side.BLACK).any { plan -> model.lines(Side.BLACK, plan.name).any { it.path == bishop && it.status == OpeningLine.Status.MISSING } })

        // The opening with the most to learn, from the first line to the last.
        val names = model.plans(Side.BLACK).map { it.name }
        val name = names.maxBy { name -> model.lines(Side.BLACK, name).let { all -> all.size + 10 * all.count { it.status == OpeningLine.Status.MISSING } } }
        openOpening(name)
        val before = model.lines(Side.BLACK, name)
        snap("3-opening")
        tapPractice()
        waitFor(hasText("Your move") or hasText("What", substring = true))
        practise(Side.BLACK, "7")
        for (missing in before.filter { it.status == OpeningLine.Status.MISSING }) {
            assertTrue("${lastMove(missing.path)} has an answer now", model.repertoire(Side.BLACK).answers(missing.path.position.key).isNotEmpty())
        }
        val after = model.lines(Side.BLACK, name)
        assertTrue(after.count { it.status == OpeningLine.Status.KNOWN } > before.count { it.status == OpeningLine.Status.KNOWN })
        assertTrue(after.none { it.status == OpeningLine.Status.SHAKY })
        app.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(0)
        waitUntil(60_000) { app.onAllNodesWithText("Practice", substring = true).fetchSemanticsNodes().isNotEmpty() }
        snap("3-opening-practised")

        // A tapped line is played alone, and a wrong move brings it back.
        val known = after.first { it.status == OpeningLine.Status.KNOWN && !it.isOpen }
        app.runOnUiThread { app.activity.nav.training = TrainingSession(model, Side.BLACK, listOf(known)) }
        waitFor(hasText("Your move"))
        app.onNodeWithText("Hint").performClick()
        val training = app.activity.nav.training!!
        val wrong = training.position.legalMoves().last { it != training.expected && model.repertoire(Side.BLACK).answers(training.position.key).none { own -> own.move == it } }
        square(squareName(wrong.from), Side.BLACK)
        square(squareName(wrong.to), Side.BLACK)
        waitFor(hasText("lay ${training.position.san(training.expected!!)}.", substring = true))
        snap("6d-line-wrong")
        practise(Side.BLACK, "8")
        editLines()
        waitFor(hasText("Browse and add moves"))
        snap("8-lines")
        backToMap()
        snap("2-openings-practised")

        tab("Games")
        waitFor(hasText("against opponent", substring = true))
        snap("9a-games")
        tab("Clean")
        waitFor(hasText("Clean opening") or hasText("No clean openings lately"))
        assertEquals(0, app.onAllNodes(hasText("Played", substring = true)).fetchSemanticsNodes().size)
        tab("Mistakes")
        waitFor(hasText("Played", substring = true))
        assertEquals(0, app.onAllNodes(hasText("Clean opening")).fetchSemanticsNodes().size)
        snap("9b-games-mistakes")
        app.onNodeWithContentDescription("Strictness").performClick()
        waitFor(hasText("Normal"))
        fun set(level: Float) = app.onNode(hasContentDescription("Strictness") and SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { it(level) }
        set(2f)
        waitFor(hasText("Strict"))
        snap("9e-strictness")
        set(1f)
        waitFor(hasText("Normal"))
        app.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onFirst().performSemanticsAction(SemanticsActions.Dismiss)
        app.waitForIdle()
        app.onAllNodes(hasText("against opponent", substring = true)).onFirst().performClick()
        waitFor(hasText("was the mistake", substring = true))
        waitUntil(30_000) { app.onAllNodes(hasText("Working out the next moves")).fetchSemanticsNodes().isEmpty() }
        snap("9c-game")
        app.onNodeWithContentDescription("Back one move").performClick()
        snap("9d-game-before")
        tap("Fix it")
        waitFor(hasText("What is better?"))
        close()
        back()

        tab("Tree")
        square("e2", Side.WHITE)
        square("e4", Side.WHITE)
        waitFor(hasText("e5"))
        tap("e5")
        waitFor(hasContentDescription("1. e4"))
        waitUntil(20_000) { app.onAllNodes(hasText("+", substring = true)).fetchSemanticsNodes().size > 1 }
        snap("6-tree")

        tab("Puzzles")
        tab("Black")
        snap("10-puzzles")
        app.onAllNodesWithText("Start").onFirst().performClick()
        waitFor(hasText("White played", substring = true) or hasText("was a mistake", substring = true))
        app.onNodeWithText("Hint").performClick()
        snap("10a-answer")
        tap("Show me")
        waitFor(hasText("Find the next good move"))
        snap("10b-next-move")
        close()

        // A game that is over, like the mate in the Italian Game, is no place to play on from.
        for (side in Side.entries) {
            val starts = model.playOnStarts(side).values.flatten() + model.frequentStarts(side).values.flatten()
            assertTrue(starts.isNotEmpty() && starts.all { it.position.legalMoves().isNotEmpty() })
        }

        // Playing on: the worst move has to stop the game, the engine's moves lead to the end.
        app.onAllNodesWithText("Start")[1].performClick()
        waitFor(hasText("You often get here. What now?"))
        app.onNodeWithText("Hint").performClick()
        snap("11a-play-on")
        val session = app.activity.nav.playOn!!
        assertEquals("Puzzles still shows the color from before the training", Side.BLACK, session.side)
        fun play(move: Move) {
            square(squareName(move.from), Side.BLACK)
            square(squareName(move.to), Side.BLACK)
        }
        fun ask() = waitUntil(60_000) { session.phase == PlayOnSession.Phase.Asking || session.phase == PlayOnSession.Phase.Finished }
        play(ranked(session.position, 60).last { it.move.promotion == null }.move)
        waitFor(hasText("is a mistake", substring = true))
        assertEquals(2, app.onAllNodesWithContentDescription("Better").fetchSemanticsNodes().size)
        snap("11b-play-on-mistake")
        tap("Try again")
        // After a playable move the game may go on, but the move doesn't count. The engine judges a little differently each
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
            val stopped = session.phase as? PlayOnSession.Phase.Stopped
            if (stopped?.isMistake == false) {
                waitFor(hasText("${position.san(move)} is playable, but not best"))
                assertEquals(good, session.good)
                snap("11c-play-on-playable")
                tap("Keep going")
                assertTrue("the move stays", session.path.size > stopped.slip.path.size)
            } else if (stopped != null) {
                tap("Try again")
            }
            ask()
        }
        while (session.phase != PlayOnSession.Phase.Finished) {
            val move = ranked(session.position, 1).first().move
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

        tab("Openings")
        app.onNodeWithContentDescription("Filter").performClick()
        snap("12-filter")
        tap("Last 3 months")
        app.onNodeWithContentDescription("Account").performClick()
        waitFor(hasText("Export repertoire"))
        snap("13-account")
    }
}
