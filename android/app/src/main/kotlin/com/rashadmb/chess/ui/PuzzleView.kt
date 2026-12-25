package com.rashadmb.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Lesson
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Square
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.next

/**
 * Asks for the best move in positions from the player's own games: those in the [queue] until each was right, or
 * without one, answers to frequent moves for as long as the player likes. [isCourse] when it is a step of a course.
 */
class PuzzleSession(private val model: AppModel, private val side: Side, private var queue: List<Puzzle>? = null, val isCourse: Boolean = false) {
    sealed interface Phase {
        data object Asking : Phase

        /** The engine is looking at a move that isn't the expected one. */
        data class Checking(val move: Move) : Phase
        /** [move] is null when the player asked for the answer. [isKept] when it is now in the repertoire. */
        data class Answered(val move: Move?, val isRight: Boolean, val isKept: Boolean) : Phase
        data object Finished : Phase
    }

    var puzzle by mutableStateOf<Puzzle?>(null)
        private set
    var phase by mutableStateOf<Phase>(Phase.Asking)
        private set

    /** The square of the piece to move, once the player asked for help. */
    var hint by mutableStateOf<Square?>(null)
        private set
    var right by mutableIntStateOf(0)
        private set
    var wrong by mutableIntStateOf(0)
        private set
    private val recent = ArrayList<String>()

    /** Whether these are the player's own mistakes, rather than any frequent position. */
    val isFixing = queue != null

    /** Practises every position of a lesson until each was right. */
    constructor(model: AppModel, lesson: Lesson) : this(model, lesson.side, lesson.mistakes.map { Puzzle(it) })

    init {
        next()
    }

    fun next() {
        hint = null
        val waiting = queue
        val next = if (waiting != null) waiting.firstOrNull() else model.puzzles(side).next(model.puzzleRecords, recent)
        queue = waiting?.drop(1)
        puzzle = next
        if (next != null) recent.add(next.id)
        phase = if (next == null) Phase.Finished else Phase.Asking
    }

    fun showHint() {
        hint = puzzle?.best?.from
    }

    fun showAnswer() {
        val puzzle = puzzle ?: return
        if (phase == Phase.Asking) finish(puzzle, null, isRight = false)
    }

    fun answer(move: Move) {
        val puzzle = puzzle ?: return
        if (phase != Phase.Asking) return
        if (move == puzzle.best || model.repertoire(side).contains(move, puzzle.position.key)) {
            finish(puzzle, move, isRight = true)
        } else {
            phase = Phase.Checking(move)
        }
    }

    /** Asks the engine about an unexpected move. */
    suspend fun check() {
        val puzzle = puzzle ?: return
        val move = (phase as? Phase.Checking)?.move ?: return
        val cost = model.cost(move, puzzle.position)
        finish(puzzle, move, isRight = move != puzzle.mistake && cost < Puzzle.TOLERANCE)
    }

    private fun finish(puzzle: Puzzle, move: Move?, isRight: Boolean) {
        // Solved with a hint, it comes back like a missed one.
        val isSolved = isRight && hint == null
        val isKept = isFixing && isRight && move != null && model.keep(move, puzzle)
        phase = Phase.Answered(move, isRight, isKept)
        if (isRight) right++ else wrong++
        model.reviewPuzzle(puzzle, isSolved)
        if (!isSolved) queue = queue?.plus(puzzle)
    }
}

@Composable
fun PuzzleView(model: AppModel, session: PuzzleSession, onDone: () -> Unit, onClose: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val phase = session.phase
    BackHandler(onBack = onClose)
    LaunchedEffect(session, phase) { session.check() }
    LaunchedEffect(session.right) { if (session.right > 0) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    LaunchedEffect(session.wrong) { if (session.wrong > 0) haptics.performHapticFeedback(HapticFeedbackType.Reject) }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        val answered = session.right + session.wrong
        CloseBar(onClose) {
            if (session.isCourse) StepBar(Step.FIX)
            else Text(if (answered == 0) "Puzzles" else "${session.right} of $answered right", style = MaterialTheme.typography.titleMedium)
        }
        val puzzle = session.puzzle
        if (puzzle == null) {
            if (session.isCourse) LaunchedEffect(Unit) { onDone() }
            else DoneView("If it goes wrong in a game again, it comes back to its opening.", onClose)
            return
        }
        key(session.right + session.wrong, puzzle.id, phase is PuzzleSession.Phase.Answered) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp),
                Arrangement.spacedBy(14.dp),
            ) {
                if (phase is PuzzleSession.Phase.Answered) Answer(model, puzzle, phase) else Question(model, session, puzzle, phase)
            }
        }
        if (phase is PuzzleSession.Phase.Answered) {
            ProminentButton("Next", Modifier.fillMaxWidth().padding(16.dp, 8.dp), onClick = session::next)
        }
    }
}

/** What is asked, above the board. */
@Composable
private fun Prompt(session: PuzzleSession, puzzle: Puzzle, opening: String?) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val last = puzzle.path.lastOrNull()?.let { lastName(puzzle.path) }
    val mistake = puzzle.mistake?.takeIf { session.isFixing && !puzzle.isChance }
    val (title, text) = when {
        puzzle.isChance -> "$last was a mistake" to "How do you punish it?"
        mistake != null -> {
            val name = remember(puzzle.id) { puzzle.position.san(mistake) }
            (if (puzzle.games > 1) "You usually play $name here" else "You played $name here") to "What is better?"
        }
        last == null -> "Your first move" to "What do you play?"
        session.isFixing -> "${puzzle.side.other.label} played $last" to "You have no answer to this yet. What is best?"
        else -> "${puzzle.side.other.label} played $last" to listOfNotNull(opening, "${counted(puzzle.games, "game")} of yours").joinToString(", ")
    }
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(text, color = Palette.dim)
}

@Composable
private fun Question(model: AppModel, session: PuzzleSession, puzzle: Puzzle, phase: PuzzleSession.Phase) {
    Prompt(session, puzzle, remember(puzzle.id) { model.book.name(puzzle.path)?.name })
    val position = remember(puzzle) { puzzle.position }
    val checked = (phase as? PuzzleSession.Phase.Checking)?.move
    val wrong = puzzle.mistake?.takeIf { session.isFixing && !puzzle.isChance && checked == null }
    BoardView(
        remember(position, checked) { checked?.let(position::after) ?: position }, puzzle.side,
        lastMove = checked ?: puzzle.path.lastOrNull(), arrows = listOfNotNull(wrong?.let { Arrow(it, Palette.loss) }),
        hint = session.hint.takeIf { checked == null },
        onMove = if (checked == null) session::answer else null)
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (checked != null) {
            Waiting("Checking ${position.san(checked)}")
        } else {
            Text("Your move", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (session.hint == null) PlainButton("Hint", onClick = session::showHint)
            else PlainButton("Show me", onClick = session::showAnswer)
        }
    }
}

@Composable
private fun Answer(model: AppModel, puzzle: Puzzle, answer: PuzzleSession.Phase.Answered) {
    val position = remember(puzzle) { puzzle.position }
    val name = answer.move?.let(position::san)
    val best = position.san(puzzle.best)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            when {
                name == null -> "Play $best"
                !answer.isRight -> "$name isn't it. Play $best."
                answer.move == puzzle.best -> "$best is right"
                else -> "$name works too. $best is the first choice."
            },
            color = if (answer.isRight) Palette.win else if (name == null) Color.White else Palette.loss,
            style = MaterialTheme.typography.titleLarge)
        if (answer.isKept) Text("Now it is in your line.", color = Palette.dim)
    }
    // After a right answer, the comparison is with what went wrong in the player's games.
    val worse = (if (answer.isRight || answer.move == null) puzzle.mistake else answer.move).takeIf { it != puzzle.best }
    val note = if (worse != null && worse != answer.move) model.playableNote(worse, puzzle.best, position) else null
    CompareView(model, position, puzzle.path, worse, puzzle.best, note)
}
