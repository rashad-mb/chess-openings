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
 * without one, puzzles for as long as the player likes.
 */
class PuzzleSession(private val model: AppModel, private val side: Side, private var queue: List<Puzzle>? = null) {
    sealed interface Phase {
        data object Asking : Phase

        /** The engine is looking at a move that isn't the expected one. */
        data class Checking(val move: Move) : Phase
        data class Answered(val move: Move, val isRight: Boolean) : Phase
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

    private fun finish(puzzle: Puzzle, move: Move, isRight: Boolean) {
        // Solved with a hint, it comes back like a missed one.
        val isSolved = isRight && hint == null
        phase = Phase.Answered(move, isRight)
        if (isRight) right++ else wrong++
        model.reviewPuzzle(puzzle, isSolved)
        if (!isSolved) queue = queue?.plus(puzzle)
    }
}

@Composable
fun PuzzleView(model: AppModel, session: PuzzleSession, onClose: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val phase = session.phase
    BackHandler(onBack = onClose)
    LaunchedEffect(session, phase) { session.check() }
    LaunchedEffect(session.right) { if (session.right > 0) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    LaunchedEffect(session.wrong) { if (session.wrong > 0) haptics.performHapticFeedback(HapticFeedbackType.Reject) }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        val answered = session.right + session.wrong
        CloseBar(if (answered == 0) "Puzzles" else "${session.right} of $answered right", onClose)
        val puzzle = session.puzzle
        if (puzzle == null) {
            DoneView("If it goes wrong in a game again, it comes back to Mistakes.", onClose)
            return
        }
        key(session.right + session.wrong, puzzle.id, phase is PuzzleSession.Phase.Answered) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp),
                Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(model.book.name(puzzle.path)?.name ?: "Opening", style = MaterialTheme.typography.titleMedium)
                    val origin = when {
                        puzzle.isChance -> "your opponent has just made a mistake"
                        puzzle.mistake == null -> "a typical position from your games"
                        else -> "you went wrong here before"
                    }
                    Text("Move ${puzzle.path.size / 2 + 1}, $origin", color = Palette.dim)
                }
                if (phase is PuzzleSession.Phase.Answered) Answer(model, puzzle, phase) else Question(session, puzzle, phase)
            }
        }
        if (phase is PuzzleSession.Phase.Answered) {
            ProminentButton("Next", Modifier.fillMaxWidth().padding(16.dp, 8.dp), onClick = session::next)
        }
    }
}

@Composable
private fun Question(session: PuzzleSession, puzzle: Puzzle, phase: PuzzleSession.Phase) {
    val position = remember(puzzle) { puzzle.position }
    val checked = (phase as? PuzzleSession.Phase.Checking)?.move
    BoardView(
        remember(position, checked) { checked?.let(position::after) ?: position }, puzzle.side,
        lastMove = checked ?: puzzle.path.lastOrNull(), hint = session.hint.takeIf { checked == null },
        onMove = if (checked == null) session::answer else null)
    Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (checked != null) {
            Waiting("Checking ${position.san(checked)}")
        } else {
            Text("Find the best move for ${puzzle.side.label}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            PlainButton("Hint", enabled = session.hint == null, onClick = session::showHint)
        }
    }
}

@Composable
private fun Answer(model: AppModel, puzzle: Puzzle, answer: PuzzleSession.Phase.Answered) {
    val position = remember(puzzle) { puzzle.position }
    val name = position.san(answer.move)
    val best = position.san(puzzle.best)
    Text(
        when {
            !answer.isRight -> "$name isn't it. Play $best."
            answer.move == puzzle.best -> "$best is right"
            else -> "$name works too. $best is the first choice."
        },
        color = if (answer.isRight) Palette.win else Palette.loss, style = MaterialTheme.typography.titleLarge)
    // After a right answer, the comparison is with what went wrong in the player's games.
    val worse = (if (answer.isRight) puzzle.mistake else answer.move).takeIf { it != puzzle.best }
    val note = if (answer.isRight && worse != null) model.playableNote(worse, puzzle.best, position) else null
    CompareView(model, position, puzzle.path, worse, puzzle.best, note)
}
