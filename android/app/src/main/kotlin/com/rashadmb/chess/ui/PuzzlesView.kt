package com.rashadmb.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.position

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
        Column(Modifier.fillMaxSize().padding(16.dp, 8.dp, 16.dp, 16.dp), Arrangement.spacedBy(16.dp)) {
            Card(model, "Answer the move", puzzles.firstOrNull()?.path, side, "Ready when your moves are checked", Modifier.weight(1f)) {
                nav.puzzles = PuzzleSession(model, side)
            }
            Card(model, "Play on", starts.values.maxByOrNull { it.size }?.first(), side, "Needs a few more games", Modifier.weight(1f)) {
                nav.playOn = PlayOnSession(model, side, starts, isFrequent = true)
            }
        }
    }
}

/** A kind of practice, in the place that its first position belongs to. */
@Composable
private fun Card(model: AppModel, title: String, path: List<Move>?, side: Side, waiting: String, modifier: Modifier, onStart: () -> Unit) = Box(
    modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Palette.card).clickable(path != null, onClickLabel = "Start", onClick = onStart)
) {
    val place = model.places?.of(remember(path, model.book) { path?.let { model.book.name(it)?.family } }.orEmpty())
    if (place != null) Scene(place, 0.6, Modifier.fillMaxSize(), isDark = path == null)
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Palette.night.copy(alpha = 0.55f), Palette.night.copy(alpha = 0.1f)))))
    if (path != null) BoardView(
        remember(path) { path.position }, side, Modifier.align(Alignment.CenterEnd).padding(16.dp).fillMaxHeight(0.72f), path.lastOrNull())
    Sign(title, Modifier.align(Alignment.TopStart).padding(16.dp), 18.sp)
    Box(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
        if (path == null) Text(waiting) else ProminentButton("Start", onClick = onStart)
    }
}
