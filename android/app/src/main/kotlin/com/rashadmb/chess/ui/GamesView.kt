package com.rashadmb.chess.ui

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Explanation
import com.rashadmb.chess.core.GameReview
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.position
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private enum class GamesFilter(val label: String) { ALL("All"), MISTAKES("Mistakes"), CLEAN("Clean") }

/** The latest games and how their openings went. */
@Composable
fun GamesView(model: AppModel, nav: Navigator) {
    var filter by rememberSaveable { mutableStateOf(GamesFilter.ALL) }
    Column(Modifier.fillMaxSize()) {
        MainBar(model) { Text("Games", style = MaterialTheme.typography.titleMedium) }
        if (model.gameCount == 0) {
            NoGames(model)
            return
        }
        Segments(GamesFilter.entries.map { it to it.label }, filter, Modifier.padding(16.dp, 4.dp), fill = true) { filter = it }
        val shown = model.reviews.filter {
            filter == GamesFilter.ALL || (it.slip == null) == (filter == GamesFilter.CLEAN)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp)) {
            model.syncError?.let { header(it) }
            if (model.unreviewed > 0) {
                header("Checking ${counted(model.unreviewed, "more game")}", busy = true)
            } else if (shown.isEmpty()) {
                header(if (filter == GamesFilter.CLEAN) "No clean openings lately" else "No mistakes in your latest openings")
            }
            card(shown, { nav.open(Screen.Review(ReviewState(it))) }) { ReviewRow(it, model.repeats(it)) }
        }
    }
}

/** Who stands better: White's share is light. The player's color is at the bottom, like on the board. */
@Composable
private fun EvaluationBar(whiteChance: Double, side: Side, modifier: Modifier) {
    val share by animateFloatAsState((whiteChance / 100).toFloat().coerceIn(0.02f, 0.98f), label = "evaluation")
    val white = Color(0xFFF1F3F1)
    val black = Color(0xFF55595A)
    Column(modifier.clip(RoundedCornerShape(3.dp)).clearAndSetSemantics {
        contentDescription = "White has a ${whiteChance.roundToInt()}% winning chance"
    }) {
        Box(Modifier.fillMaxWidth().weight(if (side == Side.WHITE) 1 - share else share).background(if (side == Side.WHITE) black else white))
        Box(Modifier.fillMaxWidth().weight(if (side == Side.WHITE) share else 1 - share).background(if (side == Side.WHITE) white else black))
    }
}

/** Marks a mistake that wasn't the first of its kind. */
@Composable
private fun RepeatMark(count: Int) = Row(
    Modifier.background(Color(0xFF4A2422), CircleShape).padding(9.dp, 3.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically
) {
    val color = Color(0xFFFFB3AD)
    Icon(Icons.Outlined.Replay, null, Modifier.size(14.dp), color)
    Text("Played $count times", style = MaterialTheme.typography.labelMedium, color = color)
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
            arrows = listOfNotNull(slip?.let { Arrow(it.move, Palette.loss) }))
    }
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
        Text(
            slip?.position?.san(slip.move) ?: "Clean opening", color = if (slip == null) Palette.win else Palette.loss,
            style = MaterialTheme.typography.titleMedium)
        Text(review.opening, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val result = when (review.game.outcome) {
            Outcome.WIN -> "Won"
            Outcome.LOSS -> "Lost"
            Outcome.DRAW -> "Drew"
        }
        Text(
            "$result against ${review.game.opponent}", style = MaterialTheme.typography.bodyMedium, color = Palette.dim,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (repeats > 1) RepeatMark(repeats)
    }
    Chevron()
}

/** An open game. */
class ReviewState(val review: GameReview) {
    /** How many moves are on the board. It starts after the mistake. */
    var ply by mutableIntStateOf(review.slip?.let { it.path.size + 1 } ?: review.end.size)
}

/** The opening of one game, move by move, with the first move that really hurt. */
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
            Text(
                if (slip == null) "No serious mistake" else "${slip.position.san(slip.move)} was the mistake",
                style = MaterialTheme.typography.titleLarge)
            val repeats = model.repeats(review)
            if (repeats > 1) RepeatMark(repeats)
            Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(6.dp)) {
                EvaluationBar(chance, review.side, Modifier.width(10.dp).fillMaxHeight())
                val isAtSlip = slip != null && state.ply == slip.path.size
                BoardView(
                    remember(path) { path.position }, review.side, Modifier.weight(1f), path.lastOrNull(),
                    arrows = if (isAtSlip) listOf(Arrow(slip!!.move, Palette.loss), Arrow(slip.verdict.best, Palette.win)) else emptyList())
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
