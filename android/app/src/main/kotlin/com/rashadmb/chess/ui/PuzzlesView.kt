package com.rashadmb.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.PlayOn
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.position

/** Practice apart from the opening steps: answers to moves the player often meets, and playing on. */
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
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black))
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 8.dp), Arrangement.spacedBy(16.dp)) {
            Card(
                "Answer the move",
                if (puzzles.isEmpty()) "Ready when your moves are checked" else "Find your reply to a move you often meet, and the ${Puzzle.MOVES - 1} good moves after it.",
                puzzles.firstOrNull()?.path, side) { nav.puzzles = PuzzleSession(model, side) }
            Card(
                "Play on",
                if (starts.isEmpty()) "Needs a few more games" else "Start from positions you often get, and find ${PlayOn.MOVES} good moves.",
                starts.values.maxByOrNull { it.size }?.first(), side) { nav.playOn = PlayOnSession(model, side, starts, isFrequent = true) }
        }
    }
}

@Composable
private fun Card(title: String, text: String, path: List<Move>?, side: Side, onStart: () -> Unit) = Column(
    Modifier.fillMaxWidth().background(Palette.card, RoundedCornerShape(24.dp)).padding(16.dp), Arrangement.spacedBy(16.dp)
) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (path != null) BoardView(remember(path) { path.position }, side, Modifier.width(116.dp), path.lastOrNull())
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(text, color = Palette.dim)
        }
    }
    ProminentButton("Start", Modifier.fillMaxWidth(), path != null, onStart)
}
