package com.rashadmb.chess.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.PlaceDrawing
import com.rashadmb.chess.core.signName
import kotlin.random.Random

/** Where the places stand, on a map of 390 by 640: the most played one is the biggest, at the start of the path. */
private val SPOTS = listOf(
    Triple(112f, 536f, 88f), Triple(284f, 410f, 74f), Triple(108f, 306f, 64f), Triple(288f, 208f, 56f), Triple(112f, 122f, 48f), Triple(276f, 52f, 36f))
private const val WIDTH = 390f
private const val HEIGHT = 640f

/** The openings the player is at most often, as places along a path. */
@Composable
fun MapView(model: AppModel, nav: Navigator) {
    Box(Modifier.fillMaxSize()) {
        Land(Modifier.fillMaxSize())
        Column {
            MainBar(model, Color.Transparent) { Status(model) }
            val map = model.map
            if (map == null || map.stops.isEmpty()) {
                NoGames(model)
                return
            }
            // The places appear one after the other, but only when the app starts.
            var hasAppeared by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(Unit) { hasAppeared = true }
            val wasShown = remember { hasAppeared }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val x = maxWidth / WIDTH
                val y = maxHeight / HEIGHT
                val scale = minOf(x, y)
                val spots = SPOTS.take(map.stops.size) + listOfNotNull(map.nearby?.let { if (map.stops.size < 5) SPOTS[map.stops.size].copy(third = 40f) else SPOTS[5] })
                Trail(spots, Modifier.fillMaxSize())
                map.stops.forEachIndexed { index, stop ->
                    val games = counted(stop.games, "game")
                    Place(
                        signName(stop.name), "${stop.name}, $games", model.places!!.of(stop.name), spots[index], x, y, scale, index.takeIf { !wasShown },
                        lights = if (stop.isLit) stop.score else 0.0, known = stop.known, isDark = !stop.isLit,
                    ) { from -> nav.visit(OpeningState(stop.side, stop.name), from) }
                }
                map.nearby?.let { nearby ->
                    Place(
                        signName(nearby.name), "${nearby.name}, new for you", model.places!!.of(nearby.name), spots.last(), x, y, scale,
                        map.stops.size.takeIf { !wasShown }, lights = 0.08, known = 0.0, isDark = true,
                    ) { nav.open(nearby.side, nearby.path) }
                }
                if (map.others > 0) Others(scale) { nav.open(Screen.Others(map.stops.map { it.name })) }
            }
        }
    }
}

/** What the app is busy with, or why it can't be. */
@Composable
private fun Status(model: AppModel) {
    val text = when {
        model.syncError != null -> model.syncError!!
        model.gameCount == 0 -> return
        model.unchecked > 0 -> "Checking ${counted(model.unchecked, "move")}"
        model.extending != null -> "Extending lines, ${model.extending!!.done} of ${model.extending!!.total}"
        else -> return
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Palette.dim, maxLines = 2)
}

@Composable
private fun BoxScope.Place(
    name: String, description: String, drawing: PlaceDrawing, spot: Triple<Float, Float, Float>, x: Dp, y: Dp, scale: Dp, order: Int?,
    lights: Double, known: Double, isDark: Boolean, onOpen: (Rect) -> Unit,
) {
    val radius = scale * spot.third * 0.98f
    val shown = remember { Animatable(if (order == null) 1f else 0f) }
    LaunchedEffect(Unit) { if (order != null) shown.animateTo(1f, tween(420, 80 * order, FastOutSlowInEasing)) }
    val share by animateFloatAsState(known.toFloat(), tween(900), label = "known")
    var picture by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val open = { onOpen(picture?.takeIf { it.isAttached }?.boundsInRoot() ?: Rect.Zero) }
    Column(
        Modifier
            .align(Alignment.TopStart)
            .layout { measurable, constraints ->
                // The middle of the picture sits on the spot, whatever the length of the name.
                val item = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                layout(0, 0) { item.place((x * spot.first).roundToPx() - item.width / 2, ((y * spot.second) - radius).roundToPx()) }
            }
            .graphicsLayer {
                alpha = shown.value
                translationY = (1 - shown.value) * 14.dp.toPx()
                scaleX = 0.9f + 0.1f * shown.value
                scaleY = scaleX
            }
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = open)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick {
                    open()
                    true
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(radius * 2).drawBehind {
            val width = 5.dp.toPx()
            val area = Size(size.width - width, size.height - width)
            val at = Offset(width / 2, width / 2)
            drawCircle(Palette.night)
            drawArc(Palette.ring, 0f, 360f, false, at, area, style = Stroke(width))
            if (share > 0) drawArc(Palette.brand, -90f, 360 * share, false, at, area, style = Stroke(width))
        }.padding(9.dp)) {
            Scene(
                drawing, lights, Modifier.fillMaxSize().onGloballyPositioned { picture = it }.clip(CircleShape), drawing.round, isDark)
        }
        Sign(name, Modifier.offset(y = (-14).dp), if (spot.third < 60) 13.sp else 15.sp, isDark)
    }
}

/** The one sign that leads to everything else. */
@Composable
private fun BoxScope.Others(scale: Dp, onOpen: () -> Unit) = Box(
    Modifier.align(Alignment.BottomEnd).padding(end = 18.dp).clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onOpen)
        .drawBehind {
            drawRect(Palette.wood, Offset(size.width - 38.dp.toPx(), 4.dp.toPx()), Size(7.dp.toPx(), size.height))
        }
        .padding(top = 14.dp, bottom = maxOf(scale * 34, 20.dp))
) {
    Text(
        "Others",
        Modifier.drawBehind {
            val point = 11.dp.toPx()
            drawPath(Path().apply {
                lineTo(size.width - point, 0f)
                lineTo(size.width, size.height / 2)
                lineTo(size.width - point, size.height)
                lineTo(0f, size.height)
                close()
            }, Palette.paper)
        }.padding(16.dp, 9.dp, 24.dp, 10.dp),
        color = Palette.ink, fontFamily = signFont, fontSize = 16.sp)
}

/** The path between the places. Now and then a light walks along it. */
@Composable
private fun Trail(spots: List<Triple<Float, Float, Float>>, modifier: Modifier) {
    val clock = LocalClock.current
    Canvas(modifier) {
        val points = spots.map { Offset(it.first / WIDTH * size.width, it.second / HEIGHT * size.height) }
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            for ((a, b) in points.zipWithNext()) {
                val bend = (a.y - b.y) * 0.75f
                cubicTo(a.x, a.y - bend, b.x, b.y + bend, b.x, b.y)
            }
        }
        val measure = PathMeasure().apply { setPath(path, false) }
        val step = 11.dp.toPx()
        val walker = (clock.value / 9f % 1.4f) * measure.length
        var at = 0f
        while (at < measure.length) {
            val near = (1 - kotlin.math.abs(at - walker) / (step * 4)).coerceIn(0f, 1f)
            drawCircle(Color(0xFFF6E3BB), (1.75f + near * 1.6f).dp.toPx(), measure.getPosition(at), 0.5f + near * 0.5f)
            at += step
        }
    }
}

private val trees = listOf(
    Triple(206f, 170f, 0.7f), Triple(222f, 178f, 0.6f), Triple(24f, 262f, 0.8f), Triple(368f, 336f, 0.9f), Triple(352f, 344f, 0.7f), Triple(188f, 396f, 0.9f),
    Triple(206f, 404f, 0.7f), Triple(22f, 452f, 1f), Triple(356f, 540f, 1f), Triple(214f, 560f, 1.1f), Triple(196f, 570f, 0.8f))

/** Hills under a starry sky. */
@Composable
fun Land(modifier: Modifier) = Canvas(modifier) {
    drawRect(Palette.night)
    val x = size.width / 390
    val y = size.height / 780
    val random = Random(3)
    repeat(34) {
        drawCircle(
            Color.White, (0.5f + random.nextFloat() * 1.1f).dp.toPx(), Offset(random.nextFloat() * size.width, random.nextFloat() * 150 * y),
            0.3f + random.nextFloat() * 0.6f)
    }
    fun DrawScope.hill(color: Color, top: Float, first: Offset, middle: Offset, end: Float) = drawPath(Path().apply {
        moveTo(0f, top * y)
        quadraticTo(first.x * x, first.y * y, middle.x * x, middle.y * y)
        // Goes on as smoothly as it came.
        quadraticTo((2 * middle.x - first.x) * x, (2 * middle.y - first.y) * y, 390 * x, end * y)
        lineTo(390 * x, size.height)
        lineTo(0f, size.height)
        close()
    }, color)
    hill(Color(0xFF1A2744), 150f, Offset(90f, 100f), Offset(200f, 138f), 110f)
    hill(Color(0xFF1E2D4E), 310f, Offset(120f, 250f), Offset(230f, 298f), 280f)
    hill(Color(0xFF223458), 480f, Offset(100f, 420f), Offset(220f, 466f), 450f)
    hill(Color(0xFF273B62), 640f, Offset(140f, 590f), Offset(250f, 630f), 610f)
    for ((left, top, scale) in trees) drawPath(Path().apply {
        val s = scale * x
        moveTo(left * x, top * y)
        relativeLineTo(11 * s, 34 * s)
        relativeLineTo(-22 * s, 0f)
        close()
    }, Color(0xFF152138))
}
