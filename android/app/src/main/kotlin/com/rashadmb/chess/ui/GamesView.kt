package com.rashadmb.chess.ui

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.key
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Explanation
import com.rashadmb.chess.core.GameReview
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Strictness
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.signName
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private enum class GamesFilter(val label: String) { ALL("All"), MISTAKES("Mistakes"), CLEAN("Clean") }

/** The latest games and how their openings went. */
@Composable
fun GamesView(model: AppModel, nav: Navigator) {
    var filter by rememberSaveable { mutableStateOf(GamesFilter.ALL) }
    var showsStrictness by rememberSaveable { mutableStateOf(false) }
    if (showsStrictness) StrictnessSheet(model) { showsStrictness = false }
    Column(Modifier.fillMaxSize()) {
        MainBar(model) { Text("Games", style = MaterialTheme.typography.titleMedium) }
        if (model.gameCount == 0) {
            NoGames(model)
            return
        }
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Segments(GamesFilter.entries.map { it to it.label }, filter, Modifier.weight(1f), fill = true) { filter = it }
            IconButton({ showsStrictness = true }) { Icon(Icons.Outlined.Tune, "Strictness", tint = Palette.brand) }
        }
        val shown = model.reviews.filter {
            filter == GamesFilter.ALL || (it.slip == null) == (filter == GamesFilter.CLEAN)
        }
        Column(Modifier.padding(16.dp, 8.dp, 16.dp, 16.dp), Arrangement.spacedBy(12.dp)) {
            val status = model.syncError ?: when {
                model.unreviewed > 0 -> "Checking ${counted(model.unreviewed, "more game")}"
                shown.isEmpty() -> if (filter == GamesFilter.CLEAN) "No clean openings lately" else "No mistakes in your latest openings"
                else -> null
            }
            if (status != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (model.syncError == null && model.unreviewed > 0) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(status, style = MaterialTheme.typography.titleSmall, color = Palette.dim)
            }
            Pages(shown, filter) { review ->
                Box(
                    Modifier.fillMaxSize().clickable { nav.open(Screen.Review(ReviewState(review))) }.padding(horizontal = 16.dp), Alignment.CenterStart
                ) { ReviewRow(review, model.repeats(review)) }
            }
        }
    }
}

/** As many games as fit on the screen, and buttons to the others. A new [key] starts again with the latest. */
@Composable
private fun ColumnScope.Pages(games: List<GameReview>, key: Any, row: @Composable (GameReview) -> Unit) = BoxWithConstraints(Modifier.weight(1f)) {
    var first by rememberSaveable(key) { mutableIntStateOf(0) }
    val least = 108.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    val all = maxOf(1, (maxHeight / least).toInt())
    val hasPages = games.size > all
    val count = if (hasPages) maxOf(1, ((maxHeight - 64.dp) / least).toInt()) else all
    val start = first.coerceAtMost(maxOf(0, games.size - 1)) / count * count
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
        val shown = games.drop(start).take(count)
        // The rows keep their height on a last page with fewer games.
        Column(Modifier.weight(1f)) {
            shown.forEachIndexed { index, game ->
                val top = if (index == 0) 20.dp else 0.dp
                val bottom = if (index == shown.lastIndex) 20.dp else 0.dp
                key(game.game.url) {
                    Box(Modifier.weight(1f).heightIn(max = 124.dp).clip(RoundedCornerShape(top, top, bottom, bottom)).background(Palette.card)) {
                        row(game)
                        if (index < shown.lastIndex) HorizontalDivider(Modifier.align(Alignment.BottomCenter).padding(start = 16.dp))
                    }
                }
            }
            if (shown.size < count) Spacer(Modifier.weight((count - shown.size).toFloat()))
        }
        if (hasPages) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PlainButton("Newer", Modifier.weight(1f), start > 0) { first = maxOf(0, start - count) }
            PlainButton("Older", Modifier.weight(1f), start + count < games.size) { first = start + count }
        }
    }
}

/** Sets what counts as a clean opening. The list behind it follows at once. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StrictnessSheet(model: AppModel, onClose: () -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.card) {
        val strictness = model.strictness
        Column(Modifier.padding(24.dp, 0.dp, 24.dp, 24.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Strictness", style = MaterialTheme.typography.titleLarge)
                Text(strictness.label, style = MaterialTheme.typography.titleMedium, color = Palette.brand)
            }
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
            Text(strictness.explanation, Modifier.fillMaxWidth(), color = Palette.dim)
            if (model.reviews.isNotEmpty()) {
                val clean = model.reviews.count { it.slip == null }
                val verb = if (clean == 1) "is" else "are"
                Text(
                    "$clean of your latest ${counted(model.reviews.size, "opening")} $verb clean.",
                    style = MaterialTheme.typography.titleMedium)
            }
        }
    }

/** Marks a mistake that wasn't the first of its kind. */
@Composable
private fun RepeatMark(count: Int) = Row(
    Modifier.background(Color(0xFF5A2B3A), CircleShape).padding(9.dp, 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically
) {
    val color = Color(0xFFFFB3AD)
    Icon(Icons.Outlined.Replay, null, Modifier.size(14.dp), color)
    Text("Played $count×", style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1, softWrap = false)
}

@Composable
private fun ReviewRow(review: GameReview, repeats: Int) = Row(
    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
) {
    val slip = review.slip
    Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(5.dp)) {
        EvaluationBar(review.whiteChance, review.side, Modifier.width(7.dp).fillMaxHeight())
        BoardView(
            slip?.position ?: remember(review) { review.end.position }, review.side, Modifier.size(84.dp),
            arrows = listOfNotNull(slip?.let { Arrow(it.move, Palette.wrong) }))
    }
    Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
        Sign(signName(review.opening), size = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val color = if (slip == null) Palette.win else Palette.loss
            Icon(if (slip == null) Icons.Filled.CheckCircle else Icons.Filled.Cancel, null, Modifier.size(18.dp), color)
            Text(slip?.position?.san(slip.move) ?: "Clean opening", color = color, fontWeight = semibold)
            if (repeats > 1) RepeatMark(repeats)
        }
        val result = when (review.game.outcome) {
            Outcome.WIN -> "Won"
            Outcome.LOSS -> "Lost"
            Outcome.DRAW -> "Drew"
        }
        Text(
            "$result against ${review.game.opponent}", style = MaterialTheme.typography.bodyMedium, color = Palette.dim,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Chevron()
}

/** An open game. */
class ReviewState(val review: GameReview) {
    /** How many moves are on the board. It starts after the mistake. */
    var ply by mutableIntStateOf(review.slip?.let { it.path.size + 1 } ?: review.end.size)
}

/** The opening of one game, move by move, with the move that cost the most. */
@Composable
fun ReviewView(model: AppModel, nav: Navigator, state: ReviewState) {
    val review = state.review
    val slip = review.slip
    val path = review.end.take(state.ply)
    var chance by remember { mutableStateOf(review.whiteChance) }
    var reasons by remember { mutableStateOf<Explanation?>(null) }
    LaunchedEffect(state.ply) {
        delay(150) // Skip positions that are only passed through.
        model.whiteChance(path)?.let { chance = it }
    }
    LaunchedEffect(Unit) {
        if (slip != null) {
            val better = model.follow(slip.verdict.best, slip.position)
            reasons = Explanation(model.follow(slip.move, slip.position), better)
        }
    }
    Column(Modifier.fillMaxSize()) {
        BackBar(review.opening, nav::back)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp), Arrangement.spacedBy(14.dp)
        ) {
            Text(review.title, style = MaterialTheme.typography.titleLarge)
            val repeats = model.repeats(review)
            if (repeats > 1) RepeatMark(repeats)
            Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(6.dp)) {
                EvaluationBar(chance, review.side, Modifier.width(10.dp).fillMaxHeight())
                val isAtSlip = slip != null && state.ply == slip.path.size
                BoardView(
                    remember(path) { path.position }, review.side, Modifier.weight(1f), path.lastOrNull(),
                    arrows = if (isAtSlip) listOf(Arrow(slip!!.move, Palette.wrong), Arrow(slip.verdict.best, Palette.better)) else emptyList())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton({ state.ply-- }, enabled = state.ply > 0) { Icon(Icons.Outlined.ChevronLeft, "Back one move") }
                FilledTonalIconButton({ state.ply++ }, enabled = state.ply < review.end.size) {
                    Icon(Icons.Outlined.ChevronRight, "Forward one move")
                }
                Text(lastMove(path).ifEmpty { "Start" }, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                val browser = LocalUriHandler.current
                TextButton({ browser.openUri(review.game.url) }) { Text("chess.com", color = Palette.brand) }
            }
            if (slip != null) {
                val text = reasons
                if (text == null) {
                    Waiting("Working out the next moves")
                } else {
                    val note = model.playableNote(slip.move, slip.verdict.best, slip.position)
                    Reason(Icons.Filled.Cancel, Palette.loss, note ?: text.problem)
                    Reason(Icons.Filled.CheckCircle, Palette.win, text.solution)
                }
            }
        }
        if (slip != null) ProminentButton("Fix it", Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
            val puzzle = Puzzle(review.side, slip.path, slip.verdict.best, slip.move, model.repeats(review))
            nav.puzzles = PuzzleSession(model, review.side, listOf(puzzle))
        }
    }
}
