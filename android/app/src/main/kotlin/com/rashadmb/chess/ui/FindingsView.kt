package com.rashadmb.chess.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.TrendingDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.GameReview
import com.rashadmb.chess.core.Hesitation
import com.rashadmb.chess.core.MissedChance
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Verdict
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position
import java.util.Locale
import kotlin.math.roundToInt

/** Lists that Mistakes links to. */
enum class Finding(val title: String, val icon: ImageVector) {
    CHANCES("Missed chances", Icons.Outlined.TrackChanges),
    HESITATIONS("Where you hesitate", Icons.Outlined.HourglassEmpty),
    WEAK_OPENINGS("Weak openings", Icons.AutoMirrored.Outlined.TrendingDown);

    fun count(model: AppModel) = when (this) {
        CHANCES -> model.chances.size
        HESITATIONS -> model.hesitations.size
        WEAK_OPENINGS -> model.weakOpenings.size
    }
}

/** An open list. It starts with the color that has something to show. */
class FindingState(model: AppModel, val finding: Finding) {
    private val sides = when (finding) {
        Finding.CHANCES -> model.chances.map { it.side }
        Finding.HESITATIONS -> model.hesitations.map { it.side }
        Finding.WEAK_OPENINGS -> emptyList()
    }
    var side by mutableStateOf(if (Side.WHITE in sides || sides.isEmpty()) Side.WHITE else Side.BLACK)
}

@Composable
fun FindingRow(finding: Finding, count: Int) = Row(
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
) {
    Icon(finding.icon, null, tint = Palette.brand)
    Text(finding.title, Modifier.weight(1f))
    Text("$count", color = Palette.dim)
    Chevron()
}

@Composable
fun FindingView(model: AppModel, nav: Navigator, state: FindingState) = Column(Modifier.fillMaxSize()) {
    when (state.finding) {
        Finding.CHANCES -> Chances(model, nav, state)
        Finding.HESITATIONS -> Hesitations(model, nav, state)
        Finding.WEAK_OPENINGS -> {
            BackBar(state.finding.title, nav::back)
            Rows {
                header("Below 50%, most points lost first")
                card(model.weakOpenings, { nav.open(it.side, it.path) }) { OpeningRow(it) }
            }
        }
    }
}

@Composable
private fun Rows(modifier: Modifier = Modifier, content: LazyListScope.() -> Unit) =
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp), content = content)

/** A page about one position, with its main action at the bottom. */
@Composable
private fun Page(title: String, nav: Navigator, action: String?, onAction: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize()) {
        BackBar(title, nav::back)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp),
            Arrangement.spacedBy(16.dp), content = content)
        if (action != null) ProminentButton(action, Modifier.fillMaxWidth().padding(16.dp, 8.dp), onClick = onAction)
    }

@Composable
private fun Title(title: String, detail: String) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(detail, color = Palette.dim)
}

/** A list row with a small board on the left. */
@Composable
private fun BoardRow(board: @Composable (Modifier) -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        board(Modifier.width(84.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp), content = content)
        Chevron()
    }

@Composable
private fun Line(text: String, isDim: Boolean = false) = Text(
    text, color = if (isDim) Palette.dim else MaterialTheme.colorScheme.onSurface,
    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun GameLink(text: String, url: String) {
    val browser = LocalUriHandler.current
    TextButton({ browser.openUri(url) }) { Text(text, color = Palette.brand) }
}

private fun family(model: AppModel, path: List<Move>) = model.book.name(path)?.family ?: "Opening"

// Latest games

@Composable
fun ReviewRow(review: GameReview) {
    val slip = review.slip
    BoardRow({
        BoardView(
            slip?.position ?: remember(review) { review.end.position }, review.side, it,
            arrows = listOfNotNull(slip?.let { Arrow(it.move, Palette.loss) }))
    }) {
        if (slip != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(slip.position.san(slip.move), color = Palette.loss, style = MaterialTheme.typography.titleMedium)
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, "better:", Modifier.size(14.dp), Palette.dim)
                Text(slip.position.san(slip.verdict.best), color = Palette.win, style = MaterialTheme.typography.titleMedium)
            }
        } else {
            Text("Clean opening", color = Palette.win, style = MaterialTheme.typography.titleMedium)
        }
        Line(review.opening)
        val result = when (review.game.outcome) {
            Outcome.WIN -> "Won"
            Outcome.LOSS -> "Lost"
            Outcome.DRAW -> "Drew"
        }
        Line("$result against ${review.game.opponent}", isDim = true)
    }
}

@Composable
fun ReviewView(model: AppModel, nav: Navigator, review: GameReview) {
    val slip = review.slip
    Page(review.opening, nav, if (slip == null) null else "Practise this position", {
        if (slip != null) {
            val puzzle = Puzzle(review.side, slip.path, slip.verdict.best, slip.move, 1)
            nav.puzzles = PuzzleSession(model, review.side, listOf(puzzle))
        }
    }) {
        if (slip != null) {
            val better = slip.verdict.best
            Title(
                "Play ${slip.position.san(better)}, not ${slip.position.san(slip.move)}",
                "Move ${slip.path.size / 2 + 1}, it cost you ${slip.verdict.cost.roundToInt()}% winning chance")
            CompareView(model, slip.position, slip.path, slip.move, better, model.playableNote(slip.move, better, slip.position))
        } else {
            Text("No serious mistake in the opening", style = MaterialTheme.typography.titleLarge)
            BoardView(remember(review) { review.end.position }, review.side, lastMove = review.end.lastOrNull())
        }
        GameLink("Game on chess.com", review.game.url)
    }
}

// Missed chances

@Composable
private fun ColumnScope.Chances(model: AppModel, nav: Navigator, state: FindingState) {
    val all = model.chances.filter { it.side == state.side }
    val (learned, open) = all.partition { it.isLearned(model.puzzleRecords) }
    BackBar(nav::back) { SidePicker(state.side) { state.side = it } }
    if (all.isEmpty()) {
        Empty(Icons.Outlined.CheckCircle, "No missed chances", "None found with ${state.side.label}.")
        return
    }
    Rows(Modifier.weight(1f)) {
        if (open.isNotEmpty()) {
            header("Your opponent went wrong, and you let them off")
            card(open, { nav.open(Screen.Chance(it)) }) { ChanceRow(model, it) }
        }
        if (learned.isNotEmpty()) {
            header("Practised, and not missed since")
            card(learned, { nav.open(Screen.Chance(it)) }) { ChanceRow(model, it) }
        }
    }
    if (open.isNotEmpty()) ProminentButton("Practise", Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
        nav.puzzles = PuzzleSession(model, state.side, open.take(10).map { Puzzle(it) })
    }
}

@Composable
private fun ChanceRow(model: AppModel, chance: MissedChance) = BoardRow({
    BoardView(chance.position, chance.side, it, chance.path.last(), listOf(Arrow(chance.verdict.best, Palette.win)))
}) {
    Text("${lastMove(chance.path)}? ${chance.position.san(chance.verdict.best)}!", style = MaterialTheme.typography.titleMedium)
    Line(family(model, chance.path))
    val times = if (chance.games.size > 1) ", ${chance.games.size} times" else ""
    Line("You played ${chance.position.san(chance.move)}$times", isDim = true)
}

@Composable
fun ChanceView(model: AppModel, nav: Navigator, chance: MissedChance) = Page(
    family(model, chance.path), nav, "Practise this position",
    { nav.puzzles = PuzzleSession(model, chance.side, listOf(Puzzle(chance))) },
) {
    val mistake = remember(chance) { chance.path.dropLast(1).position.san(chance.path.last()) }
    Title(
        "Punish $mistake with ${chance.position.san(chance.verdict.best)}",
        "You had a ${Verdict.winChance(chance.verdict.bestScore).roundToInt()}% winning chance")
    CompareView(model, chance.position, chance.path, chance.move, chance.verdict.best)
    GameLink("Latest game on chess.com", chance.games[0])
}

// Hesitations

private fun duration(seconds: Double) =
    if (seconds < 90) "${seconds.roundToInt()} s" else "%.1f min".format(Locale.ROOT, seconds / 60)

@Composable
private fun Hesitations(model: AppModel, nav: Navigator, state: FindingState) {
    val shown = model.hesitations.filter { it.side == state.side }
    BackBar(nav::back) { SidePicker(state.side) { state.side = it } }
    if (shown.isEmpty()) {
        Empty(Icons.Outlined.CheckCircle, "No hesitation", "You play your ${state.side.label} openings quickly.")
        return
    }
    Rows {
        header("Most time spent first")
        card(shown, { nav.open(Screen.HesitationDetail(it)) }) { item ->
            BoardRow({ BoardView(item.position, item.side, it, item.path.lastOrNull()) }) {
                Text("${duration(item.seconds)} for move ${item.path.size / 2 + 1}", style = MaterialTheme.typography.titleMedium)
                Line(family(model, item.path))
                val choices = if (item.choices == 1) "always ${item.position.san(item.usual)}" else "${item.choices} different moves"
                Line("${counted(item.games, "game")}, $choices", isDim = true)
            }
        }
    }
}

@Composable
fun HesitationView(model: AppModel, nav: Navigator, hesitation: Hesitation) {
    val position = hesitation.position
    val repertoire = model.repertoire(hesitation.side)
    var best by remember(hesitation) { mutableStateOf<Move?>(null) }
    var verdict by remember(hesitation) { mutableStateOf<Verdict?>(null) }
    LaunchedEffect(hesitation) {
        best = model.suggest(position).firstOrNull()?.move
        verdict = model.verdict(hesitation.usual, position)
    }
    // The repertoire's answer, or the engine's favourite.
    val answer = repertoire.answers(position.key).firstOrNull()?.move ?: best
    Page(family(model, hesitation.path), nav, "Play on from here", {
        nav.playOn = PlayOnSession(model, hesitation.side, mapOf("" to listOf(hesitation.path)))
    }) {
        if (answer == null) {
            BoardView(position, hesitation.side, lastMove = hesitation.path.lastOrNull())
            Waiting("Looking for the best move")
            return@Page
        }
        Title("Play ${position.san(answer)}", "You usually think ${duration(hesitation.seconds)} here")
        CompareView(model, position, hesitation.path, null, answer)
        val usual = verdict
        if (hesitation.usual == answer) {
            Text("It's also what you play most often, so you can trust it.", color = Palette.dim)
        } else if (usual != null && usual.cost < Puzzle.TOLERANCE) {
            Text("Your usual ${position.san(hesitation.usual)} is fine too. Pick one and stick to it.", color = Palette.dim)
        }
        if (!repertoire.contains(answer, position.key)) {
            PlainButton("Add ${position.san(answer)} to repertoire") { model.add(hesitation.path + answer, hesitation.side) }
        }
    }
}
