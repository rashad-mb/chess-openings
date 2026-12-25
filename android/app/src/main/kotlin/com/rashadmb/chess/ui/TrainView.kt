package com.rashadmb.chess.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.TrackChanges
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
import com.rashadmb.chess.core.Side

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainView(model: AppModel, nav: Navigator) {
    var side by rememberSaveable { mutableStateOf(Side.WHITE) }
    val repertoire = model.repertoire(side)
    Column(Modifier.fillMaxSize()) {
        CenterAlignedTopAppBar(
            title = { SidePicker(side) { side = it } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black))
        if (repertoire.isEmpty) {
            Empty(Icons.Outlined.TrackChanges, "No ${side.label} repertoire yet", "Add moves to your ${side.label} repertoire first.") {
                ProminentButton("Go to Repertoire") { nav.tab = Tab.REPERTOIRE }
            }
            return
        }
        val openings = remember(repertoire, model.book) { model.openings(side) }
        val all = Opening("All ${side.label} openings", openings.flatMap { it.lines })
        fun start(opening: Opening) {
            nav.training = TrainingSession(model, side, opening.lines)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp)) {
            card(listOf(all), ::start) { OpeningProgress(model, side, it) }
            header("Openings")
            card(openings, ::start) { OpeningProgress(model, side, it) }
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
            Text("$known of ${counted(total, "move")} known", style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
        }
        Icon(Icons.Filled.PlayArrow, "Train", tint = Palette.brand)
    }
}
