package com.rashadmb.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.signName

/** Practice apart from the openings: answers to moves the player often meets, and playing on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PuzzlesView(model: AppModel, nav: Navigator) {
    var side by rememberSaveable { mutableStateOf(Side.WHITE) }
    val puzzles = model.puzzles(side)
    val tree = model.tree(side)
    val starts = remember(tree, model.book, model.unchecked) { model.frequentStarts(side) }
    Column(Modifier.fillMaxSize()) {
        CenterAlignedTopAppBar(
            title = { SidePicker(side) { side = it } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.night))
        Column(Modifier.fillMaxSize().padding(16.dp, 8.dp, 16.dp, 16.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
            Card(model, "Answer the move", puzzles.firstOrNull()?.path, side, "Ready when your moves are checked", Modifier.weight(1f, fill = false)) {
                nav.puzzles = PuzzleSession(model, side)
            }
            Card(model, "Play on", starts.values.maxByOrNull { it.size }?.first(), side, "Needs a few more games", Modifier.weight(1f, fill = false)) {
                nav.playOn = PlayOnSession(model, side, starts, isFrequent = true)
            }
        }
    }
}

/** A kind of practice: its first position, next to the place that it belongs to. */
@Composable
private fun Card(model: AppModel, title: String, path: List<Move>?, side: Side, waiting: String, modifier: Modifier, onStart: () -> Unit) = Column(
    modifier.fillMaxWidth().pressable(path != null, "Start", onStart).clip(RoundedCornerShape(24.dp)).background(Palette.card).padding(16.dp),
    Arrangement.spacedBy(12.dp),
) {
    Text(title, fontFamily = signFont, style = MaterialTheme.typography.titleLarge)
    val opening = remember(path, model.book) { path?.let { model.book.name(it)?.family } }
    val place = model.places?.of(opening.orEmpty())
    BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), Alignment.Center) {
        // Two squares of one size, as large as the card allows.
        val size = minOf((maxWidth - 12.dp) / 2, maxHeight)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)), Alignment.BottomCenter) {
                if (place != null) Scene(place, 0.6, Modifier.fillMaxSize(), place.round, isDark = path == null)
                if (opening != null) Sign(signName(opening), Modifier.padding(8.dp), 13.sp)
            }
            BoardView(remember(path) { path.orEmpty().position }, side, Modifier.size(size), path?.lastOrNull())
        }
    }
    if (path == null) Text(waiting, color = Palette.dim) else ProminentButton("Start", Modifier.fillMaxWidth(), onClick = onStart)
}
