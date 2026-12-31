package com.rashadmb.chess.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.core.Idea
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

/** An answer that must not work, and the piece that guards against it. */
data class Warning(val answer: Move, val guard: Move?)

/** The pieces in the colors of a theme, each drawn once. */
private object Pieces {
    private const val SIZE = 240
    private var shapes: Map<String, List<Path>>? = null
    private val images = HashMap<Pair<Piece, Theme>, ImageBitmap>()

    fun image(piece: Piece, context: Context): ImageBitmap = images.getOrPut(piece to Palette.theme) {
        val all = shapes ?: context.assets.open("pieces.txt").bufferedReader().readLines()
            .associate { line -> line.split('\t').let { it[0] to it.drop(1).map(::path) } }.also { shapes = it }
        val outline = all.getValue(" PNBRQK"[piece.kind!!.number].toString())
        val theme = Palette.theme
        val isWhite = piece.side == Side.WHITE
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val area = Size(SIZE.toFloat(), SIZE.toFloat())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), area) {
            scale(SIZE / 45f, SIZE / 45f, Offset.Zero) {
                for (shape in outline) {
                    drawPath(shape, if (isWhite) theme.whitePiece else theme.blackPiece)
                    drawPath(shape, if (isWhite) theme.whiteLine else theme.blackLine, if (isWhite) 0.6f else 0.5f, Stroke(1.2f, join = StrokeJoin.Round))
                }
                val whole = Path().apply { for (shape in outline) op(this, shape, PathOperation.Union) }
                clipPath(whole) { drawPath(all.getValue("shade")[0], if (isWhite) theme.whiteShade else theme.blackShade, 0.75f) }
            }
        }
        // Keeps the pieces smooth on the small boards in lists.
        bitmap.apply { setHasMipMap(true) }.asImageBitmap()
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

/**
 * [plan] is drawn as numbered arrows, one after the other. Without [onMove], the board is read-only, and
 * [onTouch] tells of taps. One more [good] move gets a soft ring, and one more [bad] move a shake.
 */
@Composable
fun BoardView(
    position: Position,
    side: Side,
    modifier: Modifier = Modifier,
    lastMove: Move? = null,
    arrows: List<Arrow> = emptyList(),
    hint: Square? = null,
    corners: Dp = 6.dp,
    warning: Warning? = null,
    plan: List<Idea> = emptyList(),
    hasNotation: Boolean = false,
    good: Int = 0,
    bad: Int = 0,
    onTouch: (() -> Unit)? = null,
    onMove: ((Move) -> Unit)? = null,
) {
    val context = LocalContext.current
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
            if (item.place.value != target) launch { item.place.animateTo(target, spring(0.7f, 500f)) }
        }
    }

    val touch = if (!isActive) onTouch?.let { Modifier.pointerInput(Unit) { detectTapGestures(onPress = { _ -> it() }) } } ?: Modifier else Modifier.pointerInput(position, side) {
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
        burst.animateTo(1f, tween(350, easing = LinearOutSlowInEasing))
    }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(bad) {
        val isMore = bad > before[1]
        before[1] = bad
        if (isMore) for (x in listOf(-7f, 6f, -4f, 2f, 0f)) shake.animateTo(x, tween(70))
    }

    // Counts up by one with every arrow of the plan.
    val drawn = remember(plan) { Animatable(0f) }
    LaunchedEffect(plan) { if (plan.isNotEmpty()) drawn.animateTo(plan.size.toFloat(), tween(plan.size * 550, easing = LinearEasing)) }
    val measurer = rememberTextMeasurer()

    val targets = remember(position, selected) { selected?.let(position::legalTargets).orEmpty() }
    Canvas(
        modifier.graphicsLayer { translationX = shake.value.dp.toPx() }.aspectRatio(1f).clip(RoundedCornerShape(corners)).semantics { contentDescription = label }.then(touch)
    ) {
        val theme = Palette.theme
        val square = size.width / 8
        for (s in 0..63) {
            val at = corner(s, side) * square
            fun fill(color: Color) = drawRect(color, at, Size(square + 0.5f, square + 0.5f))
            val isMarked = s == lastMove?.from || s == lastMove?.to || s == selected
            val isDark = ((s and 7) + (s shr 3)) % 2 == 0
            fill(if (isDark) (if (isMarked) theme.darkMark else theme.darkSquare) else if (isMarked) theme.lightMark else theme.lightSquare)
            if (hasNotation) {
                val name = TextStyle(if (isDark) theme.lightSquare else lerp(theme.darkSquare, Color.Black, 0.2f), 10.sp, FontWeight.Bold)
                if (at.x == 0f) drawText(measurer, "${(s shr 3) + 1}", at + Offset(2.5.dp.toPx(), 0f), name)
                if (at.y > square * 6.5f) {
                    val text = measurer.measure("${'a' + (s and 7)}", name)
                    drawText(text, topLeft = at + Offset(square - text.size.width - 2.5.dp.toPx(), square - text.size.height))
                }
            }
            if (s == hint) drawRoundRect(theme.accent, at + Offset(square, square) * 0.05f, Size(square, square) * 0.9f, CornerRadius(square * 0.14f), Stroke(square * 0.1f))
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
        if (warning != null) {
            warning.guard?.let { drawGuard(it, side, square) }
            drawArrow(Arrow(warning.answer, theme.bad), side, square)
        }
        for (arrow in arrows) drawArrow(arrow, side, square)
        plan.forEachIndexed { i, idea ->
            val part = ((drawn.value - i) * 1.6f).coerceIn(0f, 1f)
            if (part > 0) drawRoute(idea.route, "${i + 1}", part, side, square, measurer)
        }
        if (burst.value < 1f) drawBurst((corner(burstAt, side) + Offset(0.5f, 0.5f)) * square, square, burst.value)
        val point = dragged
        val held = selected
        if (point != null && held != null) {
            val width = square * 1.5f
            drawPiece(Pieces.image(position[held], context), point - Offset(width / 2, width / 2), width)
        }
    }
}

/** A soft ring that fades around a square. [t] runs from 0 to 1. */
private fun DrawScope.drawBurst(at: Offset, square: Float, t: Float) =
    drawCircle(Palette.theme.good.copy(alpha = 0.6f * (1 - t)), square * (0.46f + 0.14f * t), at, style = Stroke(square * 0.05f))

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
        drawPath(path, arrow.color.copy(alpha = 0.9f))
    }
}

/** A thin line from the piece that guards a square. */
private fun DrawScope.drawGuard(guard: Move, side: Side, square: Float) {
    val from = (corner(guard.from, side) + Offset(0.5f, 0.5f)) * square
    val to = (corner(guard.to, side) + Offset(0.5f, 0.5f)) * square
    val step = (to - from) / (to - from).getDistance() * square
    drawLine(Palette.theme.good, from + step * 0.3f, to - step * 0.12f, square * 0.1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(square * 0.16f, square * 0.12f)))
}

/** An arrow along the squares of [route], as far as [part] of it, with a number in its head. */
private fun DrawScope.drawRoute(route: List<Square>, number: String, part: Float, side: Side, square: Float, measurer: TextMeasurer) {
    val theme = Palette.theme
    val points = route.map { (corner(it, side) + Offset(0.5f, 0.5f)) * square }.toMutableList()
    fun direction(a: Offset, b: Offset) = (b - a) / (b - a).getDistance()
    points[0] += direction(points[0], points[1]) * square * 0.3f
    val last = points.last()
    val along = direction(points[points.size - 2], last)
    val across = Offset(-along.y, along.x)
    val tip = last + along * square * 0.36f
    val base = tip - along * square * 0.62f
    points[points.size - 1] = base + along * square * 0.04f
    // The line grows, and the head follows when it has arrived.
    val shaft = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (point in points.drop(1)) lineTo(point.x, point.y)
    }
    val measure = PathMeasure().apply { setPath(shaft, false) }
    val shown = Path()
    measure.getSegment(0f, measure.length * minOf(1f, part * 1.4f), shown)
    val color = theme.accent.copy(alpha = 0.95f)
    drawPath(shown, color, style = Stroke(square * 0.17f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    val head = ((part - 0.6f) / 0.4f).coerceIn(0f, 1f)
    if (head == 0f) return
    val shape = Path().apply {
        moveTo(tip.x, tip.y)
        for (corner in listOf(base + across * square * 0.36f, base - across * square * 0.36f)) lineTo(corner.x, corner.y)
        close()
    }
    drawPath(shape, theme.accent, head)
    val text = measurer.measure(number, TextStyle(theme.ink, (square * 0.27f).toSp(), FontWeight.Bold))
    drawText(text, topLeft = base + along * square * 0.21f - Offset(text.size.width / 2f, text.size.height / 2f), alpha = head)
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
