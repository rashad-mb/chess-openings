package com.rashadmb.chess.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import com.rashadmb.chess.Opening
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.PlayOn
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainView(model: AppModel, nav: Navigator) {
    var side by rememberSaveable { mutableStateOf(Side.WHITE) }
    val repertoire = model.repertoire(side)
    val openings = remember(repertoire, model.book) { model.openings(side) }
    val puzzles = model.puzzles(side)
    val tree = model.tree(side)
    val starts = remember(repertoire, tree, model.book) { model.playOnStarts(side) }
    Column(Modifier.fillMaxSize()) {
        CenterAlignedTopAppBar(
            title = { SidePicker(side) { side = it } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp)) {
            card(listOf(starts), { if (it.isNotEmpty()) nav.playOn = PlayOnSession(model, side, it) }) { PlayOnCard(side, it) }
            item { Spacer(Modifier.height(16.dp)) }
            card(listOf(puzzles), { if (it.isNotEmpty()) nav.puzzles = PuzzleSession(model, side) }) { PuzzleCard(model, side, it) }
            if (openings.isEmpty()) {
                header("Openings")
                card(listOf("Add moves to your ${side.label} repertoire first"), { nav.tab = Tab.REPERTOIRE }) {
                    Text(it, color = Palette.brand)
                }
            } else {
                extendCard(model, side)
                header("Openings")
                val all = Opening("All ${side.label} openings", openings.flatMap { it.lines })
                card(listOf(all) + openings, { nav.training = TrainingSession(model, side, it.lines) }) { OpeningProgress(model, side, it) }
            }
        }
    }
}

@Composable
private fun PlayOnCard(side: Side, starts: Map<String, List<List<Move>>>) {
    val first = starts.values.maxByOrNull { it.size }?.first()
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (first != null) BoardView(remember(first) { first.position }, side, Modifier.width(84.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text("Play on", style = MaterialTheme.typography.titleMedium)
            Text(
                if (first == null) "Needs a few games or a repertoire" else "Find ${PlayOn.MOVES} good moves from where your lines end",
                style = MaterialTheme.typography.bodyMedium, color = if (first == null) Palette.dim else Color.White)
        }
        if (first != null) Icon(Icons.Filled.PlayArrow, "Play", tint = Palette.brand)
    }
}

@Composable
private fun PuzzleCard(model: AppModel, side: Side, puzzles: List<Puzzle>) {
    val solved = puzzles.count { (model.puzzleRecords[it.id]?.streak ?: 0) > 0 }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        val first = puzzles.firstOrNull()
        if (first != null) BoardView(remember(first.id) { first.position }, side, Modifier.width(84.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text("Puzzles", style = MaterialTheme.typography.titleMedium)
            Text("Find the best move in positions from your games", style = MaterialTheme.typography.bodyMedium)
            Text(
                if (first == null) "Looking for positions" else "$solved of ${puzzles.size} solved",
                style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
        }
        if (first != null) Icon(Icons.Filled.PlayArrow, "Solve", tint = Palette.brand)
    }
}

/** Offers to carry short lines on to move 12, and shows how far that is. */
fun LazyListScope.extendCard(model: AppModel, side: Side) {
    val extending = model.extending
    val short = model.repertoire(side).shortLines().size
    if (extending == null && short == 0) return
    item { Spacer(Modifier.height(16.dp)) }
    if (extending != null) {
        card(listOf(extending), {}) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Extending your ${it.side.label} lines to move 12")
                Progress(it.done, it.total)
            }
        }
    } else {
        card(listOf(short), { model.extendLines(side) }) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Extend ${counted(it, "line")} to move 12", style = MaterialTheme.typography.titleMedium, color = Palette.brand)
                Text(
                    "Also adds the other move orders your opponents use.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
            }
        }
    }
}

@Composable
private fun OpeningProgress(model: AppModel, side: Side, opening: Opening) {
    val (known, total) = remember(model.repertoire(side), opening) { model.progress(side, opening.lines) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            Text(opening.name, style = MaterialTheme.typography.titleMedium)
            Progress(known, total)
            Text("$known of ${counted(total, "move")} known, ${counted(opening.lines.size, "line")}", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
        }
        Icon(Icons.Filled.PlayArrow, "Train", tint = Palette.brand)
    }
}
