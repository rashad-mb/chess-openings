package com.rashadmb.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Slip
import com.rashadmb.chess.core.Square
import com.rashadmb.chess.core.Verdict
import kotlinx.coroutines.delay

/**
 * A board with an evaluation bar, which takes the space that everything else in the column leaves. [score] is the
 * evaluation in centipawns for White.
 */
@Composable
fun ColumnScope.EvaluatedBoard(
    score: Int?,
    position: Position,
    side: Side,
    lastMove: Move?,
    arrows: List<Arrow> = emptyList(),
    routes: List<RouteArrow> = emptyList(),
    hint: Square? = null,
    good: Int = 0,
    bad: Int = 0,
    onMove: ((Move) -> Unit)? = null,
) = BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), Alignment.TopCenter) {
    // Next to the board: 8 on both sides, the bar and the gap.
    val size = min(maxWidth - 32.dp, maxHeight)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EvaluationBar(Verdict.winChance(score ?: 0), side, Modifier.size(10.dp, size))
        BoardView(position, side, Modifier.size(size), lastMove, arrows, routes, hint, good, bad, onMove)
    }
}

/** A slip on the board, with the engine's lines to play out. It starts with the player's move, just played. */
class LinePlayer(val slip: Slip) {
    var line by mutableStateOf(slip.played)
        private set
    private var step by mutableIntStateOf(1)

    /** Goes up whenever a line starts to play. */
    var run by mutableIntStateOf(0)
        private set

    val moves get() = line.line.take(SHOWN)
    val position get() = moves.take(step).fold(slip.position, Position::after)
    val lastMove get() = moves.getOrNull(step - 1) ?: slip.path.lastOrNull()

    /** Index of the move on the board. */
    val current get() = step - 1

    /** The evaluation of the line, in centipawns for White. */
    val score get() = if (slip.position.turn == Side.WHITE) line.score else -line.score

    fun show(line: ScoredMove) {
        this.line = line
        step = 0
        run++
    }

    /** Plays the line, slowly enough to follow. */
    suspend fun play() {
        if (run == 0) return
        while (step < moves.size) {
            delay(if (step == 0) 400 else 900)
            step++
        }
    }

    companion object {
        /** How many moves of a line fit in a row. */
        const val SHOWN = 6
    }
}

/** What was wrong with a move, and the engine's lines. Tapping one plays it on the board. */
@Composable
fun SlipPanel(player: LinePlayer, title: String, color: Color, note: String?) {
    val slip = player.slip
    LaunchedEffect(player, player.run) { player.play() }
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        Text(title, color = color, style = MaterialTheme.typography.titleMedium)
        if (note != null) Text(note, color = Palette.dim, style = MaterialTheme.typography.bodyMedium)
        Column(Modifier.clip(RoundedCornerShape(14.dp)).background(Palette.card)) {
            for (line in slip.best + slip.played) {
                val isShown = line == player.line
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (isShown) Palette.raised else Color.Transparent)
                        .clickable(onClickLabel = "Play this line") { player.show(line) }
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 12.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                ) {
                    if (line == slip.played) Icon(Icons.Filled.Cancel, "Your move", Modifier.size(18.dp), Palette.loss)
                    else Icon(Icons.Filled.CheckCircle, "Better", Modifier.size(18.dp), Palette.win)
                    Text(evaluation(line.score, slip.position.turn), Modifier.width(44.dp), style = MaterialTheme.typography.labelLarge)
                    MoveText(
                        slip.position, slip.path.size, remember(line) { line.line.take(LinePlayer.SHOWN) }, Modifier.weight(1f),
                        current = if (isShown) player.current else null, maxLines = 1)
                }
            }
        }
    }
}
