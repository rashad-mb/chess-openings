package com.rashadmb.chess.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Continuation
import com.rashadmb.chess.core.Mistake
import com.rashadmb.chess.core.OpeningResult
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.Position
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

private enum class MistakesPage(val label: String) { MOVES("Moves"), OPENINGS("Openings") }

@Composable
fun MistakesView(model: AppModel, nav: Navigator) {
    var page by rememberSaveable { mutableStateOf(MistakesPage.MOVES) }
    Column(Modifier.fillMaxSize()) {
        MainBar(model) { Segments(MistakesPage.entries.map { it to it.label }, page) { page = it } }
        val error = model.syncError
        when {
            model.gameCount == 0 -> NoGames(model)
            page == MistakesPage.MOVES && model.mistakes.isEmpty() && model.unchecked == 0 ->
                Empty(Icons.Outlined.CheckCircle, "No repeated mistakes", "Nothing in these games stands out.")
            page == MistakesPage.OPENINGS && model.weakOpenings.isEmpty() ->
                Empty(Icons.Outlined.CheckCircle, "No weak openings", "You score 50% or better in every opening you play often.")
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
                if (error != null) header(error)
                if (page == MistakesPage.MOVES) {
                    if (model.unchecked > 0) {
                        header("Checking ${counted(model.unchecked, "more move")}", busy = true)
                    } else {
                        header("Costliest first, from ${counted(model.gameCount, "game")}")
                    }
                    card(model.mistakes, nav::open) { MistakeRow(model, it) }
                } else {
                    header("Below 50%, most points lost first")
                    card(model.weakOpenings, { nav.open(it.side, it.path) }) { OpeningRow(it) }
                }
            }
        }
    }
}

@Composable
private fun OpeningRow(opening: OpeningResult) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SideDot(opening.side)
        Text(
            opening.name, Modifier.weight(1f).padding(horizontal = 8.dp),
            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(opening.tally.percent, style = MaterialTheme.typography.titleMedium)
    }
    ResultBar(opening.tally, Modifier.fillMaxWidth())
    Text(counted(opening.tally.total, "game"), style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
}

@Composable
private fun MistakeRow(model: AppModel, mistake: Mistake) {
    val habit = mistake.habit
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        BoardView(habit.position, habit.side, Modifier.width(84.dp), arrows = listOf(Arrow(habit.move, Palette.loss)))
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(habit.position.san(habit.move), color = Palette.loss, style = MaterialTheme.typography.titleMedium)
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, "better:", Modifier.size(14.dp), Palette.dim)
                Text(habit.position.san(mistake.better), color = Palette.win, style = MaterialTheme.typography.titleMedium)
            }
            Text(
                model.book.name(habit.path)?.name ?: "Opening",
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val times = if (habit.tally.total == 1) "Once" else "${habit.tally.total} times"
            Text(
                when (mistake.reason) {
                    is Mistake.Reason.BadMove -> "$times, scoring ${habit.tally.percent}"
                    is Mistake.Reason.LeftRepertoire -> "$times, left your repertoire"
                },
                style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
        }
        Chevron()
    }
}

/** An open mistake. */
class MistakeState(val mistake: Mistake) {
    enum class Page { OVERVIEW, PLAYED, BETTER }

    var page by mutableStateOf(Page.OVERVIEW)
    var played by mutableStateOf<Continuation?>(null)
    var better by mutableStateOf<Continuation?>(null)

    /** How many moves of the shown continuation are on the board. */
    var step by mutableIntStateOf(0)

    /** Goes up to play the continuation again. */
    var run by mutableIntStateOf(0)

    val shown
        get() = when (page) {
            Page.OVERVIEW -> null
            Page.PLAYED -> played
            Page.BETTER -> better
        }
}

@Composable
fun MistakeView(model: AppModel, nav: Navigator, state: MistakeState) {
    val mistake = state.mistake
    val habit = mistake.habit
    val playedName = habit.position.san(habit.move)
    val betterName = habit.position.san(mistake.better)
    val shown = state.shown
    var isAutomatic by remember(state) { mutableStateOf(true) }

    LaunchedEffect(state) {
        if (state.played == null) state.played = model.follow(habit.move, habit.position)
        if (state.better == null) state.better = model.follow(mistake.better, habit.position)
    }
    // Plays the continuation from the start, slowly enough to follow.
    LaunchedEffect(shown, state.run, isAutomatic) {
        if (!isAutomatic) return@LaunchedEffect
        state.step = 0
        while (state.step < (shown?.moves?.size ?: 0)) {
            delay(if (state.step == 0) 500 else 1100)
            state.step++
        }
    }

    Column {
        BackBar(model.book.name(habit.path)?.family ?: "Mistake", nav::back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp), Arrangement.spacedBy(16.dp)) {
            Segments(
                listOf(
                    MistakeState.Page.OVERVIEW to "Compare", MistakeState.Page.PLAYED to "After $playedName",
                    MistakeState.Page.BETTER to "After $betterName"),
                state.page, fill = true,
            ) {
                state.page = it
                isAutomatic = true
            }
            if (shown != null) {
                val step = state.step.coerceAtMost(shown.moves.size)
                BoardView(
                    remember(shown, step) { shown.position(step) }, habit.side,
                    lastMove = if (step > 0) shown.moves[step - 1] else habit.path.lastOrNull())
            } else {
                BoardView(
                    habit.position, habit.side, lastMove = habit.path.lastOrNull(),
                    arrows = if (state.page != MistakeState.Page.OVERVIEW) emptyList() else {
                        listOf(Arrow(habit.move, Palette.loss), Arrow(mistake.better, Palette.win))
                    })
            }
            if (state.page == MistakeState.Page.OVERVIEW) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Play $betterName, not $playedName", style = MaterialTheme.typography.titleLarge)
                    Text(explanation(mistake, betterName), color = Palette.dim)
                    MoveText(Position.START, 0, habit.path, Modifier.padding(top = 4.dp))
                }
            } else {
                ContinuationView(state, shown, { isAutomatic = false; state.step = it }) {
                    isAutomatic = true
                    state.run++
                }
            }
            ProminentButton("Practise $betterName", Modifier.fillMaxWidth()) {
                val line = habit.path + mistake.better
                model.add(line, habit.side)
                nav.training = TrainingSession(model, habit.side, listOf(line))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlainButton("Open in tree", Modifier.weight(1f)) { nav.open(habit.side, habit.path) }
                PlainButton("Keep $playedName", Modifier.weight(1f)) {
                    model.add(habit.path + habit.move, habit.side)
                    nav.back()
                }
            }
            LatestGames(model, mistake)
        }
    }
}

@Composable
private fun ContinuationView(state: MistakeState, shown: Continuation?, onStep: (Int) -> Unit, onReplay: () -> Unit) {
    if (shown == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Working out the next moves", color = Palette.dim)
        }
        return
    }
    val step = state.step
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton({ onStep(step - 1) }, enabled = step > 0) { Icon(Icons.Outlined.ChevronLeft, "Back one move") }
            FilledTonalIconButton({ onStep(step + 1) }, enabled = step < shown.moves.size) { Icon(Icons.Outlined.ChevronRight, "Forward one move") }
            FilledTonalIconButton(onReplay) { Icon(Icons.Outlined.Replay, "Play again") }
            if (step in 1..shown.moves.size) {
                Text(
                    names(shown.start, shown.moves)[step - 1], Modifier.weight(1f), textAlign = TextAlign.End,
                    style = MaterialTheme.typography.titleLarge)
            }
        }
        Text(verdict(state), style = MaterialTheme.typography.titleMedium)
        MoveText(shown.start, state.mistake.habit.path.size, shown.moves, current = step - 1)
    }
}

/** What the continuation leads to, in words. */
private fun verdict(state: MistakeState): String {
    if (state.page != MistakeState.Page.PLAYED) return "This is how the game goes on after the better move."
    val played = state.played
    val better = state.better
    if (played == null || better == null) return "This is how you get punished."
    return played.drawback(better) ?: "${state.mistake.habit.side.other.label} gets the better position."
}

private fun explanation(mistake: Mistake, better: String): String {
    val habit = mistake.habit
    val times = if (habit.tally.total == 1) "once" else "${habit.tally.total} times"
    val result = "You played it $times and scored ${habit.tally.percent}."
    return when (val reason = mistake.reason) {
        is Mistake.Reason.BadMove -> {
            val played = evaluation(reason.verdict.playedScore, habit.side)
            val best = evaluation(reason.verdict.bestScore, habit.side)
            "$result The engine gives $played, against $best after $better."
        }
        is Mistake.Reason.LeftRepertoire -> "$result Your repertoire has $better here."
    }
}

private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

@Composable
private fun LatestGames(model: AppModel, mistake: Mistake) {
    val browser = LocalUriHandler.current
    val all = model.tree(mistake.habit.side).games
    Column {
        Text("Latest games", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
        for (game in mistake.habit.games.takeLast(10).reversed().mapNotNull(all::getOrNull)) {
            Row(
                Modifier.clickable { browser.openUri(game.url) }.heightIn(min = 48.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                val (text, color) = when (game.outcome) {
                    Outcome.WIN -> "Won" to Palette.win
                    Outcome.LOSS -> "Lost" to Palette.loss
                    Outcome.DRAW -> "Drew" to Palette.dim
                }
                Text(text, Modifier.width(48.dp), color)
                Text(game.opponent, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(day.format(Instant.ofEpochSecond(game.date).atZone(ZoneId.systemDefault())), color = Palette.dim)
            }
            HorizontalDivider()
        }
    }
}
