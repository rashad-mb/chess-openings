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
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.RepertoireMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Square
import com.rashadmb.chess.core.position
import kotlinx.coroutines.delay

/** Drills some repertoire lines until every move in them has been right once. Unknown moves come first. */
class TrainingSession(private val model: AppModel, val side: Side, private val lines: List<List<Move>>) {
    sealed interface Phase {
        data object Playing : Phase
        data object Asking : Phase

        /** The answer was wrong; the right move is shown and has to be played. */
        data class Correcting(val move: Move) : Phase
        data object Finished : Phase
    }

    /** How many different moves the lines ask for. */
    val total = model.progress(side, lines).second
    var phase by mutableStateOf<Phase>(Phase.Playing)
        private set
    var path by mutableStateOf(emptyList<Move>())
        private set
    var note by mutableStateOf<String?>(null)
        private set

    /** The square of the piece to move, once the player asked for help. */
    var hint by mutableStateOf<Square?>(null)
        private set
    var right by mutableIntStateOf(0)
        private set
    var wrong by mutableIntStateOf(0)
        private set
    var done by mutableStateOf(emptySet<String>())
        private set

    private var line = emptyList<Move>()

    val position get() = path.position

    private fun answer(move: Move, position: Position): RepertoireMove? =
        model.repertoire(side).answers(position.key).firstOrNull { it.move == move }

    /** Plays moves by itself up to the next question, and goes on to the next line at the end of one. */
    suspend fun advance() {
        while (phase == Phase.Playing) {
            if (line.isEmpty()) {
                val next = model.repertoire(side).nextLine(lines, done)
                if (next == null) {
                    phase = Phase.Finished
                    return
                }
                line = next
                path = emptyList()
            }
            val next = line.getOrNull(path.size)
            if (next == null) {
                delay(900)
                line = emptyList()
                continue
            }
            val item = answer(next, position)
            if (item != null && item.id !in done) {
                hint = null
                phase = Phase.Asking
                return
            }
            delay(450)
            path = path + next
            note = null
        }
    }

    fun showHint() {
        if (phase == Phase.Asking) hint = line[path.size].from
    }

    fun play(move: Move) {
        val position = position
        val now = phase
        when (now) {
            is Phase.Correcting -> if (move != now.move) return
            Phase.Asking -> {
                val expected = line[path.size]
                val item = answer(move, position)
                if (item == null) {
                    model.review(expected, position, side, correct = false)
                    wrong++
                    note = "${position.san(move)} isn't your move here. Play ${position.san(expected)}."
                    phase = Phase.Correcting(expected)
                    return
                }
                // With a hint the move is done for now, but it doesn't count as known.
                if (hint == null) {
                    model.review(move, position, side, correct = true)
                    right++
                }
                done = done + item.id
                if (move != expected) {
                    note = "${position.san(move)} is in your repertoire too. Now play your other move."
                    return
                }
            }
            Phase.Playing, Phase.Finished -> return
        }
        note = null
        hint = null
        path = path + move
        phase = Phase.Playing
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainingView(model: AppModel, session: TrainingSession, onClose: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    BackHandler(onBack = onClose)
    LaunchedEffect(session, session.phase) { session.advance() }
    LaunchedEffect(session.right) { if (session.right > 0) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    LaunchedEffect(session.wrong) { if (session.wrong > 0) haptics.performHapticFeedback(HapticFeedbackType.Reject) }

    val isFinished = session.phase == TrainingSession.Phase.Finished
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        CenterAlignedTopAppBar(
            title = { if (!isFinished) Text(session.side.label, style = MaterialTheme.typography.titleMedium) },
            navigationIcon = { IconButton(onClose) { Icon(Icons.Outlined.Close, "Close") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black))
        if (isFinished) Summary(session, onClose) else Drill(model, session)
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
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Progress(session.done.size, session.total)
            Row {
                Text("${session.done.size} of ${counted(session.total, "move")}", Modifier.weight(1f), Palette.dim)
                if (session.wrong > 0) Text("${session.wrong} missed", color = Palette.loss)
            }
        }
    }
}

@Composable
private fun Summary(session: TrainingSession, onClose: () -> Unit) = Column(
    Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally
) {
    Spacer(Modifier.weight(1f))
    Icon(Icons.Filled.CheckCircle, null, Modifier.size(64.dp), Palette.brand)
    Text("Done", style = MaterialTheme.typography.headlineMedium)
    val moves = counted(session.total, "move")
    Text(
        if (session.wrong == 0) "You played all $moves." else "$moves played, ${session.wrong} missed on the way.",
        color = Palette.dim, textAlign = TextAlign.Center)
    Spacer(Modifier.weight(1f))
    ProminentButton("Finish", Modifier.fillMaxWidth(), onClick = onClose)
}
