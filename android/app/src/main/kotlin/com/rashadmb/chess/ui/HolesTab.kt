package com.rashadmb.chess.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Hole
import com.rashadmb.chess.core.position
import java.util.Locale

/** All mistakes that keep coming back, costliest first, those that happened twice, and those that are gone. */
@Composable
fun HolesTab(model: AppModel, toBoard: () -> Unit) = Column(Modifier.fillMaxSize()) {
    var showsClosed by rememberSaveable { mutableStateOf(false) }
    TopRow(model) { Segments(listOf(false to "Open", true to "Closed"), showsClosed, Modifier.weight(1f)) { showsClosed = it } }
    if (model.gameCount == 0) {
        NoGames(model)
        return
    }
    val shown = model.holes.filter { it.isClosed == showsClosed }.take(12)
    val twice = if (showsClosed) emptyList() else model.twice.take(12)
    if (shown.isEmpty() && twice.isEmpty()) {
        val text = if (showsClosed) "None closed yet" else if (model.isSearching) "Looking through your games" else "No mistake that keeps coming back"
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Text(text, fontWeight = FontWeight.SemiBold, color = Palette.theme.dim) }
    } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(14.dp, 4.dp, 14.dp, 14.dp)) {
        fun rows(holes: List<Hole>) = itemsIndexed(holes, { _, item -> item.id }) { index, hole ->
            val top = if (index == 0) 20.dp else 0.dp
            val bottom = if (index == holes.lastIndex) 20.dp else 0.dp
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(Palette.theme.panel)) {
                HoleRow(hole) {
                    model.train(hole)
                    toBoard()
                }
                if (index < holes.lastIndex) HorizontalDivider(color = Palette.theme.divider)
            }
        }
        rows(shown)
        if (twice.isNotEmpty()) {
            item("twice") {
                Text(
                    "Happened twice so far", Modifier.padding(6.dp, if (shown.isEmpty()) 8.dp else 22.dp, 6.dp, 10.dp),
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.theme.dim)
            }
            rows(twice)
        }
    }
    if (model.isSearching) SearchProgress(model, Modifier.padding(20.dp, 10.dp, 20.dp, 12.dp))
}

/** How far the search through the games is. */
@Composable
fun SearchProgress(model: AppModel, modifier: Modifier = Modifier) {
    val theme = Palette.theme
    // The number of games is only known when all are in.
    val share = if (model.isSyncing || model.searchable == 0) 0f else model.searched.toFloat() / model.searchable
    val shown by animateFloatAsState(share, tween(300), label = "searched")
    Row(modifier.fillMaxWidth().height(18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(theme.raised)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(shown).clip(CircleShape).background(theme.accent))
        }
        Text(
            when {
                model.isSyncing -> model.syncStatus
                model.searched < model.searchable -> "%,d of %,d games".format(Locale.ENGLISH, model.searched, model.searchable)
                else -> "Checking what stood out"
            }, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = theme.dim, maxLines = 1)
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
            // Two games say too little about when it is gone.
            if (hole.isConfirmed) Dots(hole, 13, Modifier.padding(top = 6.dp), size = 8.dp, gap = 3.dp)
        }
    }
}

/**
 * The player's real games that came near the hole, oldest first: red where they fell in, green where they stayed out, and
 * hollow for those still missing until it counts as closed. Up to [max].
 */
@Composable
fun Dots(hole: Hole, max: Int, modifier: Modifier = Modifier, size: Dp = 10.dp, gap: Dp = 4.dp) {
    val theme = Palette.theme
    val missing = if (hole.isClosed) 0 else maxOf(0, hole.needed - hole.streak)
    val shown = hole.games.takeLast(maxOf(4, max - missing))
    Row(
        modifier.clearAndSetSemantics { contentDescription = "Fell in ${hole.fell} of ${hole.games.size} games. Closed after $missing more without it." },
        Arrangement.spacedBy(gap),
    ) {
        for (isIn in shown) Box(Modifier.size(size).background(if (isIn) theme.bad else theme.good, CircleShape))
        repeat(missing) { Box(Modifier.size(size).border(size / 5, theme.branch, CircleShape)) }
    }
}
