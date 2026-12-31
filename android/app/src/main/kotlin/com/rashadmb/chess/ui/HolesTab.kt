package com.rashadmb.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Hole
import com.rashadmb.chess.core.position

/** All mistakes that keep coming back, costliest first, and those that are gone. */
@Composable
fun HolesTab(model: AppModel, toBoard: () -> Unit) = Column(Modifier.fillMaxSize()) {
    var showsClosed by rememberSaveable { mutableStateOf(false) }
    TopRow(model) { Segments(listOf(false to "Open", true to "Closed"), showsClosed, Modifier.weight(1f)) { showsClosed = it } }
    if (model.gameCount == 0) {
        NoGames(model)
        return
    }
    val shown = model.holes.filter { it.isClosed == showsClosed }.take(12)
    if (shown.isEmpty()) {
        val text = if (showsClosed) "None closed yet" else if (model.isSearching) "Looking through your games" else "No mistake that keeps coming back"
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text(text, fontWeight = FontWeight.SemiBold, color = Palette.theme.dim) }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp, 4.dp, 14.dp, 14.dp)) {
        itemsIndexed(shown, { _, item -> item.id }) { index, hole ->
            val top = if (index == 0) 20.dp else 0.dp
            val bottom = if (index == shown.lastIndex) 20.dp else 0.dp
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(Palette.theme.panel)) {
                HoleRow(hole) {
                    model.train(hole)
                    toBoard()
                }
                if (index < shown.lastIndex) HorizontalDivider(color = Palette.theme.divider)
            }
        }
    }
}

/** The answer that the player keeps allowing, on the board after their move. */
@Composable
private fun HoleRow(hole: Hole, onClick: () -> Unit) {
    val theme = Palette.theme
    val spot = hole.spots[0]
    val position = remember(hole) { (spot.path + spot.move!!).position }
    Row(Modifier.fillMaxWidth().pressable(onClick = onClick).padding(14.dp, 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        BoardView(position, hole.side, Modifier.size(84.dp), arrows = listOf(Arrow(spot.answer!!, theme.bad)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Text(position.san(spot.answer), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (hole.isClosed) theme.good else theme.bad)
            Text(hole.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Dots(hole, 13, Modifier.padding(top = 6.dp))
        }
    }
}

/**
 * The player's real games that came near the hole, oldest first: red where they fell in, green where they stayed out, and
 * hollow for those still missing until it counts as closed. Up to [max].
 */
@Composable
fun Dots(hole: Hole, max: Int, modifier: Modifier = Modifier) {
    val theme = Palette.theme
    val missing = if (hole.isClosed) 0 else maxOf(0, hole.needed - hole.streak)
    val shown = hole.games.takeLast(maxOf(6, max - missing))
    Row(
        modifier.clearAndSetSemantics { contentDescription = "Fell in ${hole.fell} of ${hole.games.size} games. Closed after $missing more without it." },
        Arrangement.spacedBy(4.dp),
    ) {
        for (isIn in shown) Box(Modifier.size(10.dp).background(if (isIn) theme.bad else theme.good, CircleShape))
        repeat(missing) { Box(Modifier.size(10.dp).border(2.dp, theme.branch, CircleShape)) }
    }
}
