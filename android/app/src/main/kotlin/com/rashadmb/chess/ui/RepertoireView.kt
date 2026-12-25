package com.rashadmb.chess.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.Opening
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Repertoire
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position

@Composable
fun RepertoireView(model: AppModel, nav: Navigator) {
    var side by rememberSaveable { mutableStateOf(Side.WHITE) }
    val repertoire = model.repertoire(side)
    Column(Modifier.fillMaxSize()) {
        MainBar(model) { SidePicker(side) { side = it } }
        if (repertoire.isEmpty) {
            Empty(
                Icons.AutoMirrored.Outlined.MenuBook, "No ${side.label} repertoire yet",
                "Start from the moves you already play. Moves the engine calls bad are replaced.",
            ) {
                if (model.tree(side).games.isNotEmpty()) {
                    ProminentButton("Build from my games", enabled = model.unchecked == 0) { model.buildRepertoire(side) }
                    if (model.unchecked > 0) {
                        val verb = if (model.unchecked == 1) "is" else "are"
                        Text(
                            "Ready when ${counted(model.unchecked, "more move")} $verb checked",
                            style = MaterialTheme.typography.bodySmall, color = Palette.dim)
                    }
                }
                PlainButton("Choose moves myself") { nav.open(side, emptyList()) }
            }
            return
        }

        val tree = model.tree(side)
        val gaps = remember(repertoire, tree) { repertoire.gaps(tree, model.commonGames(side)).take(8) }
        val openings = remember(repertoire, model.book) { model.openings(side) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp)) {
            card(listOf(repertoire.count), { nav.open(side, emptyList()) }) { count ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(counted(count, "move"), Modifier.weight(1f))
                    Text("Browse and add", Modifier.padding(end = 4.dp), Palette.dim)
                    Chevron()
                }
            }
            extendCard(model, side)
            if (gaps.isNotEmpty()) {
                header("Replies you have no answer to")
                card(gaps, { nav.open(side, it.path) }) { gap ->
                    LineRow(
                        gap.path, side, title = lastMove(gap.path), subtitle = model.book.name(gap.path)?.name ?: "Opening",
                        detail = "${counted(gap.tally.total, "game")}, scoring ${gap.tally.percent}")
                }
            }
            for (opening in openings) {
                header(opening.name)
                card(opening.lines, { nav.open(side, it) }) { line ->
                    val joinsAnother = line.size < Repertoire.DEPTH - 1 && repertoire.answers(line.position.key).isNotEmpty()
                    LineRow(
                        line, side, title = variation(model, line, opening), subtitle = "Up to ${lastMove(line)}",
                        detail = if (joinsAnother) "Then joins another line" else "${counted(repertoire.answersIn(line).size, "move")} to know")
                }
            }
        }
    }
}

private fun variation(model: AppModel, line: List<Move>, opening: Opening): String {
    val name = model.book.name(line)?.name
    return if (name == null || name == opening.name) "Main line" else name.removePrefix(opening.name).trim(':', ' ')
}
