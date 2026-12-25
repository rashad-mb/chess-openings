package com.rashadmb.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Explanation
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.RepertoireMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Square
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position
import kotlinx.coroutines.delay

/**
 * Drills repertoire lines from move 1 until each was played to its end without a miss. Lines with unknown moves come
 * first.
 */
class TrainingSession(private val model: AppModel, val side: Side, val lines: List<List<Move>>) {
    sealed interface Phase {
        data object Playing : Phase
        data object Asking : Phase

        /** [played] was wrong; [move] is shown and has to be played. */
        data class Correcting(val move: Move, val played: Move) : Phase
        data object Finished : Phase
    }

    var finished by mutableStateOf(emptySet<List<Move>>())
        private set
    var phase by mutableStateOf<Phase>(Phase.Playing)
        private set
    var path by mutableStateOf(emptyList<Move>())
        private set
    var note by mutableStateOf<String?>(null)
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

    private var line = emptyList<Move>()
    private var isClean = true

    /** Right answers per move in this session. Moves that many lines share are played automatically after a few. */
    private val answered = HashMap<String, Int>()

    val position get() = path.position

    private fun answer(move: Move, position: Position): RepertoireMove? =
        model.repertoire(side).answers(position.key).firstOrNull { it.move == move }

    private fun isAsked(item: RepertoireMove) = (answered[item.id] ?: 0) < REPEATS

    /** Plays moves by itself up to the next question, and goes on to the next line at the end of one. */
    suspend fun advance() {
        while (phase == Phase.Playing) {
            if (line.isEmpty()) {
                val repertoire = model.repertoire(side)
                // Nothing left to ask in these.
                finished = finished + lines.filter { repertoire.answersIn(it).none(::isAsked) }
                val next = repertoire.nextLine(lines, finished)
                if (next == null) {
                    phase = Phase.Finished
                    return
                }
                line = next
                path = emptyList()
                isClean = true
            }
            val next = line.getOrNull(path.size)
            if (next == null) {
                if (isClean) finished = finished + setOf(line)
                delay(900)
                line = emptyList()
                continue
            }
            val item = answer(next, position)
            if (item != null && isAsked(item)) {
                phase = Phase.Asking
                return
            }
            delay(450)
            path = path + next
            note = null
        }
    }

    /** Finds out what is wrong with the last answer. */
    suspend fun explain() {
        val correction = phase as? Phase.Correcting ?: return
        val position = position
        reason = if (model.cost(correction.played, position) < Puzzle.TOLERANCE) {
            "${position.san(correction.played)} is playable, but it isn't the line you chose."
        } else {
            val better = model.follow(correction.move, position)
            Explanation(model.follow(correction.played, position), better).problem
        }
    }

    fun showHint() {
        if (phase == Phase.Asking) hint = line[path.size].from
    }

    fun play(move: Move) {
        val position = position
        when (val now = phase) {
            is Phase.Correcting -> if (move != now.move) return
            Phase.Asking -> {
                val expected = line[path.size]
                val item = answer(move, position)
                if (item == null) {
                    miss(move, expected, position)
                    return
                }
                // With a hint it doesn't count as known.
                if (hint == null) {
                    model.review(move, position, side, correct = true)
                    right++
                } else {
                    isClean = false
                }
                if (move != expected) {
                    note = "${position.san(move)} is in your repertoire too. Now play your other move."
                    return
                }
                answered.merge(item.id, 1, Int::plus)
            }
            Phase.Playing, Phase.Finished -> return
        }
        note = null
        reason = null
        hint = null
        path = path + move
        phase = Phase.Playing
    }

    private fun miss(move: Move, expected: Move, position: Position) {
        model.review(expected, position, side, correct = false)
        wrong++
        isClean = false
        val name = position.san(move)
        val right = position.san(expected)
        // The right move at the wrong time is a matter of move order.
        val comesLater = (path.size + 2 until line.size step 2).any { line[it] == move }
        note = if (comesLater) "$name comes later. First play $right." else "$name isn't your move here. Play $right."
        phase = Phase.Correcting(expected, move)
    }

    private companion object {
        const val REPEATS = 2
    }
}

@Composable
fun TrainingView(model: AppModel, session: TrainingSession, onPlayOn: () -> Unit, onClose: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    BackHandler(onBack = onClose)
    LaunchedEffect(session, session.phase) {
        session.advance()
        session.explain()
    }
    LaunchedEffect(session.right) { if (session.right > 0) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    LaunchedEffect(session.wrong) { if (session.wrong > 0) haptics.performHapticFeedback(HapticFeedbackType.Reject) }

    val isFinished = session.phase == TrainingSession.Phase.Finished
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        CloseBar(if (isFinished) "" else session.side.label, onClose)
        if (!isFinished) Drill(model, session)
        else DoneView(summary(session), onClose) { PlainButton("Play on from here", Modifier.fillMaxWidth(), onClick = onPlayOn) }
    }
}

@Composable
private fun Drill(model: AppModel, session: TrainingSession) {
    val path = session.path
    val phase = session.phase
    val correction = (phase as? TrainingSession.Phase.Correcting)?.move
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                remember(path, model.book) { model.book.name(path)?.name } ?: "Starting position", Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MoveStrip(path, path.size)
        }
        BoardView(
            remember(path) { path.position }, session.side, Modifier.padding(horizontal = 8.dp), path.lastOrNull(),
            arrows = correction?.let { listOf(Arrow(it, Palette.win)) }.orEmpty(), hint = session.hint,
            onMove = if (phase == TrainingSession.Phase.Asking || correction != null) session::play else null)
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                session.note ?: if (phase == TrainingSession.Phase.Asking) "Your move" else "",
                Modifier.weight(1f), if (correction != null) Palette.loss else Color.White, style = MaterialTheme.typography.titleMedium)
            if (phase == TrainingSession.Phase.Asking) PlainButton("Hint", enabled = session.hint == null, onClick = session::showHint)
        }
        session.reason?.let { Text(it, Modifier.padding(horizontal = 16.dp), Palette.dim) }
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Progress(session.finished.size, session.lines.size)
            Row {
                Text("${session.finished.size} of ${counted(session.lines.size, "line")}", Modifier.weight(1f), Palette.dim)
                if (session.wrong > 0) Text("${session.wrong} missed", color = Palette.loss)
            }
        }
    }
}

private fun summary(session: TrainingSession): String {
    val lines = counted(session.lines.size, "line")
    return if (session.wrong == 0) "You played $lines without a mistake."
    else "$lines finished, ${counted(session.wrong, "move")} missed on the way."
}
