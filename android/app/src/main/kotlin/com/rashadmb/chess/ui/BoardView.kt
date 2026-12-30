package com.rashadmb.chess.ui

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.core.Kind
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Piece
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Square
import com.rashadmb.chess.core.label
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.floor
import kotlinx.coroutines.launch

data class Arrow(val move: Move, val color: Color)

/** A piece's way over several squares, with a number at its start. */
data class RouteArrow(val route: List<Square>, val number: Int, val color: Color)

private object Pieces {
    private val images = HashMap<String, ImageBitmap>()

    fun image(piece: Piece, context: Context): ImageBitmap = images.getOrPut(piece.imageName) {
        context.assets.open("${piece.imageName}.png").use(BitmapFactory::decodeStream)
            // Keeps the pieces smooth on the small boards in lists.
            .apply { setHasMipMap(true) }
            .asImageBitmap()
    }
}

/** A piece that keeps its identity while it moves, so that it slides instead of jumping. */
private class Placed(val piece: Piece, val square: Square, val place: Animatable<Offset, *>)

/** Where a square is on the board, in squares from the top left. */
private fun corner(s: Square, side: Side): Offset {
    val file = s and 7
    val rank = s shr 3
    return if (side == Side.WHITE) Offset(file.toFloat(), 7f - rank) else Offset(7f - file, rank.toFloat())
}

/** Without [onMove], the board is read-only. One more [good] move gets a burst, and one more [bad] move a shake. */
@Composable
fun BoardView(
    position: Position,
    side: Side,
    modifier: Modifier = Modifier,
    lastMove: Move? = null,
    arrows: List<Arrow> = emptyList(),
    routes: List<RouteArrow> = emptyList(),
    hint: Square? = null,
    good: Int = 0,
    bad: Int = 0,
    onMove: ((Move) -> Unit)? = null,
) {
    val context = LocalContext.current
    val numbers = rememberTextMeasurer()
    var selected by remember(position) { mutableStateOf<Square?>(null) }
    var dragged by remember(position) { mutableStateOf<Offset?>(null) }
    var pieces by remember(side) { mutableStateOf(place(emptyList(), position, side)) }
    val currentMove by rememberUpdatedState(onMove)
    val isActive = onMove != null
    val label = "Board, ${position.turn.label} to move"

    LaunchedEffect(position, side) {
        val next = place(pieces, position, side)
        pieces = next
        for (item in next) {
            val target = corner(item.square, side)
            if (item.place.targetValue != target) launch { item.place.animateTo(target, spring(0.7f, 500f)) }
        }
    }

    val touch = if (!isActive) Modifier else Modifier.pointerInput(position, side) {
        fun square(p: Offset): Square? {
            val x = floor(p.x / size.width * 8).toInt()
            val y = floor(p.y / size.width * 8).toInt()
            if (x !in 0..7 || y !in 0..7) return null
            return if (side == Side.WHITE) (7 - y) * 8 + x else y * 8 + 7 - x
        }
        // Handles both dragging a piece, and tapping it and then its destination.
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            val start = square(down.position)
            val wasSelected = selected == start
            val onPiece = start != null && position[start].belongsTo(position.turn)
            if (onPiece) selected = start
            var last = down.position
            var isPressed = true
            while (isPressed) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                last = change.position
                isPressed = change.pressed
                change.consume()
                if (onPiece && (dragged != null || (last - down.position).getDistance() > viewConfiguration.touchSlop)) dragged = last
            }
            val moved = dragged != null
            dragged = null
            val from = selected ?: return@awaitEachGesture
            val end = square(last)
            if (end == from) {
                if (!moved && wasSelected) selected = null
            } else if (end != null && end in position.legalTargets(from)) {
                val promotes = position[from].kind == Kind.PAWN && (end shr 3 == 0 || end shr 3 == 7)
                selected = null
                currentMove?.invoke(Move(from, end, if (promotes) Kind.QUEEN else null))
            } else if (!moved) {
                selected = null
            }
        }
    }

    val haptics = LocalHapticFeedback.current
    LaunchedEffect(selected) { if (selected != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    val burst = remember { Animatable(1f) }
    var burstAt by remember { mutableStateOf(0) }
    val before = remember { intArrayOf(good, bad) }
    LaunchedEffect(good) {
        val isMore = good > before[0]
        before[0] = good
        // The opponent may have answered already.
        val at = lastMove?.to?.takeIf { isMore && position[it].belongsTo(side) } ?: return@LaunchedEffect
        burstAt = at
        burst.snapTo(0f)
        burst.animateTo(1f, tween(550, easing = LinearOutSlowInEasing))
    }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(bad) {
        val isMore = bad > before[1]
        before[1] = bad
        if (isMore) for (x in listOf(-7f, 6f, -4f, 2f, 0f)) shake.animateTo(x, tween(70))
    }

    val targets = remember(position, selected) { selected?.let(position::legalTargets).orEmpty() }
    Canvas(
        modifier.graphicsLayer { translationX = shake.value.dp.toPx() }.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).semantics { contentDescription = label }.then(touch)
    ) {
        val square = size.width / 8
        for (s in 0..63) {
            val at = corner(s, side) * square
            fun fill(color: Color) = drawRect(color, at, Size(square + 0.5f, square + 0.5f))
            fill(if (((s and 7) + (s shr 3)) % 2 == 0) Palette.darkSquare else Palette.lightSquare)
            if (s == lastMove?.from || s == lastMove?.to || s == selected) fill(Color(0x73FFC94A))
            if (s == hint) fill(Palette.hint.copy(alpha = 0.75f))
        }
        for (item in pieces) {
            if (dragged != null && item.square == selected) continue
            drawPiece(Pieces.image(item.piece, context), item.place.value * square, square)
        }
        for (s in targets) {
            val center = (corner(s, side) + Offset(0.5f, 0.5f)) * square
            if (position[s].isEmpty) {
                drawCircle(Color(0x40000000), square * 0.16f, center)
            } else {
                drawCircle(Color(0x40000000), square * 0.46f, center, style = Stroke(square * 0.08f))
            }
        }
        for (arrow in arrows) drawArrow(arrow, side, square)
        for (route in routes) drawRoute(route, side, square, numbers)
        if (burst.value < 1f) drawBurst((corner(burstAt, side) + Offset(0.5f, 0.5f)) * square, square, burst.value)
        val point = dragged
        val held = selected
        if (point != null && held != null) {
            val width = square * 1.5f
            drawPiece(Pieces.image(position[held], context), point - Offset(width / 2, width / 2), width)
        }
    }
}

/** A ring and rays that fly off a square. [t] runs from 0 to 1. */
private fun DrawScope.drawBurst(at: Offset, square: Float, t: Float) {
    drawCircle(Palette.brand.copy(alpha = 1 - t), square * (0.35f + 0.5f * t), at, style = Stroke(square * 0.12f * (1 - t)))
    for (i in 0..7) rotate(i * 45f + 22, at) {
        val near = square * (0.42f + 0.55f * t)
        drawLine(
            (if (i % 2 == 0) Palette.brand else Palette.paper).copy(alpha = 1 - t * t), at - Offset(0f, near), at - Offset(0f, near + square * 0.26f * (1 - t)),
            square * 0.07f, StrokeCap.Round)
    }
}

private fun DrawScope.drawPiece(image: ImageBitmap, at: Offset, width: Float) = drawImage(
    image,
    dstOffset = IntOffset(Math.round(at.x), Math.round(at.y)),
    dstSize = IntSize(Math.round(width), Math.round(width)))

private fun DrawScope.drawArrow(arrow: Arrow, side: Side, square: Float) {
    val from = (corner(arrow.move.from, side) + Offset(0.5f, 0.5f)) * square
    val to = (corner(arrow.move.to, side) + Offset(0.5f, 0.5f)) * square
    val length = (to - from).getDistance()
    val width = square * 0.2f
    val head = width * 2
    val path = Path().apply {
        moveTo(width, -width / 2)
        lineTo(length - head, -width / 2)
        lineTo(length - head, -width * 1.2f)
        lineTo(length, 0f)
        lineTo(length - head, width * 1.2f)
        lineTo(length - head, width / 2)
        lineTo(width, width / 2)
        close()
    }
    withTransform({
        translate(from.x, from.y)
        rotate((atan2(to.y - from.y, to.x - from.x) * 180 / PI).toFloat(), Offset.Zero)
    }) {
        drawPath(path, arrow.color.copy(alpha = 0.8f))
    }
}

private fun DrawScope.drawRoute(arrow: RouteArrow, side: Side, square: Float, numbers: TextMeasurer) {
    val stops = arrow.route.map { (corner(it, side) + Offset(0.5f, 0.5f)) * square }
    fun direction(a: Offset, b: Offset) = (b - a) / (b - a).getDistance()
    // Starts beside the piece and ends with a head on the last square.
    val start = stops[0] + direction(stops[0], stops[1]) * (square * 0.36f)
    val way = direction(if (stops.size > 2) stops[stops.size - 2] else start, stops.last())
    val across = Offset(-way.y, way.x)
    val neck = stops.last() - way * (square * 0.26f)
    val line = Path().apply {
        moveTo(start.x, start.y)
        for (stop in stops.subList(1, stops.size - 1)) lineTo(stop.x, stop.y)
        lineTo(neck.x, neck.y)
    }
    val head = Path().apply {
        for ((i, p) in listOf(stops.last() + way * (square * 0.14f), neck + across * (square * 0.27f), neck - across * (square * 0.27f)).withIndex()) {
            if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
        close()
    }
    drawPath(line, arrow.color, style = Stroke(square * 0.17f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(head, arrow.color)
    val badge = stops[0] + Offset(-0.29f, 0.28f) * square
    drawCircle(Color.White, square * 0.22f, badge)
    drawCircle(arrow.color, square * 0.185f, badge)
    val text = numbers.measure("${arrow.number}", TextStyle(Color.White, (square * 0.26f).toSp(), FontWeight.Bold))
    drawText(text, topLeft = badge - Offset(text.size.width / 2f, text.size.height / 2f))
}

/** Matches the new position with the pieces on screen: first those that stayed, then those that moved. */
private fun place(old: List<Placed>, position: Position, side: Side): List<Placed> {
    val (kept, loose) = old.partition { position[it.square] == it.piece }
    val result = kept.toMutableList()
    val free = loose.toMutableList()
    val taken = kept.mapTo(HashSet()) { it.square }
    for (s in 0..63) {
        if (position[s].isEmpty || s in taken) continue
        val item = free.firstOrNull { it.piece == position[s] }
        free.remove(item)
        result.add(Placed(position[s], s, item?.place ?: Animatable(corner(s, side), Offset.VectorConverter)))
    }
    return result
}
