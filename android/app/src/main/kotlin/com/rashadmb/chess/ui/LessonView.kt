package com.rashadmb.chess.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Habit
import com.rashadmb.chess.core.Lesson
import com.rashadmb.chess.core.Mistake
import com.rashadmb.chess.core.OpeningResult
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.MissedChance
import com.rashadmb.chess.core.Puzzle
import com.rashadmb.chess.core.Verdict
import androidx.compose.material3.TextButton
import kotlin.math.roundToInt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** An open lesson. */
class LessonState(val lesson: Lesson) {
    /** Which of the lesson's positions is shown. */
    var index by mutableIntStateOf(0)
    var showsGames by mutableStateOf(false)
}

/** One repeated mistake: why it is wrong, and practice in every position where it happened. */
@Composable
fun LessonView(model: AppModel, nav: Navigator, state: LessonState) {
    val lesson = state.lesson
    val mistake = lesson.mistakes[state.index]
    val habit = mistake.habit
    val playedName = habit.position.san(habit.move)
    val betterName = habit.position.san(mistake.better)
    Column(Modifier.fillMaxSize()) {
        BackBar(lesson.opening, nav::back) { More(model, nav, lesson, mistake) }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Play $betterName, not $playedName", style = MaterialTheme.typography.titleLarge)
                Text("${counted(habit.tally.total, "game")}, scoring ${habit.tally.percent}", color = Palette.dim)
            }
            if (lesson.mistakes.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton({ state.index-- }, enabled = state.index > 0) { Icon(Icons.Outlined.ChevronLeft, "Previous position") }
                    Text("Position ${state.index + 1} of ${lesson.mistakes.size}")
                    FilledTonalIconButton({ state.index++ }, enabled = state.index < lesson.mistakes.lastIndex) {
                        Icon(Icons.Outlined.ChevronRight, "Next position")
                    }
                }
            }
            key(mistake.habit.id) {
                CompareView(
                    model, habit.position, habit.path, habit.move, mistake.better,
                    model.playableNote(habit.move, mistake.better, habit.position))
            }
            Games(model, habit, state)
        }
        val count = lesson.mistakes.size
        ProminentButton(
            if (count == 1) "Practise this position" else "Practise all $count positions",
            Modifier.fillMaxWidth().padding(16.dp, 8.dp),
        ) { nav.puzzles = PuzzleSession(model, lesson) }
    }
}

@Composable
private fun More(model: AppModel, nav: Navigator, lesson: Lesson, mistake: Mistake) {
    val habit = mistake.habit
    var isOpen by remember { mutableStateOf(false) }
    @Composable
    fun choice(name: String, onSelect: () -> Unit) = DropdownMenuItem({ Text(name) }, {
        isOpen = false
        onSelect()
    })
    Box {
        IconButton({ isOpen = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = Palette.brand) }
        DropdownMenu(isOpen, { isOpen = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            choice("Open in tree") { nav.open(habit.side, habit.path) }
            choice("Add ${habit.position.san(mistake.better)} to repertoire") { model.add(habit.path + mistake.better, habit.side) }
            choice("Keep playing ${habit.position.san(habit.move)}") {
                for (item in lesson.mistakes) model.add(item.habit.path + item.habit.move, item.habit.side)
                nav.back()
            }
        }
    }
}

private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

@Composable
private fun Games(model: AppModel, habit: Habit, state: LessonState) {
    val browser = LocalUriHandler.current
    val all = model.tree(habit.side).games
    Column {
        Row(
            Modifier.clickable { state.showsGames = !state.showsGames }.heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Your games", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(if (state.showsGames) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = Palette.dim)
        }
        if (!state.showsGames) return
        for (game in habit.games.takeLast(10).reversed().mapNotNull(all::getOrNull)) {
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

/** An opponent's mistake that the player let go: how to punish it. */
@Composable
fun ChanceView(model: AppModel, nav: Navigator, chance: MissedChance) = Column(Modifier.fillMaxSize()) {
    BackBar(remember(chance) { model.book.name(chance.path)?.family } ?: "Opening", nav::back)
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp), Arrangement.spacedBy(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Punish ${lastName(chance.path)} with ${chance.position.san(chance.verdict.best)}",
                style = MaterialTheme.typography.titleLarge)
            Text("You had a ${Verdict.winChance(chance.verdict.bestScore).roundToInt()}% winning chance", color = Palette.dim)
        }
        CompareView(model, chance.position, chance.path, chance.move, chance.verdict.best)
        val browser = LocalUriHandler.current
        TextButton({ browser.openUri(chance.games[0]) }) { Text("Latest game on chess.com", color = Palette.brand) }
    }
    ProminentButton("Practise this position", Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
        nav.puzzles = PuzzleSession(model, chance.side, listOf(Puzzle(chance)))
    }
}
