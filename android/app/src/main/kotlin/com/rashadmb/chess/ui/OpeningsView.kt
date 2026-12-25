package com.rashadmb.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.Opening
import com.rashadmb.chess.core.Fix
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.OpeningPlan
import com.rashadmb.chess.core.PlayOn
import com.rashadmb.chess.core.Repertoire
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position

/** What to do in an opening, in this order. */
enum class Step { FIX, LINES, PLAY_ON }

/** Goes through the steps of one opening. What there is to fix is taken from when it started. */
class Course(private val model: AppModel, private val plan: OpeningPlan) {
    val side get() = plan.side
    val name get() = plan.name
    var step = Step.FIX
        private set

    /** The lines that were just played, to play on from. */
    private var lines = emptyList<List<Move>>()

    /** Opens a step, or the next one that has something in it. Returns false at the end. */
    fun open(from: Step, nav: Navigator): Boolean = Step.entries.drop(from.ordinal).any { step ->
        when (step) {
            Step.FIX -> if (plan.fixes.isNotEmpty()) {
                nav.puzzles = PuzzleSession(model, side, plan.fixes.flatMap { it.puzzles }, isCourse = true)
            }
            Step.LINES -> {
                if (model.repertoire(side).isEmpty && model.unchecked == 0) model.buildRepertoire(side)
                lines = model.linesToPlay(side, name, plan.fixes.flatMapTo(HashSet()) { fix -> fix.puzzles.map { it.position.key } })
                if (lines.isNotEmpty()) nav.training = TrainingSession(model, side, lines)
            }
            Step.PLAY_ON -> {
                val starts = lines.filter { it.size >= 6 && it.position.legalMoves().isNotEmpty() }.ifEmpty { starts(model, plan) }
                if (starts.isNotEmpty()) nav.playOn = PlayOnSession(model, side, mapOf(name to starts))
            }
        }
        this.step = step
        nav.puzzles != null || nav.training != null || nav.playOn != null
    }
}

private fun starts(model: AppModel, plan: OpeningPlan) =
    model.playOnStarts(plan.side)[plan.name] ?: model.frequentStarts(plan.side)[plan.name].orEmpty()

/** How far a course is: one bar for each step. */
@Composable
fun StepBar(step: Step) = Row(
    Modifier.width(150.dp).clearAndSetSemantics { contentDescription = "Step ${step.ordinal + 1} of 3" }, Arrangement.spacedBy(6.dp)
) {
    for (item in Step.entries) {
        Box(Modifier.weight(1f).height(5.dp).background(if (item <= step) Palette.brand else Palette.raised, CircleShape))
    }
}

/** The opening to work on next, and the ones after it. */
@Composable
fun OpeningsView(model: AppModel, nav: Navigator) {
    var side by rememberSaveable { mutableStateOf(Side.WHITE) }
    var showsAll by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        MainBar(model) { SidePicker(side) { side = it } }
        val plans = model.plans(side)
        if (model.gameCount == 0) {
            NoGames(model)
            return
        }
        val first = plans.firstOrNull()
        if (first == null) {
            Empty(Icons.AutoMirrored.Outlined.MenuBook, "No games with ${side.label}", "Try a longer period.")
            return
        }
        val rest = plans.drop(1)
        val common = rest.filter { it.fixes.isNotEmpty() || it.tally.total >= model.commonGames(side) }
        val shown = if (showsAll) rest else common.take(4)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp)) {
            val error = model.syncError
            if (error != null) header(error)
            if (model.unchecked > 0) header("Checking ${counted(model.unchecked, "more move")}", busy = true)
            item {
                Text(
                    if (first.fixes.isEmpty()) "Keep it fresh" else "Work on this next", Modifier.padding(0.dp, 12.dp),
                    style = MaterialTheme.typography.headlineSmall)
            }
            item { NextUp(first) { nav.open(Screen.Plan(side, first.name)) } }
            if (shown.isNotEmpty()) {
                header("Then these")
                card(shown, { nav.open(Screen.Plan(side, it.name)) }) { PlanRow(it) }
            }
            if (rest.size > shown.size || showsAll) item {
                TextButton({ showsAll = !showsAll }) { Text(if (showsAll) "Show fewer" else "All ${side.label} openings", color = Palette.brand) }
            }
        }
    }
}

@Composable
private fun NextUp(plan: OpeningPlan, onOpen: () -> Unit) = Column(
    Modifier.clip(RoundedCornerShape(24.dp)).background(Palette.card).clickable(onClick = onOpen).padding(16.dp),
    Arrangement.spacedBy(16.dp),
) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        val fix = plan.fixes.firstOrNull()
        if (fix != null) FixBoard(fix, Modifier.width(132.dp))
        else BoardView(remember(plan.path) { plan.path.position }, plan.side, Modifier.width(132.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(plan.name, style = MaterialTheme.typography.titleLarge)
            Text(
                when (plan.fixes.size) {
                    0 -> "Nothing goes wrong here repeatedly."
                    1 -> "One mistake costs you the most points here."
                    2 -> "Two mistakes cost you the most points here."
                    else -> "Three mistakes cost you the most points here."
                }, color = Palette.dim)
        }
    }
    ProminentButton("Start", Modifier.fillMaxWidth(), onClick = onOpen)
}

@Composable
private fun PlanRow(plan: OpeningPlan) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Text(plan.name, style = MaterialTheme.typography.titleMedium)
        Text(
            if (plan.fixes.isEmpty()) "Nothing repeated lately" else "${counted(plan.fixes.size, "mistake")} to fix",
            style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
    }
    if (plan.fixes.isEmpty()) Icon(Icons.Outlined.Check, null, tint = Palette.brand) else Chevron()
}

private val open = Color(0xFFE0A53A)

/** The position with what goes wrong in it. */
@Composable
private fun FixBoard(fix: Fix, modifier: Modifier) {
    val puzzle = fix.puzzle
    val arrow = puzzle.mistake?.let { Arrow(it, Palette.loss) } ?: Arrow(puzzle.path.last(), open)
    BoardView(remember(puzzle.id) { puzzle.position }, puzzle.side, modifier, arrows = listOf(arrow))
}

/** One opening: its three steps, from top to bottom. */
@Composable
fun PlanView(model: AppModel, nav: Navigator, side: Side, name: String) {
    val plan = model.plans(side).firstOrNull { it.name == name }
    Column(Modifier.fillMaxSize()) {
        BackBar(name, nav::back) { if (plan != null) PlanMenu(nav, plan) }
        // A mistake can move to another opening when more games come in.
        if (plan == null) return
        val lines = model.linesToPlay(side, name, emptySet())
        val isBuilding = model.repertoire(side).isEmpty
        val starts = remember(plan, model.repertoire(side), model.unchecked) { starts(model, plan) }
        fun start(step: Step) = nav.start(Course(model, plan), step)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 8.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            val fixes = plan.fixes
            StepCard(
                1, "Fix your mistakes",
                when (fixes.size) {
                    0 -> "Nothing goes wrong here repeatedly"
                    1 -> "The one that costs you the most"
                    2 -> "The two that cost you the most"
                    else -> "The three that cost you the most"
                }, isDone = fixes.isEmpty(), onClick = if (fixes.isEmpty()) null else ({ start(Step.FIX) }),
            ) {
                if (fixes.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    for (fix in fixes) FixCell(fix, Modifier.weight(1f)) { nav.open(fix) }
                    // Boards keep their size when there are fewer.
                    repeat(OpeningPlan.FIXES - fixes.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            StepCard(
                2, if (lines.size > 1) "Play your lines" else "Play your line",
                when {
                    lines.isNotEmpty() && fixes.isNotEmpty() -> "Up to move 12, starting with those your mistakes happen in"
                    lines.isNotEmpty() -> "The ones you get most, up to move 12"
                    !isBuilding -> "No lines saved here yet. Add them under Edit lines."
                    model.unchecked > 0 -> "Ready when your moves are checked"
                    else -> "Made from the moves you already play"
                }, onClick = if (lines.isNotEmpty() || isBuilding && model.unchecked == 0) ({ start(Step.LINES) }) else null)
            StepCard(
                3, "Play on",
                if (starts.isEmpty()) "Needs a few more games" else "The line ends. Find ${PlayOn.MOVES} good moves on your own.",
                onClick = if (starts.isEmpty()) null else ({ start(Step.PLAY_ON) }))
        }
        ProminentButton("Start", Modifier.fillMaxWidth().padding(16.dp, 8.dp), plan.fixes.isNotEmpty() || lines.isNotEmpty() || starts.isNotEmpty()) {
            start(Step.FIX)
        }
    }
}

@Composable
private fun PlanMenu(nav: Navigator, plan: OpeningPlan) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton({ isOpen = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = Palette.brand) }
        DropdownMenu(isOpen, { isOpen = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            DropdownMenuItem({ Text("Edit lines") }, {
                isOpen = false
                nav.open(Screen.Lines(plan.side, plan.name))
            })
            DropdownMenuItem({ Text("Open in tree") }, {
                isOpen = false
                nav.open(plan.side, plan.path)
            })
        }
    }
}

@Composable
private fun StepCard(
    number: Int, title: String, text: String, isDone: Boolean = false, onClick: (() -> Unit)?, content: @Composable () -> Unit = {},
) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Palette.card)
        .then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)).padding(16.dp),
    Arrangement.spacedBy(14.dp),
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).background(if (number == 1 && !isDone) Palette.brand else Palette.raised, CircleShape), Alignment.Center) {
            if (isDone) Icon(Icons.Outlined.Check, "Done", Modifier.size(20.dp), Palette.brand)
            else Text("$number", color = if (number == 1) Color.Black else Color.White, fontWeight = semibold)
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
        }
        if (onClick != null) Chevron()
    }
    content()
}

@Composable
private fun FixCell(fix: Fix, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick), Arrangement.spacedBy(4.dp)
) {
    FixBoard(fix, Modifier.fillMaxWidth())
    val puzzle = fix.puzzle
    val (title, detail) = when (val source = fix.source) {
        is Fix.Source.Repeated -> puzzle.position.san(puzzle.mistake!!) to times(fix.count)
        is Fix.Source.Missed -> "After ${lastName(puzzle.path)}" to "Chance missed ${times(fix.count).lowercase()}"
        is Fix.Source.Unanswered -> "Against ${lastName(puzzle.path)}" to "${counted(fix.count, "game")}, ${source.gap.tally.percent} score"
    }
    Text(title, style = MaterialTheme.typography.titleSmall)
    Text(detail, style = MaterialTheme.typography.bodySmall, color = Palette.dim)
}

fun times(n: Int) = if (n == 1) "Once" else "$n times"

/** The last move of a line without its number. */
fun lastName(path: List<Move>) = path.dropLast(1).position.san(path.last())

// Lines

/** The saved lines of one opening, to look at and change. */
@Composable
fun LinesView(model: AppModel, nav: Navigator, side: Side, name: String) {
    val repertoire = model.repertoire(side)
    val tree = model.tree(side)
    val lines = remember(repertoire, model.book) { model.openings(side).firstOrNull { it.name == name } ?: Opening(name, emptyList()) }
    val gaps = remember(repertoire, tree, model.book) {
        repertoire.gaps(tree, model.commonGames(side)).filter { model.book.name(it.path)?.family == name }.take(8)
    }
    Column(Modifier.fillMaxSize()) {
        BackBar(name, nav::back)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp)) {
            val path = model.plans(side).firstOrNull { it.name == name }?.path.orEmpty()
            card(listOf(path), { nav.open(side, it) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Browse and add moves", Modifier.weight(1f))
                    Chevron()
                }
            }
            if (repertoire.isEmpty && model.unchecked == 0) {
                item { Spacer(Modifier.height(16.dp)) }
                card(listOf(side), model::buildRepertoire) { Text("Build ${it.label} lines from my games", color = Palette.brand) }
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
            if (lines.lines.isNotEmpty()) {
                header("Your lines")
                card(lines.lines, { nav.open(side, it) }) { line ->
                    val joinsAnother = line.size < Repertoire.DEPTH - 1 && repertoire.answers(line.position.key).isNotEmpty()
                    LineRow(
                        line, side, title = variation(model, line, lines), subtitle = "Up to ${lastMove(line)}",
                        detail = if (joinsAnother) "Then joins another line" else counted(repertoire.answersIn(line).size, "move"))
                }
            }
        }
    }
}

private fun variation(model: AppModel, line: List<Move>, opening: Opening): String {
    val name = model.book.name(line)?.name
    return if (name == null || name == opening.name) "Main line" else name.removePrefix(opening.name).trim(':', ' ')
}

/** Offers to carry short lines on to move 12, and shows how far that is. */
private fun LazyListScope.extendCard(model: AppModel, side: Side) {
    val extending = model.extending
    val short = model.repertoire(side).shortLines().size
    if (extending == null && short == 0) return
    item { Spacer(Modifier.height(16.dp)) }
    if (extending != null) {
        card(listOf(extending), {}) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Extending your ${it.side.label} lines to move 12")
                Progress(it.done, it.total)
            }
        }
    } else {
        card(listOf(short), { model.extendLines(side) }) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Extend ${counted(it, "${side.label} line")} to move 12", style = MaterialTheme.typography.titleMedium, color = Palette.brand)
                Text(
                    "Also adds the other move orders your opponents use.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
            }
        }
    }
}
