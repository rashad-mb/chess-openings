package com.rashadmb.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.GameReview
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.Strictness
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.pretty
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private enum class GamesFilter(val label: String) { ALL("All"), MISTAKES("Went wrong"), CLEAN("Clean") }

/** The latest games and how their openings went. A tap takes the game to the board. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamesTab(model: AppModel, onBack: () -> Unit, toBoard: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf(GamesFilter.ALL) }
    var showsStrictness by rememberSaveable { mutableStateOf(false) }
    if (showsStrictness) StrictnessSheet(model) { showsStrictness = false }
    Column(Modifier.fillMaxSize()) {
        TopRow(model, onBack) {
            Segments(GamesFilter.entries.map { it to it.label }, filter, Modifier.weight(1f)) { filter = it }
            IconButton({ showsStrictness = true }) { Icon(Icons.Outlined.Tune, "Strictness", tint = Palette.theme.accent) }
        }
        if (model.gameCount == 0) {
            NoGames(model)
            return
        }
        val shown = model.reviews.filter { filter == GamesFilter.ALL || it.isChecked && (it.slip == null) == (filter == GamesFilter.CLEAN) }
        // Only for those who pulled: the first download takes a while and would cover the list.
        var isPulled by remember { mutableStateOf(false) }
        LaunchedEffect(model.isSyncing) { if (!model.isSyncing) isPulled = false }
        PullToRefreshBox(isPulled && model.isSyncing, { isPulled = true; model.sync() }, Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp, 4.dp, 14.dp, 14.dp)) {
                itemsIndexed(shown, { _, item -> item.game.url }) { index, item ->
                    val top = if (index == 0) 20.dp else 0.dp
                    val bottom = if (index == shown.lastIndex) 20.dp else 0.dp
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(Palette.theme.panel)) {
                        GameRow(item, model.repeats(item)) {
                            model.visit(item)
                            toBoard()
                        }
                        if (index < shown.lastIndex) HorizontalDivider(color = Palette.theme.divider)
                    }
                }
                item { Status(model, shown.isEmpty(), filter) }
            }
        }
    }
}

@Composable
private fun Status(model: AppModel, isEmpty: Boolean, filter: GamesFilter) {
    // In the list of all games, every game says so itself.
    val isChecking = model.syncError == null && model.unreviewed > 0 && filter != GamesFilter.ALL
    val text = model.syncError ?: when {
        isChecking -> "Checking the openings"
        !isEmpty -> return
        filter == GamesFilter.CLEAN -> "No clean openings lately"
        else -> "No mistakes in your latest openings"
    }
    Row(Modifier.fillMaxWidth().padding(16.dp, 20.dp), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (isChecking) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.titleSmall, color = Palette.theme.dim)
    }
}

@Composable
private fun GameRow(review: GameReview, repeats: Int, onClick: () -> Unit) {
    val theme = Palette.theme
    val slip = review.slip
    val position = remember(review) { review.path.position }
    Row(
        Modifier.fillMaxWidth().pressable(enabled = review.isChecked, onClick = onClick).padding(14.dp, 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically
    ) {
        Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(5.dp)) {
            EvaluationBar(review.whiteChance, review.side, Modifier.width(7.dp).fillMaxHeight())
            BoardView(position, review.side, Modifier.size(84.dp), arrows = listOfNotNull(slip?.let { Arrow(it.move, theme.bad) }))
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (!review.isChecked) "Not checked yet" else slip?.let { position.pretty(it.move) } ?: "Clean opening", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    color = if (!review.isChecked) theme.dim else if (slip == null) theme.good else theme.bad)
                if (repeats > 1) Text(
                    "Same mistake $repeats×", Modifier.background(theme.mark, RoundedCornerShape(10.dp)).padding(9.dp, 2.dp),
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = theme.bad, maxLines = 1)
            }
            Text(review.opening, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val result = when (review.game.outcome) {
                Outcome.WIN -> "Won"
                Outcome.LOSS -> "Lost"
                Outcome.DRAW -> "Drew"
            }
            Text("$result, ${day(review.game.date)}", fontSize = 15.sp, color = theme.dim, maxLines = 1)
        }
    }
}

/** "30 December", with the year when it's another one. */
fun day(seconds: Long): String {
    val date = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()
    return DateTimeFormatter.ofPattern(if (date.year == LocalDate.now().year) "d MMMM" else "d MMMM yyyy", Locale.ENGLISH).format(date)
}

/** "Today, 20:13", or the day. */
fun moment(seconds: Long): String {
    val time = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault())
    return if (time.toLocalDate() == LocalDate.now()) "Today, ${DateTimeFormatter.ofPattern("HH:mm").format(time)}" else day(seconds)
}

/** Sets what counts as a mistake. The list behind it follows at once. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StrictnessSheet(model: AppModel, onClose: () -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.theme.panel) {
        val strictness = model.strictness
        Column(Modifier.padding(24.dp, 0.dp, 24.dp, 24.dp), Arrangement.spacedBy(12.dp)) {
            Text("Strictness", style = MaterialTheme.typography.titleLarge)
            Slider(
                strictness.ordinal.toFloat(),
                {
                    val new = Strictness.entries[it.roundToInt()]
                    // The slider also reports values that haven't changed.
                    if (new != model.strictness) model.judge(new)
                },
                Modifier.semantics {
                    contentDescription = "Strictness"
                    stateDescription = strictness.label
                },
                valueRange = 0f..Strictness.entries.lastIndex.toFloat(), steps = Strictness.entries.size - 2)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                for (end in listOf(Strictness.entries.first(), Strictness.entries.last())) Text(
                    end.label, style = MaterialTheme.typography.labelLarge, color = if (end == strictness) Palette.theme.accent else Palette.theme.text)
            }
            Text(strictness.explanation, Modifier.fillMaxWidth(), color = Palette.theme.dim)
        }
    }
