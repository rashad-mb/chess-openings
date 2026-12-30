package com.rashadmb.chess.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.Opening
import com.rashadmb.chess.core.Fix
import com.rashadmb.chess.core.LineGroup
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.OpeningLine
import com.rashadmb.chess.core.OpeningMap
import com.rashadmb.chess.core.OpeningPlan
import com.rashadmb.chess.core.Repertoire
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.notation
import com.rashadmb.chess.core.position

/** How a line is shown: the color of its state, and the word for it. */
private val OpeningLine.Status.color
    get() = when (this) {
        OpeningLine.Status.KNOWN -> Palette.win
        OpeningLine.Status.SHAKY -> Palette.shaky
        OpeningLine.Status.MISSING -> Palette.loss
        OpeningLine.Status.NEW -> Palette.faint
    }

private val OpeningLine.Status.label
    get() = when (this) {
        OpeningLine.Status.KNOWN -> "known"
        OpeningLine.Status.SHAKY -> "shaky"
        OpeningLine.Status.MISSING -> "missing"
        OpeningLine.Status.NEW -> "new"
    }

/** From what is learned to what is not. */
private val shownOrder = listOf(OpeningLine.Status.KNOWN, OpeningLine.Status.SHAKY, OpeningLine.Status.NEW, OpeningLine.Status.MISSING)

private fun counts(lines: List<OpeningLine>) = shownOrder.map { status -> status to lines.count { it.status == status } }.filter { it.second > 0 }

/** The openings of one color that aren't on the map, those with the most to gain first. */
@Composable
fun OthersView(model: AppModel, nav: Navigator, shown: List<String>) {
    var side by rememberSaveable { mutableStateOf(Side.WHITE) }
    Column(Modifier.fillMaxSize()) {
        BackBar(nav::back) { SidePicker(side) { side = it } }
        // A mistake can belong to an opening that no game or line ends in.
        val plans = model.plans(side).filter { it.name !in shown && (it.tally.total > 0 || model.lines(side, it.name).isNotEmpty()) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            extendingHeader(model, side)
            if (plans.isEmpty()) header("No others with ${side.label}")
            items(plans, { it.name }) { plan ->
                OpeningRow(model, plan, model.lines(side, plan.name)) { nav.open(Screen.Opening(OpeningState(side, plan.name))) }
            }
        }
    }
}

private fun LazyListScope.extendingHeader(model: AppModel, side: Side) {
    val extending = model.extending?.takeIf { it.side == side } ?: return
    header("Extending your lines to move 12, ${extending.done} of ${extending.total}", busy = true)
}

/** Shown until there are lines. */
@Composable
private fun BuildCard(model: AppModel, side: Side) = Column(
    Modifier.fillMaxWidth().background(Palette.card, RoundedCornerShape(20.dp)).padding(16.dp), Arrangement.spacedBy(12.dp)
) {
    val isReady = model.unchecked == 0
    Text("You have no ${side.label} lines yet", style = MaterialTheme.typography.titleMedium)
    Text(
        if (isReady) "Made from the moves you already play, with better ones where yours cost you points." else "Ready when your moves are checked.",
        color = Palette.dim)
    ProminentButton("Build my lines", Modifier.fillMaxWidth(), isReady) { model.buildRepertoire(side) }
}

@Composable
private fun OpeningRow(model: AppModel, plan: OpeningPlan, lines: List<OpeningLine>, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().pressable(onClick = onOpen).clip(RoundedCornerShape(20.dp)).background(Palette.card).padding(12.dp)
        .semantics(mergeDescendants = true) {
            stateDescription = counts(lines).joinToString(", ") { (status, count) -> "$count ${status.label}" }.ifEmpty { "No lines yet" }
        },
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    val isLit = plan.tally.total >= OpeningMap.LIT
    val place = model.places?.of(plan.name)
    if (place != null) Scene(place, if (isLit) plan.tally.score else 0.0, Modifier.size(56.dp).clip(CircleShape), place.round, !isLit)
    Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
        Text(plan.name, fontFamily = signFont, style = MaterialTheme.typography.titleMedium)
        if (lines.isNotEmpty()) StatusBar(lines)
    }
    Text("${plan.tally.total}", Modifier.clearAndSetSemantics { contentDescription = counted(plan.tally.total, "game") }, color = Palette.dim)
}

/** How many of the lines are known, shaky, new and missing. Lines without an answer are only an outline. */
@Composable
private fun StatusBar(lines: List<OpeningLine>) = Row(
    Modifier.fillMaxWidth().height(8.dp).clearAndSetSemantics {}, Arrangement.spacedBy(3.dp)
) {
    for ((status, count) in counts(lines)) {
        val part = Modifier.weight(count.toFloat()).fillMaxHeight()
        if (status == OpeningLine.Status.MISSING) {
            Canvas(part) {
                val inset = 0.75.dp.toPx()
                drawRoundRect(
                    status.color, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), CornerRadius(size.height / 2),
                    Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
            }
        } else {
            Box(part.background(if (status == OpeningLine.Status.NEW) Palette.raised else status.color, CircleShape))
        }
    }
}

/** An open opening. */
class OpeningState(side: Side, val name: String) {
    var side by mutableStateOf(side)
    val list = LazyListState()

    /** Groups that were opened or closed, by the moves they begin with. */
    val toggled = mutableStateMapOf<List<Move>, Boolean>()
}

/** One opening: its lines by the moves they begin with, and practice that starts with the weakest. */
@Composable
fun OpeningView(model: AppModel, nav: Navigator, state: OpeningState) {
    val side = state.side
    val plan = model.plans(side).firstOrNull { it.name == state.name }
    val other = model.plans(side.other).firstOrNull { it.name == state.name }
        ?.takeIf { it.tally.total > 0 || model.lines(side.other, it.name).isNotEmpty() }
    val isBelow by remember { derivedStateOf { state.list.firstVisibleItemIndex > 0 || state.list.firstVisibleItemScrollOffset > 420 } }
    Box(Modifier.fillMaxSize()) {
        // The last line of an opening can be removed, or belong to another when more games come in.
        if (plan != null) Lines(model, nav, state, plan, other)
        BackBar(nav::back, { if (plan != null) OpeningMenu(nav, plan) }, if (isBelow || plan == null) Palette.night else Color.Transparent) {
            if (isBelow || plan == null) Text(state.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Lines(model: AppModel, nav: Navigator, state: OpeningState, plan: OpeningPlan, other: OpeningPlan?) {
    val side = state.side
    Column(Modifier.fillMaxSize()) {
        val lines = model.lines(side, state.name)
        val tree = model.tree(side)
        val groups = remember(lines, tree) { LineGroup.of(lines, tree) }
        fun practise(lines: List<OpeningLine>) {
            nav.training = TrainingSession(model, side, lines)
        }
        LazyColumn(Modifier.weight(1f), state.list) {
            item { PlaceHeader(model, plan, other) }
            if (other != null) item { SidePicker(side, Modifier.fillMaxWidth().padding(16.dp, 0.dp, 16.dp, 16.dp), fill = true) { state.side = it } }
            extendingHeader(model, side)
            if (lines.isNotEmpty()) item {
                Column(Modifier.padding(20.dp, 0.dp, 20.dp, 16.dp), Arrangement.spacedBy(10.dp)) {
                    Text("${lines.count { it.status == OpeningLine.Status.KNOWN }} of ${counted(lines.size, "line")} known")
                    StatusBar(lines)
                }
            }
            if (model.repertoire(side).isEmpty) {
                item { Box(Modifier.padding(16.dp, 0.dp, 16.dp, 12.dp)) { BuildCard(model, side) } }
            } else if (lines.isEmpty()) {
                item { Text("No lines here yet. You can add some under Edit lines.", Modifier.padding(20.dp, 4.dp), Palette.dim) }
            }
            groups.forEachIndexed { index, group ->
                val isOpen = state.toggled[group.path] ?: (index == 0)
                item(key = "$index ${group.path.notation}") {
                    GroupCard(group, isOpen, { state.toggled[group.path] = !isOpen }) { practise(listOf(it)) }
                }
            }
        }
        if (lines.isNotEmpty()) ProminentButton("Practice", Modifier.fillMaxWidth().padding(16.dp, 8.dp)) { practise(lines) }
    }
}

/** The place the opening lives in, with its name on a sign. */
@Composable
private fun PlaceHeader(model: AppModel, plan: OpeningPlan, other: OpeningPlan?) = Box(Modifier.fillMaxWidth().height(300.dp)) {
    val place = model.places?.of(plan.name)
    val games = plan.tally.total + (other?.tally?.total ?: 0)
    val score = if (games == 0) 0.0 else (plan.tally.score * plan.tally.total + (other?.let { it.tally.score * it.tally.total } ?: 0.0)) / games
    if (place != null) Scene(place, if (games >= OpeningMap.LIT) score else 0.0, Modifier.fillMaxSize(), Rect(0f, place.crop[1] - 20, 390f, place.crop[1] + place.crop[3] - 5))
    Box(Modifier.fillMaxWidth().height(130.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Palette.night.copy(alpha = 0f), Palette.night))))
    Box(Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 20.dp).drawBehind {
        for (x in listOf(16.dp.toPx(), size.width - 21.dp.toPx())) drawRect(Palette.wood, Offset(x, size.height), Size(5.dp.toPx(), 14.dp.toPx()))
    }) { Sign(plan.name, size = 18.sp) }
}

/** Lines that begin alike. A single one needs no header. */
@Composable
private fun GroupCard(group: LineGroup, isOpen: Boolean, onToggle: () -> Unit, onPlay: (OpeningLine) -> Unit) = Column(
    Modifier.padding(16.dp, 0.dp, 16.dp, 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.card)
) {
    // Two moves are enough to tell the groups apart.
    val names = group.heads.takeLast(2).map { lastMove(group.path.take(it)) }.filter { it.isNotEmpty() }
    val title = if (names.isEmpty()) "All lines" else "After ${names.joinToString(", ")}"
    val single = group.rows.singleOrNull()
    if (single != null) {
        LineStatusRow(single.line, title, onPlay)
        return@Column
    }
    Row(
        Modifier.clickable(onClickLabel = if (isOpen) "Close" else "Open", onClick = onToggle).heightIn(min = 56.dp).padding(16.dp, 8.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (group.games > 0) Text(
            "${group.games}", Modifier.semantics { contentDescription = counted(group.games, "game") }, Palette.dim, style = MaterialTheme.typography.bodyMedium)
        if (!isOpen) for ((status, count) in counts(group.rows.map { it.line })) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusIcon(status, 16)
                Text("$count", style = MaterialTheme.typography.labelMedium, color = Palette.dim)
            }
        }
        Icon(if (isOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = Palette.dim)
    }
    if (isOpen) for (row in group.rows) {
        HorizontalDivider(Modifier.padding(start = 16.dp))
        LineStatusRow(row.line, row.forks.joinToString(", ") { lastMove(row.line.path.take(it)) }.ifEmpty { "Main line" }, onPlay)
    }
}

@Composable
private fun LineStatusRow(line: OpeningLine, title: String, onPlay: (OpeningLine) -> Unit) = Row(
    Modifier.clickable(onClickLabel = "Play this line") { onPlay(line) }.heightIn(min = 52.dp).padding(16.dp, 8.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    StatusIcon(line.status, 22)
    Column(Modifier.weight(1f)) {
        Text(title)
        val problem = line.problem
        val text = when {
            line.status == OpeningLine.Status.MISSING -> "No answer yet"
            line.status != OpeningLine.Status.SHAKY -> null
            problem == null -> "Missed when you practised"
            problem.first.isChance -> "You missed a chance on move ${problem.second}"
            problem.first.games > 1 -> "You often go wrong on move ${problem.second}"
            else -> "You went wrong on move ${problem.second}"
        }
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = line.status.color)
    }
    if (line.games > 0) Text("${line.games}", Modifier.semantics { contentDescription = counted(line.games, "game") }, Palette.dim, style = MaterialTheme.typography.bodyMedium)
    Chevron()
}

@Composable
private fun StatusIcon(status: OpeningLine.Status, size: Int) {
    val icon = when (status) {
        OpeningLine.Status.KNOWN -> Icons.Filled.CheckCircle
        OpeningLine.Status.SHAKY -> Icons.Filled.Error
        OpeningLine.Status.MISSING -> Icons.AutoMirrored.Outlined.HelpOutline
        OpeningLine.Status.NEW -> Icons.Outlined.RadioButtonUnchecked
    }
    Icon(icon, status.label, Modifier.size(size.dp), status.color)
}

@Composable
private fun OpeningMenu(nav: Navigator, plan: OpeningPlan) {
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
            val fixes = model.plans(side).firstOrNull { it.name == name }?.fixes.orEmpty().filter { it.source !is Fix.Source.Unanswered }
            if (fixes.isNotEmpty()) {
                header("What costs you the most")
                card(fixes, nav::open) { fix ->
                    val puzzle = fix.puzzle
                    val mistake = puzzle.mistake
                    LineRow(
                        puzzle.path, side,
                        title = if (mistake != null) puzzle.position.san(mistake) else "After ${lastName(puzzle.path)}",
                        subtitle = remember(fix) { model.book.name(puzzle.path)?.name } ?: "Opening",
                        detail = if (mistake != null) "Played in ${counted(fix.count, "game")}" else "Chance missed in ${counted(fix.count, "game")}")
                }
            }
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
