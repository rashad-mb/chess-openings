package com.rashadmb.chess.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Branch
import com.rashadmb.chess.core.Course
import com.rashadmb.chess.core.Lesson
import com.rashadmb.chess.core.LineMap
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.pretty
import com.rashadmb.chess.core.startsWith
import com.rashadmb.chess.core.variation
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.delay

/** Where the player is in their lines. */
class LinesState {
    var side by mutableStateOf(Side.WHITE)
        private set
    var path by mutableStateOf(emptyList<Move>())
        private set

    /** How many of the most played moves are left out, to see the rarer ones. */
    var skipped by mutableIntStateOf(0)

    fun show(side: Side) {
        this.side = side
        go(emptyList())
    }

    fun go(path: List<Move>) {
        this.path = path
        skipped = 0
    }

    /** One move back. False at the start. */
    fun back(): Boolean {
        if (path.isEmpty()) return false
        go(path.dropLast(1))
        return true
    }
}

private fun grouped(n: Int) = NumberFormat.getIntegerInstance(Locale.ENGLISH).format(n)

/** All lines the player has had or learned. The layout is the same at every position; only what is in it changes. */
@Composable
fun TreeTab(model: AppModel, state: LinesState, onGames: () -> Unit, toBoard: () -> Unit, onLearn: (Course, Lesson?) -> Unit) = Column(Modifier.fillMaxSize()) {
    TopRow(model) {
        Segments(Side.entries.map { it to it.label }, state.side, Modifier.weight(1f), state::show)
        if (model.username.isNotEmpty()) IconButton(onGames) { Icon(Icons.Outlined.History, "My games", tint = Palette.theme.dim) }
    }
    val learned = remember(model.courses, model.learning, state.side) { model.learned(state.side) }
    val planned = remember(model.courses, model.learning, model.gaps, state.side) { model.planned(state.side) }
    if (model.gameCount == 0 && learned.isEmpty() && model.username.isNotEmpty()) {
        NoGames(model)
        return
    }
    val side = state.side
    val path = state.path
    val names = remember(model.names(side), path) { model.names(side).all(path) }
    val tally = remember(model.tree(side), path) { model.tree(side)[path.position.key]?.tally }
    // Another filter can leave no games here.
    val isThere = tally != null || path.isEmpty() || (learned + planned).any { it.startsWith(path) }
    LaunchedEffect(isThere) { if (!isThere) state.go(emptyList()) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val square = minOf((maxWidth - 38.dp) / 2, maxHeight * 0.27f)
        Column {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(end = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Strip(path, Modifier.weight(1f), state::go)
                if (model.gameCount > 0) MainButton("Train") {
                    model.train(Branch(side, path, names.firstOrNull() ?: side.label))
                    toBoard()
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                SmallBoard(model, side, path, Modifier.size(square))
                model.places?.let { places ->
                    Crossfade(remember(names) { places.of(names) }, animationSpec = tween(400), label = "place") {
                        Scene(it, Modifier.size(square).clip(RoundedCornerShape(12.dp)))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(62.dp).padding(16.dp, 9.dp, 16.dp, 0.dp), Arrangement.spacedBy(14.dp)) {
                Field("Opening", names.firstOrNull() ?: "All openings", Modifier.weight(1f))
                if (model.gameCount > 0) Field("Games", grouped(tally?.total ?: 0), Modifier.width(62.dp))
                if (model.gameCount > 0) Field("Won", tally?.takeIf { it.total > 0 }?.percent ?: "", Modifier.width(52.dp))
            }
            Branches(model, state, learned, planned, Modifier.weight(1f).fillMaxWidth().padding(18.dp, 6.dp, 14.dp, 0.dp))
            Hint(model, side, path, Modifier.fillMaxWidth().height(50.dp).padding(start = 18.dp, end = 14.dp), onLearn)
        }
    }
}

/** What there is to know about the position, and the way to learn more. Keeps its place when there is nothing to say. */
@Composable
private fun Hint(model: AppModel, side: Side, path: List<Move>, modifier: Modifier, onLearn: (Course, Lesson?) -> Unit) =
    Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        val sign = remember(side, path, model.learning, model.holes, model.gaps, model.courses) { model.sign(side, path) } ?: return@Row
        if (sign is AppModel.Sign.Mistake || sign is AppModel.Sign.NoAnswer) Box(Modifier.size(7.dp).background(Palette.theme.bad, CircleShape))
        Text(
            when (sign) {
                is AppModel.Sign.Mistake -> "Leads to a mistake you repeat"
                is AppModel.Sign.NoAnswer -> "No steady answer to ${sign.gap.path.dropLast(1).position.pretty(sign.gap.path.last())}. Try the ${sign.gap.course.name}."
                is AppModel.Sign.Left -> "You learned ${sign.san} here"
                is AppModel.Sign.Learn -> sign.course.name
            }, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = Palette.theme.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        when (sign) {
            is AppModel.Sign.NoAnswer -> MainButton("Learn it") { onLearn(sign.gap.course, sign.gap.lesson) }
            is AppModel.Sign.Learn -> MainButton("Learn", isQuiet = true) { onLearn(sign.course, null) }
            is AppModel.Sign.Left -> MainButton("Repeat", isQuiet = true) { onLearn(sign.course, sign.lesson) }
            is AppModel.Sign.Mistake -> {}
        }
    }

@Composable
private fun Field(name: String, value: String, modifier: Modifier) = Column(modifier) {
    Text(name, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.theme.dim)
    Text(value, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** The board follows the moves one by one, and then shows where the player goes wrong. */
@Composable
private fun SmallBoard(model: AppModel, side: Side, path: List<Move>, modifier: Modifier) = key(side) {
    var shown by remember { mutableStateOf(path) }
    var isSettled by remember { mutableStateOf(true) }
    LaunchedEffect(path) {
        if (shown == path) return@LaunchedEffect
        isSettled = false
        val isDeeper = path.size > shown.size && path.subList(0, shown.size) == shown
        if (isDeeper) while (shown.size < path.size) {
            shown = path.take(shown.size + 1)
            delay(230)
        } else {
            shown = path
            delay(230)
        }
        isSettled = true
    }
    val position = remember(shown) { shown.position }
    val mistake = remember(shown, model.holes, model.mistakes) {
        model.mistakes(side, shown).firstOrNull { it.path.size == shown.size }
    }?.takeIf { isSettled }?.move
    BoardView(position, side, modifier, shown.lastOrNull(), listOfNotNull(mistake?.let { Arrow(it, Palette.theme.bad) }), corners = 12.dp)
}

private val CHIP = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold)

/** A move in the color of the side that makes it. Null is the start. */
@Composable
private fun Chip(text: String, mover: Side?, isSelected: Boolean, modifier: Modifier = Modifier, height: Dp = 30.dp, onClick: () -> Unit) {
    val theme = Palette.theme
    val face = when (mover) {
        null -> theme.raised
        Side.WHITE -> theme.whitePiece
        Side.BLACK -> theme.blackPiece
    }
    Box(
        modifier.pressable(onClick = onClick).height(height).clip(RoundedCornerShape(9.dp)).background(face)
            .then(
                if (isSelected) Modifier.border(2.dp, theme.accent, RoundedCornerShape(9.dp))
                else if (mover == Side.BLACK) Modifier.border(1.5.dp, theme.blackLine, RoundedCornerShape(9.dp)) else Modifier)
            .padding(horizontal = 10.dp),
        Alignment.Center,
    ) { Text(text, style = CHIP, color = if (mover == Side.WHITE) theme.ink else theme.text, maxLines = 1, softWrap = false) }
}

/** The moves so far. A tap goes back to one. */
@Composable
private fun Strip(path: List<Move>, modifier: Modifier, onGo: (List<Move>) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(path, scroll.maxValue) { scroll.animateScrollTo(scroll.maxValue) }
    Row(modifier.horizontalScroll(scroll).padding(start = 14.dp, end = 4.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        Chip("Start", null, path.isEmpty()) { onGo(emptyList()) }
        var position = Position.START
        path.forEachIndexed { i, move ->
            if (i % 2 == 0) Text("${i / 2 + 1}", Modifier.padding(start = 5.dp), fontSize = 13.sp, color = Palette.theme.faint)
            Chip(position.san(move), position.turn, i == path.lastIndex) { onGo(path.take(i + 1)) }
            position = position.after(move)
        }
    }
}

private val GLIDE = CubicBezierEasing(0.2f, 0.7f, 0.25f, 1f)

/**
 * What was played next, two moves deep. Thicker branches are played more often, and what the player learned has the color of
 * the app. Dashed is what there is to learn next. A red dot leads to a mistake they repeat, or to a move they have no answer to.
 */
@Composable
private fun Branches(model: AppModel, state: LinesState, learned: List<List<Move>>, planned: List<List<Move>>, modifier: Modifier) = BoxWithConstraints(modifier) {
    val theme = Palette.theme
    val side = state.side
    val path = state.path
    val room = (maxHeight / 43.dp).toInt().coerceIn(5, 8)
    val map = remember(model.tree(side), model.names(side), path, state.skipped, room, learned, planned) {
        LineMap.of(model.tree(side), model.names(side), path, room, state.skipped, learned, planned)
    }
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val rowHeight = maxHeight / maxOf(room, map.rows)
    val top = (maxHeight - rowHeight * map.rows) / 2
    val columns = listOf(0.dp, maxWidth * 0.3f, maxWidth * 0.66f)
    val height = 27.dp
    fun middle(node: LineMap.Node) = if (node.depth == 0) maxHeight / 2 else top + rowHeight * (node.row.toFloat() + 0.5f)

    class Label(val text: String, val mover: Side?, val width: Dp, val count: String, val countWidth: Dp)
    val labels = remember(map, density) {
        fun width(text: String, style: TextStyle) = with(density) { measurer.measure(text, style).size.width.toDp() }
        val step = map.nodes.count { it.depth == 1 && it.move != null }
        map.nodes.map { node ->
            val more = node.more
            if (more != null) {
                val text = if (more > 0) "$more rarer" else "Most played"
                Label(text, null, width(text, COUNT), "", 0.dp) to step
            } else {
                val before = node.path.dropLast(1).position
                val text = node.path.lastOrNull()?.let(before::san) ?: "Start"
                val count = if (node.depth == 0) "" else if (node.tally.total == 0) "" else grouped(node.tally.total)
                Label(text, if (node.path.isEmpty()) null else before.turn, width(text, CHIP) + 21.dp, count, if (count.isEmpty()) 0.dp else width(count, COUNT)) to step
            }
        }
    }

    // What doesn't glide fades in once the moves are nearly there.
    val shown = remember(side) { Animatable(1f) }
    var drawn by remember(side) { mutableStateOf(map) }
    LaunchedEffect(map) {
        if (drawn === map) return@LaunchedEffect
        drawn = map
        shown.snapTo(0f)
        shown.animateTo(1f, tween(200, 150))
    }
    val isNew = drawn !== map

    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = if (isNew) 0f else shown.value }) {
        map.nodes.forEachIndexed { i, node ->
            val parent = node.parent ?: return@forEachIndexed
            val label = labels[parent].first
            val from = map.nodes[parent]
            val a = Offset((columns[from.depth] + label.width + if (label.count.isEmpty()) 2.dp else label.countWidth + 11.dp).toPx(), middle(from).toPx())
            val b = Offset(columns[node.depth].toPx() - 3.dp.toPx(), middle(node).toPx())
            val center = (a.x + b.x) / 2
            val share = sqrt(node.tally.total.toFloat() / maxOf(1, map.nodes[0].tally.total))
            val width = if (node.more != null) 1.5f else (10 * share).coerceIn(1.5f, 9f)
            drawPath(
                Path().apply {
                    moveTo(a.x, a.y)
                    cubicTo(center, a.y, center, b.y, b.x, b.y)
                },
                if (node.isLearned || node.isNext) theme.accent else theme.branch,
                style = Stroke(
                    (if (node.isLearned) maxOf(width, 3f) else width).dp.toPx(), cap = StrokeCap.Round,
                    pathEffect = if (node.isNext && !node.isLearned) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 6.dp.toPx())) else null))
        }
    }
    map.nodes.forEachIndexed { i, node ->
        val (label, step) = labels[i]
        val x = columns[node.depth]
        val y = middle(node)
        key(side, if (node.more != null) "more" else node.path) {
            val left by animateFloatAsState(x.value, tween(280, easing = GLIDE), label = "x")
            val center by animateFloatAsState(y.value, tween(280, easing = GLIDE), label = "y")
            val appeared = remember { Animatable(if (shown.value == 1f && !isNew) 1f else 0f) }
            LaunchedEffect(Unit) { appeared.animateTo(1f, tween(200, 120)) }
            if (node.more != null) {
                Text(
                    label.text,
                    Modifier.offset(x, y - 16.dp).alpha(appeared.value).pressable { state.skipped = if (node.more > 0) state.skipped + step else 0 }
                        .padding(vertical = 6.dp),
                    style = COUNT, color = theme.dim, maxLines = 1, softWrap = false)
            } else {
                Box(Modifier.offset(left.dp, center.dp - height / 2).alpha(appeared.value)) {
                    Chip(label.text, label.mover, node.depth == 0, Modifier.width(label.width), height) { if (node.depth > 0) state.go(node.path) }
                    if (node.depth > 0 && (model.hasHole(side, node.path) || model.gaps[side].orEmpty().any { it.path.startsWith(node.path) })) Box(
                        Modifier.align(Alignment.TopEnd).offset(4.dp, (-4).dp).size(11.dp).background(theme.background, CircleShape).padding(2.dp)
                            .background(theme.bad, CircleShape).semantics { contentDescription = "Needs work" })
                }
            }
        }
        if (node.depth > 0 && node.move != null) {
            val fading = Modifier.graphicsLayer { alpha = if (isNew) 0f else shown.value }
            Text(label.count, Modifier.offset(x + label.width + 7.dp, y - 9.dp).then(fading), style = COUNT, color = theme.dim, maxLines = 1, softWrap = false)
            if (node.name != null) Text(
                node.name.variation, Modifier.offset(x, y + 15.dp).widthIn(max = if (node.depth == 1) maxWidth * 0.32f else maxWidth * 0.34f + 12.dp).then(fading)
                    .background(theme.background),
                fontSize = 11.5.sp, lineHeight = 13.sp, color = theme.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Spacer(Modifier)
}

private val COUNT = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
