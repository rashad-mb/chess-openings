package com.rashadmb.chess.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Continuation
import com.rashadmb.chess.core.Explanation
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import kotlinx.coroutines.delay

private enum class ComparePage { OVERVIEW, PLAYED, BETTER }

/**
 * Shows a wrong and a right move on a board, plays out what follows each, and explains the difference. [path] led to
 * the [position]. [played] is the worse move, if there is one to compare. A [note] is shown instead of an explanation
 * of what is wrong, for moves that aren't actually bad.
 */
@Composable
fun CompareView(model: AppModel, position: Position, path: List<Move>, played: Move?, better: Move, note: String? = null) {
    val side = position.turn
    var page by remember { mutableStateOf(ComparePage.OVERVIEW) }
    /** How many moves of the shown continuation are on the board. */
    var step by remember { mutableIntStateOf(0) }
    /** Goes up to play the continuation again. */
    var run by remember { mutableIntStateOf(0) }
    var isAutomatic by remember { mutableStateOf(true) }
    var playedLine by remember { mutableStateOf<Continuation?>(null) }
    var betterLine by remember { mutableStateOf<Continuation?>(null) }
    val shown = when (page) {
        ComparePage.OVERVIEW -> null
        ComparePage.PLAYED -> playedLine
        ComparePage.BETTER -> betterLine
    }

    LaunchedEffect(Unit) {
        betterLine = model.follow(better, position)
        if (played != null) playedLine = model.follow(played, position)
    }
    // Plays the continuation from the start, slowly enough to follow.
    LaunchedEffect(shown, run, isAutomatic) {
        if (!isAutomatic) return@LaunchedEffect
        step = 0
        while (step < (shown?.moves?.size ?: 0)) {
            delay(if (step == 0) 500 else 1100)
            step++
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Segments(
            listOfNotNull(
                ComparePage.OVERVIEW to if (played == null) "Position" else "Compare",
                played?.let { ComparePage.PLAYED to "After ${position.san(it)}" },
                ComparePage.BETTER to "After ${position.san(better)}"),
            page, fill = true,
        ) {
            page = it
            step = 0
            isAutomatic = true
        }
        if (shown != null) {
            val count = step.coerceAtMost(shown.moves.size)
            BoardView(
                remember(shown, count) { shown.position(count) }, side,
                lastMove = if (count > 0) shown.moves[count - 1] else path.lastOrNull())
        } else {
            BoardView(
                position, side, lastMove = path.lastOrNull(),
                arrows = listOfNotNull(played?.let { Arrow(it, Palette.loss) }, Arrow(better, Palette.win)))
        }
        if (page != ComparePage.OVERVIEW) {
            if (shown == null) {
                Waiting("Working out the next moves")
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    fun go(target: Int) {
                        isAutomatic = false
                        step = target
                    }
                    FilledTonalIconButton({ go(step - 1) }, enabled = step > 0) { Icon(Icons.Outlined.ChevronLeft, "Back one move") }
                    FilledTonalIconButton({ go(step + 1) }, enabled = step < shown.moves.size) {
                        Icon(Icons.Outlined.ChevronRight, "Forward one move")
                    }
                    FilledTonalIconButton({ isAutomatic = true; run++ }) { Icon(Icons.Outlined.Replay, "Play again") }
                    if (step in 1..shown.moves.size) {
                        Text(
                            names(shown.start, shown.moves)[step - 1], Modifier.weight(1f), textAlign = TextAlign.End,
                            style = MaterialTheme.typography.titleLarge)
                    }
                }
                MoveText(shown.start, path.size, shown.moves, current = step - 1)
            }
        }

        val good = betterLine
        val bad = playedLine
        if (good != null && (played == null || note != null || bad != null)) {
            // Without a worse move there is only something good to say.
            val text = remember(good, bad) { Explanation(bad ?: good, good) }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (note != null) {
                    Reason(Icons.Filled.Info, Palette.dim, note)
                } else if (played != null) {
                    Reason(Icons.Filled.Cancel, Palette.loss, text.problem)
                }
                Reason(Icons.Filled.CheckCircle, Palette.win, text.solution)
            }
        } else if (page == ComparePage.OVERVIEW) {
            Waiting("Working out the next moves")
        }
    }
}

@Composable
private fun Reason(icon: ImageVector, color: Color, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Icon(icon, null, Modifier.padding(top = 2.dp).size(20.dp), color)
    Text(text, Modifier.weight(1f))
}

@Composable
fun Waiting(text: String) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    Text(text, color = Palette.dim)
}
