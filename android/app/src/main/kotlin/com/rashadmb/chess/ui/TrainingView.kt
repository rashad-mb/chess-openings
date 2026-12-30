package com.rashadmb.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Explanation
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.OpeningLine
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.RepertoireMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Square
import com.rashadmb.chess.core.Strategy
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position
import kotlinx.coroutines.delay

/**
 * Plays the lines of an opening from move 1, in the order given, until each was played to its end without a miss.
 * On the way it stops where the player's games went wrong and where they have no answer yet. A line ends with its plan.
 */
class TrainingSession(private val model: AppModel, val side: Side, val lines: List<OpeningLine>) {
    sealed interface Phase {
        data object Playing : Phase
        data object Asking : Phase

        /** Looking for the answer to a move that has none. */
        data object Searching : Phase

        /** [move] was played where the repertoire has nothing, so the engine has a look at it. */
        data class Checking(val move: Move) : Phase

        /** [played] was wrong; [move] is shown and has to be played. */
        data class Correcting(val move: Move, val played: Move) : Phase

        /** Something the player's games got wrong is answered, and explained. */
        data class Learned(val puzzle: Puzzle, val answer: Move, val isKept: Boolean) : Phase

        /** A line was played to its end. */
        data object Ending : Phase
        data class Planning(val own: Strategy, val theirs: Strategy?) : Phase
        data object Finished : Phase
    }

    /** How many lines are done. */
    var finished by mutableIntStateOf(0)
        private set
    var phase by mutableStateOf<Phase>(Phase.Playing)
        private set
    var path by mutableStateOf(emptyList<Move>())
        private set
    var note by mutableStateOf<String?>(null)
        private set

    /** What went wrong in the player's games in the position that is asked. */
    var puzzle by mutableStateOf<Puzzle?>(null)
        private set

    /** Why the last answer was wrong, once the engine knows. */
    var reason by mutableStateOf<String?>(null)
        private set

    /** The square of the piece to move, once the player asked for help. */
    var hint by mutableStateOf<Square?>(null)
        private set
    var right by mutableIntStateOf(0)
        private set
    var wrong by mutableIntStateOf(0)
        private set

    private val queue = ArrayDeque(lines)
    private var line: OpeningLine? = null
    private var isClean = true

    /** Right answers per move in this session. Moves that many lines share are played automatically after a few. */
    private val answered = HashMap<String, Int>()

    /** Positions with a problem that were answered right. */
    private val solved = HashSet<Long>()

    val position get() = path.position
    val isLast get() = queue.isEmpty()

    private fun answer(move: Move, position: Position): RepertoireMove? =
        model.repertoire(side).answers(position.key).firstOrNull { it.move == move }

    private fun isAsked(item: RepertoireMove) = (answered[item.id] ?: 0) < REPEATS

    /** Whether there is nothing left to ask in a line. */
    private fun isDone(line: OpeningLine) =
        line.puzzles.keys.all { it in solved } && (!line.isOpen || line.path.position.key in solved) &&
            model.repertoire(side).answersIn(line.path).none(::isAsked)

    /** Does what the phase calls for: the moves up to the next question, a look at an answer, or the plan. */
    suspend fun advance() {
        when (val now = phase) {
            Phase.Playing -> playOn()
            Phase.Searching -> search()
            is Phase.Checking -> check(now.move)
            is Phase.Correcting -> explain(now)
            Phase.Ending -> end()
            else -> {}
        }
    }

    private suspend fun playOn() {
        while (phase == Phase.Playing) {
            val line = line ?: queue.removeFirstOrNull() ?: return let { phase = Phase.Finished }
            if (this.line == null) {
                if (isDone(line)) {
                    finished++
                    continue
                }
                this.line = line
                path = emptyList()
                isClean = true
            }
            val position = position
            val next = line.path.getOrNull(path.size)
            puzzle = line.puzzles[position.key]?.takeIf { position.key !in solved }
            if (next == null) {
                phase = when {
                    !line.isOpen -> Phase.Ending
                    puzzle != null -> Phase.Asking
                    else -> Phase.Searching
                }
                return
            }
            val item = answer(next, position)
            if (item != null && (puzzle != null || isAsked(item))) {
                phase = Phase.Asking
                return
            }
            puzzle = null
            delay(450)
            path = path + next
            note = null
        }
    }

    private suspend fun search() {
        val path = path
        val best = model.suggest(position).firstOrNull()?.move ?: return leave()
        puzzle = Puzzle(side, path, best, null, line?.games ?: 0)
        phase = Phase.Asking
    }

    /** Finds out what is wrong with the last answer. */
    private suspend fun explain(correction: Phase.Correcting) {
        val position = position
        reason = if (isInLine && model.cost(correction.played, position) < Puzzle.TOLERANCE) {
            "${position.san(correction.played)} is playable, but it isn't the line you chose."
        } else {
            val better = model.follow(correction.move, position)
            Explanation(model.follow(correction.played, position), better).problem
        }
    }

    /** Whether the line goes on from here, rather than ending with a question. */
    private val isInLine get() = path.size < (line?.path?.size ?: 0)

    /** The move to find. */
    val expected get() = line?.path?.getOrNull(path.size) ?: puzzle?.best

    fun showHint() {
        if (phase == Phase.Asking) hint = expected?.from
    }

    fun play(move: Move) {
        val position = position
        when (val now = phase) {
            is Phase.Correcting -> if (move == now.move) accept(move)
            Phase.Asking -> {
                val expected = expected ?: return
                if (!isInLine) {
                    if (move == expected) succeed(move, position) else phase = Phase.Checking(move)
                    return
                }
                val item = answer(move, position) ?: return miss(move, expected, position)
                if (move != expected) {
                    if (hint == null) model.review(move, position, side, correct = true)
                    note = "${position.san(move)} is in your repertoire too. Now play your other move."
                    return
                }
                answered.merge(item.id, 1, Int::plus)
                succeed(move, position)
            }
            else -> {}
        }
    }

    /** Any good move is an answer where there is none yet. */
    private suspend fun check(move: Move) {
        val position = position
        // The player's usual mistake never is, even where the engine has little against it.
        val isGood = move != puzzle?.mistake && model.check(move, path).slip == null
        if (isGood) succeed(move, position) else miss(move, expected ?: return, position)
    }

    /** With a hint it doesn't count as known. */
    private fun succeed(move: Move, position: Position) {
        if (hint == null) {
            if (isInLine) model.review(move, position, side, correct = true)
            puzzle?.let { model.reviewPuzzle(it, correct = true) }
            solved += position.key
            right++
        } else {
            isClean = false
        }
        accept(move)
    }

    private fun accept(move: Move) {
        val puzzle = puzzle
        // What was missing goes into the repertoire, so that it is a line like the others from now on.
        val isKept = !isInLine && puzzle != null && model.keep(move, puzzle)
        note = null
        reason = null
        hint = null
        path = path + move
        phase = if (puzzle == null) Phase.Playing else Phase.Learned(puzzle, move, isKept)
    }

    private fun miss(move: Move, expected: Move, position: Position) {
        if (isInLine) model.review(expected, position, side, correct = false)
        puzzle?.let { model.reviewPuzzle(it, correct = false) }
        wrong++
        isClean = false
        hint = null
        val name = position.san(move)
        val right = position.san(expected)
        val moves = line?.path.orEmpty()
        // The right move at the wrong time is a matter of move order.
        val comesLater = (path.size + 2 until moves.size step 2).any { moves[it] == move }
        note = when {
            comesLater -> "$name comes later. First play $right."
            isInLine -> "$name isn't your move here. Play $right."
            else -> "$name isn't it. Play $right."
        }
        phase = Phase.Correcting(expected, move)
    }

    private suspend fun end() {
        // The plan is the reward for a line without a miss. A line that joins another has no end of its own.
        val isEnd = isClean && model.repertoire(side).moves(position.key).isEmpty()
        val own = if (isEnd) model.strategy(position, side) else null
        if (own == null) {
            delay(900)
            leave()
        } else {
            phase = Phase.Planning(own, model.strategy(position, side.other))
        }
    }

    /** Goes on after something to read. */
    fun goOn() {
        when (val now = phase) {
            is Phase.Learned -> {
                puzzle = null
                if (path.size > (line?.path?.size ?: 0)) {
                    if (now.isKept) model.extend(path, side)
                    leave()
                } else {
                    phase = Phase.Playing
                }
            }
            is Phase.Planning -> leave()
            else -> {}
        }
    }

    /** Goes to the next line. One with a miss comes back soon. */
    private fun leave() {
        val line = line ?: return
        if (isClean) finished++ else queue.add(minOf(BREAK, queue.size), line)
        this.line = null
        puzzle = null
        phase = Phase.Playing
    }

    private companion object {
        const val REPEATS = 2

        /** How many lines come before one that went wrong is played again. */
        const val BREAK = 2
    }
}

@Composable
fun TrainingView(model: AppModel, session: TrainingSession, onClose: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val phase = session.phase
    BackHandler(onBack = onClose)
    LaunchedEffect(session, phase) { session.advance() }
    LaunchedEffect(session.right) { if (session.right > 0) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    LaunchedEffect(session.wrong) { if (session.wrong > 0) haptics.performHapticFeedback(HapticFeedbackType.Reject) }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        val count = session.lines.size
        CloseBar(onClose) {
            if (count > 1) Progress(session.finished, count, Modifier.width(170.dp).semantics { contentDescription = "${session.finished} of $count lines" })
        }
        if (phase == TrainingSession.Phase.Finished) {
            // After a single line there is nothing to sum up.
            if (count == 1) LaunchedEffect(Unit) { onClose() }
            else DoneView(
                "$count lines played${if (session.wrong > 0) ", ${counted(session.wrong, "move")} missed" else " without a miss"}.", onClose)
        } else {
            Drill(model, session)
        }
    }
}

@Composable
private fun ColumnScope.Drill(model: AppModel, session: TrainingSession) {
    val path = session.path
    val phase = session.phase
    val puzzle = session.puzzle
    val position = remember(path) { path.position }
    val correction = (phase as? TrainingSession.Phase.Correcting)?.move
    val plan = phase as? TrainingSession.Phase.Planning
    var showsTheirs by remember(plan) { mutableStateOf(false) }
    val mistake = puzzle?.mistake?.takeIf { !puzzle.isChance && phase == TrainingSession.Phase.Asking }
    Column(Modifier.weight(1f), Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                remember(path, model.book) { model.book.name(path)?.name } ?: "Starting position", Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MoveStrip(path, path.size)
        }
        BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), Alignment.TopCenter) {
            BoardView(
                position, session.side, Modifier.size(min(maxWidth - 16.dp, maxHeight)), path.lastOrNull(),
                arrows = correction?.let { listOf(Arrow(it, Palette.better)) } ?: mistake?.let { listOf(Arrow(it, Palette.wrong)) }.orEmpty(),
                routes = remember(plan, showsTheirs) { plan?.let { (if (showsTheirs && it.theirs != null) it.theirs else it.own).arrows(session.side) }.orEmpty() },
                hint = session.hint, good = session.right, bad = session.wrong,
                onMove = if (phase == TrainingSession.Phase.Asking || correction != null) session::play else null)
        }
        when (phase) {
            is TrainingSession.Phase.Planning -> StrategyPanel(phase.own, phase.theirs, showsTheirs, position) { showsTheirs = it }
            is TrainingSession.Phase.Learned -> {
                val name = remember(phase) { phase.puzzle.position.san(phase.answer) }
                Text(
                    if (phase.isKept) "$name is now in your lines" else "$name is right", Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.titleMedium)
                Reasons(model, phase.puzzle, phase.answer)
            }
            is TrainingSession.Phase.Checking -> Box(Modifier.padding(horizontal = 16.dp)) { Waiting("Checking ${position.san(phase.move)}") }
            TrainingSession.Phase.Searching -> Box(Modifier.padding(horizontal = 16.dp)) { Waiting("Looking for your answer") }
            TrainingSession.Phase.Ending -> Text("End of the line", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
            else -> {
                val isAsking = phase == TrainingSession.Phase.Asking
                Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    val (title, text) = when {
                        session.note != null -> session.note!! to null
                        !isAsking -> "" to null
                        puzzle != null -> remember(puzzle) { question(puzzle) }
                        else -> "Your move" to null
                    }
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Text(title, color = if (correction != null) Palette.loss else Color.White, style = MaterialTheme.typography.titleMedium)
                        if (text != null) Text(text, color = Palette.dim)
                    }
                    if (isAsking) PlainButton("Hint", enabled = session.hint == null, onClick = session::showHint)
                }
                session.reason?.let { Text(it, Modifier.padding(horizontal = 16.dp), Palette.dim) }
            }
        }
    }
    if (phase is TrainingSession.Phase.Learned || plan != null) {
        val text = if (plan == null) "Go on" else if (!session.isLast) "Next line" else if (session.lines.size == 1) "Done" else "Finish"
        ProminentButton(text, Modifier.fillMaxWidth().padding(16.dp, 8.dp), onClick = session::goOn)
    }
}

/** What is asked where the player's games went wrong, and why. */
private fun question(puzzle: Puzzle): Pair<String, String> {
    val last = puzzle.path.lastOrNull()?.let { lastName(puzzle.path) }
    val mistake = puzzle.mistake
    return when {
        puzzle.isChance -> "$last was a mistake" to "You let it go before. How do you punish it?"
        mistake != null && puzzle.games > 1 ->
            "You usually play ${puzzle.position.san(mistake)} here" to "It happened in ${puzzle.games} games. What is better?"
        mistake != null -> "You played ${puzzle.position.san(mistake)} here" to "What is better?"
        else -> "${puzzle.side.other.label} played $last" to "You have no answer yet. What do you play?"
    }
}
