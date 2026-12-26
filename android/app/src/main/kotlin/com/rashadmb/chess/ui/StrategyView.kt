package com.rashadmb.chess.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Strategy

// The parts that show a plan (AppModel.strategy). No screen uses them at the moment.

/** The numbered arrows of a plan, for BoardView. */
fun Strategy.arrows(reader: Side) = ideas.mapIndexed { i, idea -> RouteArrow(idea.route, i + 1, if (side == reader) Palette.plan else Palette.threat) }

/** Under the board: what the arrows are for. Without [theirs], there is nothing to switch to. */
@Composable
fun StrategyPanel(own: Strategy, theirs: Strategy?, showsTheirs: Boolean, position: Position, onSelect: (Boolean) -> Unit) {
    val shown = if (showsTheirs && theirs != null) theirs else own
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        if (theirs != null) Segments(listOf(false to "Your plan", true to "Their plan"), showsTheirs, Modifier.fillMaxWidth(), fill = true, onSelect = onSelect)
        Text(remember(shown, position) { shown.title(position.king(shown.side.other)) }, style = MaterialTheme.typography.titleMedium)
        Text(remember(shown, position) { shown.text(position, own.side) }, color = Palette.dim)
    }
}
