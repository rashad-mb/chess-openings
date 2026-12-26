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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Explanation
import com.rashadmb.chess.core.Lesson
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Slip
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.next
import com.rashadmb.chess.core.position
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Asks for the best move in positions from the player's own games, and then for the next ones, against an opponent who
 * answers. Goes through the positions in the [queue] until each was right, or without one, through frequent positions
 * for as long as the player likes. [isCourse] when it is a step of a course.
 */
class PuzzleSession(private val model: AppModel, private val side: Side, private var queue: List<Puzzle>? = null, val isCourse: Boolean = false) {
    sealed interface Phase {
        data object Asking : Phase
        data class Checking(val move: Move, val before: List<Move>) : Phase
        data class Wrong(val slip: Slip) : Phase

        /** The opponent is about to move. */
        data object Replying : Phase
        data object Solved : Phase
        data object Finished : Phase
    }

    var puzzle by mutableStateOf<Puzzle?>(null)
        private set
    var phase by mutableStateOf<Phase>(Phase.Asking)
        private set
    var path by mutableStateOf(emptyList<Move>())
        private set

    /** The evaluation in centipawns for White. */
    var score by mutableStateOf<Int?>(null)
        private set

    /** Good moves found in this puzzle. */
    var found by mutableIntStateOf(0)
        private set

    /** The first good move. */
    var answer by mutableStateOf<Move?>(null)
        private set

    /** Whether the answer went into the repertoire. */
    var isKept by mutableStateOf(false)
        private set

    /** The move to play, once the player asked for help. */
    var hint by mutableStateOf<Move?>(null)
        private set
    var right by mutableIntStateOf(0)
        private set
    var wrong by mutableIntStateOf(0)
        private set

    /** Only the first try at the first move counts. */
    private var isCounted = false
    private val recent = ArrayList<String>()

    /** Whether these are the player's own mistakes, rather than any frequent position. */
    val isFixing = queue != null

    /** Practises every position of a lesson until each was right. */
    constructor(model: AppModel, lesson: Lesson) : this(model, lesson.side, lesson.mistakes.map { Puzzle(it) })

    init {
        next()
    }

    fun next() {
        val waiting = queue
        val next = if (waiting != null) waiting.firstOrNull() else model.puzzles(side).next(model.puzzleRecords, recent)
        queue = waiting?.drop(1)
        puzzle = next
        path = next?.path.orEmpty()
        score = null
        found = 0
        answer = null
        isKept = false
        hint = null
        isCounted = false
        if (next != null) recent.add(next.id)
        phase = if (next == null) Phase.Finished else Phase.Asking
    }

    suspend fun showHint() {
        val asked = path
        val move = if (found == 0) puzzle?.best else model.suggest(asked.position).firstOrNull()?.move
        if (path == asked && phase == Phase.Asking) hint = move
    }

    /** Plays the move for the player. */
    fun showAnswer() {
        val move = hint ?: return
        if (phase != Phase.Asking) return
        count(isRight = false)
        path = path + move
        accept(move)
    }

    fun play(move: Move) {
        val puzzle = puzzle ?: return
        if (phase != Phase.Asking) return
        val before = path
        path = before + move
        if ((found == 0 && move == puzzle.best) || model.repertoire(side).contains(move, before.position.key)) {
            count(isRight = true, move)
            accept(move)
        } else {
            phase = Phase.Checking(move, before)
        }
    }

    /** Does what the phase calls for: the opponent's move, a look at the player's, or the evaluation. */
    suspend fun advance() {
        when (val now = phase) {
            is Phase.Checking -> check(now)
            Phase.Replying -> {
                val move = model.reply(path, side)
                delay(500)
                if (move != null) path = path + move
                phase = if (move == null || position.legalMoves().isEmpty()) Phase.Solved else Phase.Asking
            }
            Phase.Asking, Phase.Solved -> model.whiteScore(path)?.let { score = it }
            else -> {}
        }
    }

    val position get() = path.position

    private suspend fun check(now: Phase.Checking) {
        val check = model.check(now.move, now.before)
        if (check.score != null) score = if (side == Side.WHITE) check.score else -check.score
        // The player's usual mistake is never the answer, even where the engine has little against it.
        val isMistake = found == 0 && now.move == puzzle?.mistake
        val slip = check.slip ?: if (isMistake) model.slip(now.move, now.before) else null
        if (slip != null) {
            count(isRight = false)
            phase = Phase.Wrong(slip)
        } else {
            count(isRight = true, now.move)
            accept(now.move)
        }
    }

    private fun accept(move: Move) {
        if (found == 0) answer = move
        found++
        hint = null
        phase = if (found >= Puzzle.MOVES || position.legalMoves().isEmpty()) Phase.Solved else Phase.Replying
    }

    /** Back to the position before the wrong move. */
    fun tryAgain() {
        path = (phase as? Phase.Wrong)?.slip?.path ?: return
        phase = Phase.Asking
    }

    private fun count(isRight: Boolean, move: Move? = null) {
        val puzzle = puzzle ?: return
        if (isCounted) return
        isCounted = true
        if (isRight) right++ else wrong++
        // Solved with a hint, it comes back like a missed one.
        val isSolved = isRight && hint == null
        isKept = isFixing && move != null && model.keep(move, puzzle)
        model.reviewPuzzle(puzzle, isSolved)
        if (!isSolved) queue = queue?.plus(puzzle)
    }
}

@Composable
fun PuzzleView(model: AppModel, session: PuzzleSession, onDone: () -> Unit, onClose: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val phase = session.phase
    BackHandler(onBack = onClose)
    LaunchedEffect(session, phase, session.path) { session.advance() }
    LaunchedEffect(session.found) { if (session.found > 0) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    LaunchedEffect(phase) { if (phase is PuzzleSession.Phase.Wrong) haptics.performHapticFeedback(HapticFeedbackType.Reject) }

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
        val slip = (phase as? PuzzleSession.Phase.Wrong)?.slip
        val player = remember(slip) { slip?.let(::LinePlayer) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
            Prompt(session, puzzle, remember(puzzle.id) { model.book.name(puzzle.path)?.name })
            val path = session.path
            val wrong = puzzle.mistake?.takeIf { session.isFixing && !puzzle.isChance && path.size == puzzle.path.size }
            EvaluatedBoard(
                player?.score ?: session.score, player?.position ?: remember(path) { path.position }, puzzle.side,
                player?.lastMove ?: path.lastOrNull(),
                arrows = if (player == null && wrong != null) listOf(Arrow(wrong, Palette.loss)) else emptyList(), hint = session.hint?.from?.takeIf { player == null },
                onMove = if (phase == PuzzleSession.Phase.Asking) session::play else null)
            if (player != null) {
                SlipPanel(player, "${player.slip.position.san(player.slip.move)} isn't it", Palette.loss, note(model, session, puzzle, player.slip))
            } else if (phase == PuzzleSession.Phase.Solved) {
                Reasons(model, session, puzzle)
            } else {
                Status(session, puzzle)
            }
        }
        if (slip != null) ProminentButton("Try again", Modifier.fillMaxWidth().padding(16.dp, 8.dp), onClick = session::tryAgain)
        if (phase == PuzzleSession.Phase.Solved) ProminentButton("Next", Modifier.fillMaxWidth().padding(16.dp, 8.dp), onClick = session::next)
    }
}

/** Said about a wrong move. The repertoire's answer comes first, because the engine may prefer another. */
private fun note(model: AppModel, session: PuzzleSession, puzzle: Puzzle, slip: Slip): String? {
    val best = puzzle.best
    if (session.found > 0 || !model.repertoire(puzzle.side).contains(best, slip.position.key)) return slip.problem
    return model.playableNote(slip.move, best, slip.position) ?: "Your repertoire has ${slip.position.san(best)} here."
}

/** What is asked, above the board. Always two lines, so that the board stays where it is. */
@Composable
private fun Prompt(session: PuzzleSession, puzzle: Puzzle, opening: String?) =
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp)) {
        val path = session.path
        // The opponent's last move stays there while the player's is looked at.
        val asked = if (path.position.turn == puzzle.side) path else path.dropLast(1)
        val last = asked.lastOrNull()?.let { lastName(asked) }
        val mistake = puzzle.mistake?.takeIf { session.isFixing && !puzzle.isChance }
        val answer = session.answer
        val (title, text) = when {
            session.phase == PuzzleSession.Phase.Solved -> "Solved" to when {
                session.isKept && answer != null -> "${puzzle.position.san(answer)} is now in your line."
                answer != null && answer != puzzle.best -> "${puzzle.position.san(answer)} works too. ${puzzle.position.san(puzzle.best)} is the first choice."
                else -> "${counted(session.found, "good move")} played"
            }
            session.found > 0 && session.phase != PuzzleSession.Phase.Replying ->
                "${puzzle.side.other.label} played $last" to "Find the next good move, ${session.found + 1} of ${Puzzle.MOVES}"
            session.found > 0 -> "${lastName(path)} is right" to "${puzzle.side.other.label} is thinking"
            puzzle.isChance -> "$last was a mistake" to "How do you punish it?"
            mistake != null -> {
                val name = remember(puzzle.id) { puzzle.position.san(mistake) }
                (if (puzzle.games > 1) "You usually play $name here" else "You played $name here") to "What is better?"
            }
            last == null -> "Your first move" to "What do you play?"
            session.isFixing -> "${puzzle.side.other.label} played $last" to "You have no answer to this yet"
            else -> "${puzzle.side.other.label} played $last" to listOfNotNull(opening, "${counted(puzzle.games, "game")} of yours").joinToString(", ")
        }
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(text, color = Palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }

@Composable
private fun Status(session: PuzzleSession, puzzle: Puzzle) {
    val scope = rememberCoroutineScope()
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        when (val phase = session.phase) {
            PuzzleSession.Phase.Asking -> {
                Text("Your move", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (session.hint == null) PlainButton("Hint") { scope.launch { session.showHint() } }
                else PlainButton("Show me", onClick = session::showAnswer)
            }
            is PuzzleSession.Phase.Checking -> Waiting("Checking ${phase.before.position.san(phase.move)}")
            else -> {}
        }
    }
}

/** Why the answer is good, and what is wrong with what the player did in their games. */
@Composable
private fun Reasons(model: AppModel, session: PuzzleSession, puzzle: Puzzle) {
    val answer = session.answer ?: return
    val worse = puzzle.mistake?.takeIf { it != answer && it != puzzle.best }
    var text by remember(puzzle.id) { mutableStateOf<Explanation?>(null) }
    LaunchedEffect(puzzle.id) {
        val better = model.follow(answer, puzzle.position)
        // Without a worse move there is only something good to say.
        text = Explanation(if (worse == null) better else model.follow(worse, puzzle.position), better)
    }
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
        val shown = text ?: return Waiting("Working out why")
        Reason(Icons.Filled.CheckCircle, Palette.win, shown.solution)
        if (worse != null) {
            val note = model.playableNote(worse, puzzle.best, puzzle.position)
            Reason(if (note == null) Icons.Filled.Cancel else Icons.Filled.Info, if (note == null) Palette.loss else Palette.dim, note ?: shown.problem)
        }
    }
}
