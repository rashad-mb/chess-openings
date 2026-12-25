package com.rashadmb.chess.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.FirstPage
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Tally
import com.rashadmb.chess.core.position
import kotlinx.coroutines.delay

/** A place in the tree. */
class ExplorerState(val side: Side, start: List<Move>) {
    var line by mutableStateOf(start)
        private set

    /** How many moves of [line] are on the board. The rest can be stepped through again. */
    var ply by mutableIntStateOf(start.size)
    val path get() = line.take(ply)

    fun play(move: Move) {
        if (line.getOrNull(ply) != move) line = path + move
        ply++
    }
}

@Composable
fun TreeView(model: AppModel, nav: Navigator) {
    val states = remember { Side.entries.associateWith { ExplorerState(it, emptyList()) } }
    var side by remember { mutableStateOf(Side.WHITE) }
    Column {
        MainBar(model) { SidePicker(side) { side = it } }
        Explorer(model, nav, states.getValue(side))
    }
}

private class MoveRow(val move: Move, val tally: Tally?, val score: Int?)

/** A board with the moves from the player's games, their repertoire and the engine. */
@Composable
fun Explorer(model: AppModel, nav: Navigator, state: ExplorerState) {
    val side = state.side
    val path = state.path
    val position = remember(path) { path.position }
    val repertoire = model.repertoire(side)
    var engine by remember(position) { mutableStateOf(emptyList<ScoredMove>()) }
    var removal by remember(position) { mutableStateOf<Pair<Move, Int>?>(null) }
    LaunchedEffect(position) {
        delay(200) // Skip positions that are only passed through.
        engine = model.suggest(position)
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
            Text(
                remember(path, model.book) { model.book.name(path)?.name } ?: "Starting position", Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (state.line.isEmpty()) {
                Box(Modifier.height(32.dp).padding(horizontal = 16.dp), Alignment.CenterStart) {
                    Text("Play a move or pick one below", color = Palette.dim)
                }
            } else {
                MoveStrip(state.line, state.ply) { state.ply = it }
            }
        }
        BoardView(position, side, Modifier.padding(horizontal = 24.dp), path.lastOrNull(), onMove = state::play)
        Row(
            Modifier.fillMaxWidth().padding(16.dp, 8.dp).heightIn(min = 48.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
        ) {
            FilledTonalIconButton({ state.ply = 0 }, enabled = state.ply > 0) { Icon(Icons.Outlined.FirstPage, "Start") }
            FilledTonalIconButton({ state.ply-- }, enabled = state.ply > 0) { Icon(Icons.Outlined.ChevronLeft, "Back one move") }
            FilledTonalIconButton({ state.ply++ }, enabled = state.ply < state.line.size) { Icon(Icons.Outlined.ChevronRight, "Forward one move") }
            FilledTonalIconButton({ nav.playOn = PlayOnSession(model, side, mapOf("" to listOf(path))) }, enabled = state.ply > 0) {
                Icon(Icons.Filled.PlayArrow, "Play on from here")
            }
            Spacer(Modifier.weight(1f))
            if (!repertoire.covers(path)) ProminentButton("Add line") { model.add(path, side) }
        }

        val branches = model.tree(side)[position.key]?.branches.orEmpty()
        val others = (repertoire.moves(position.key).map { it.move } + engine.map { it.move }).distinct()
            .filter { move -> branches.none { it.move == move } }
        val rows = (branches.map { it.move to it.tally } + others.map { it to null }).map { (move, tally) ->
            MoveRow(move, tally, engine.firstOrNull { it.move == move }?.score ?: model.score(move, position))
        }
        if (rows.isEmpty() && remember(position) { position.legalMoves().isEmpty() }) {
            Text("Game over", Modifier.fillMaxWidth().padding(24.dp), Palette.dim, textAlign = TextAlign.Center)
        }
        LazyColumn(Modifier.weight(1f)) {
            items(rows, key = { it.move.raw }) { row ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MoveLabel(row, position, Modifier.weight(1f).clickable { state.play(row.move) }.padding(start = 16.dp))
                    if (position.turn == side) {
                        val isSaved = repertoire.contains(row.move, position.key)
                        IconButton({
                            val count = if (isSaved) repertoire.count - repertoire.removing(row.move, position).count else 0
                            when {
                                !isSaved -> model.add(path + row.move, side)
                                count > 1 -> removal = row.move to count
                                else -> model.remove(row.move, position, side)
                            }
                        }) {
                            Icon(
                                if (isSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                                if (isSaved) "Remove from repertoire" else "Add to repertoire", tint = Palette.brand)
                        }
                    } else {
                        val isAnswered = remember(repertoire, position, row.move) {
                            repertoire.answers(position.after(row.move).key).isNotEmpty()
                        }
                        Box(Modifier.size(48.dp), Alignment.Center) {
                            if (isAnswered) {
                                Icon(Icons.Outlined.Check, "Answered in your repertoire", tint = Palette.brand)
                            } else {
                                Icon(Icons.Outlined.RadioButtonUnchecked, "No answer in your repertoire", Modifier.size(18.dp), Palette.faint)
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(start = 16.dp))
            }
        }
    }

    removal?.let { (move, count) ->
        AlertDialog(
            onDismissRequest = { removal = null },
            confirmButton = {
                TextButton({
                    removal = null
                    model.remove(move, position, side)
                }) { Text("Remove ${counted(count, "move")}", color = Palette.loss) }
            },
            dismissButton = { TextButton({ removal = null }) { Text("Cancel") } },
            title = { Text("Remove this move?") },
            text = { Text("Everything that follows it goes too.") })
    }
}

@Composable
private fun MoveLabel(row: MoveRow, position: Position, modifier: Modifier) = Row(
    modifier.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically
) {
    val name = remember(position, row.move) { position.san(row.move) }
    Text(name, Modifier.width(62.dp), fontWeight = semibold, maxLines = 1)
    if (row.tally != null) {
        Text("${row.tally.total}", Modifier.width(40.dp), Palette.dim, textAlign = TextAlign.End, maxLines = 1)
        ResultBar(row.tally, Modifier.weight(1f))
        Text(row.tally.percent, Modifier.width(46.dp), textAlign = TextAlign.End, maxLines = 1)
    } else {
        Text("Not in your games", Modifier.weight(1f), Palette.dim, maxLines = 1)
    }
    Text(row.score?.let { evaluation(it, position.turn) }.orEmpty(), Modifier.width(44.dp), Palette.dim, textAlign = TextAlign.End, maxLines = 1)
}
