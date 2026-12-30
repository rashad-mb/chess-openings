package com.rashadmb.chess.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.R
import com.rashadmb.chess.core.PlaceDrawing
import com.rashadmb.chess.core.PlaceDrawing.Item
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.tan

val signFont = FontFamily(Font(R.font.young_serif))

/** Seconds that all drawings move by. Stands still where nothing moves, and when animations are turned off. */
val LocalClock = compositionLocalOf<State<Float>> { mutableFloatStateOf(0f) }

/** Thirty pictures a second are enough for clouds and windmills, and keep the phone cool. */
@Composable
fun rememberClock(): State<Float> {
    val clock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor ?: 1f
        if (scale == 0f) return@LaunchedEffect
        var start = -1L
        while (true) withInfiniteAnimationFrameMillis {
            if (start < 0) start = it
            val now = (it - start) / 1000f
            if (now - clock.floatValue >= 0.03f) clock.floatValue = now
        }
    }
    return clock
}

/** The paths and paints of one drawing, made once. */
private class Art(drawing: PlaceDrawing) {
    sealed interface Part
    class Shape(val path: Path, val brush: Brush, val opacity: Float, val width: Float?) : Part
    class Window(val number: Int, val path: Path) : Part
    class Shine(val number: Int, val opacity: Float, val path: Path) : Part
    class Group(val item: Item.Group, val matrix: Matrix?, val clip: Path?, val parts: List<Part>) : Part

    val parts = drawing.items.map(::part)
    val windows = drawing.windows

    private fun part(item: Item): Part = when (item) {
        is Item.Shape -> Shape(path(item.path), brush(item.paint), item.opacity, item.width)
        is Item.Window -> Window(item.number, path(item.path))
        is Item.Shine -> Shine(item.number, item.opacity, path(item.path))
        is Item.Group -> Group(item, matrix(item.matrix), item.clip?.let(::path), item.items.map(::part))
    }

    private fun matrix(m: List<Float>) = if (m == listOf(1f, 0f, 0f, 1f, 0f, 0f)) null else Matrix().apply {
        this[0, 0] = m[0]
        this[0, 1] = m[1]
        this[1, 0] = m[2]
        this[1, 1] = m[3]
        this[3, 0] = m[4]
        this[3, 1] = m[5]
    }

    private fun brush(paint: PlaceDrawing.Paint): Brush {
        val stops = paint.stops.map { (at, color) -> at to Color(color) }
        if (paint.ends.isEmpty()) return SolidColor(stops[0].second)
        val (x1, y1, x2, y2) = paint.ends
        return Brush.linearGradient(*stops.toTypedArray(), start = Offset(x1, y1), end = Offset(x2, y2))
    }

    /** Reads a path of M, L, C and Z with absolute numbers. */
    private fun path(text: String) = Path().apply {
        val n = FloatArray(6)
        var at = 0
        while (at < text.length) {
            val command = text[at++]
            var count = 0
            while (at < text.length && !text[at].isLetter()) {
                var end = at
                while (end < text.length && text[end] != ' ' && !text[end].isLetter()) end++
                if (end > at) n[count++] = text.substring(at, end).toFloat()
                at = if (end < text.length && text[end] == ' ') end + 1 else end
            }
            when (command) {
                'M' -> moveTo(n[0], n[1])
                'L' -> lineTo(n[0], n[1])
                'C' -> cubicTo(n[0], n[1], n[2], n[3], n[4], n[5])
                'Z' -> close()
            }
        }
    }

    companion object {
        private val all = HashMap<PlaceDrawing, Art>()
        fun of(drawing: PlaceDrawing) = all.getOrPut(drawing) { Art(drawing) }
    }
}

private val lit = SolidColor(Color(0xFFFFD384))
private val unlit = SolidColor(Color(0xFF120B14))

private fun DrawScope.draw(part: Art.Part, lights: Int, seconds: Float, opacity: Float = 1f) {
    when (part) {
        is Art.Shape -> if (part.width == null) drawPath(part.path, part.brush, part.opacity * opacity)
        else drawPath(part.path, part.brush, part.opacity * opacity, Stroke(part.width, cap = StrokeCap.Round))
        is Art.Window -> if (part.number < lights) drawPath(part.path, lit, opacity) else drawPath(part.path, unlit, 0.7f * opacity)
        is Art.Shine -> if (part.number < lights) drawPath(part.path, lit, part.opacity * opacity)
        is Art.Group -> {
            val frame = part.item.frame(seconds)
            if (frame.opacity <= 0.01f) return
            withTransform({
                part.matrix?.let(::transform)
                translate(part.item.pivotX + frame.x, part.item.pivotY + frame.y)
                rotate(frame.degrees, Offset.Zero)
                if (frame.skew != 0f) transform(Matrix().apply { this[1, 0] = tan(Math.toRadians(frame.skew.toDouble())).toFloat() })
                scale(frame.scaleX, frame.scaleY, Offset.Zero)
                translate(-part.item.pivotX, -part.item.pivotY)
            }) {
                val all = { for (child in part.parts) draw(child, lights, seconds, opacity * frame.opacity) }
                if (part.clip != null) clipPath(part.clip) { all() } else all()
            }
        }
    }
}

/** A drawing that fills its space with the [part] of the picture that fits best. [lights] is the share of lit windows. */
@Composable
fun Scene(drawing: PlaceDrawing, lights: Double, modifier: Modifier = Modifier, part: Rect = drawing.best, isDark: Boolean = false) {
    val clock = LocalClock.current
    Box(modifier.clipToBounds().drawWithCache {
        val art = Art.of(drawing)
        val count = (art.windows * lights).roundToInt()
        val scale = maxOf(size.width / part.width, size.height / part.height)
        val corner = Offset(size.width / 2, size.height / 2) - part.center * scale
        fun DrawScope.placed(block: DrawScope.() -> Unit) = withTransform({
            translate(corner.x, corner.y)
            scale(scale, scale, Offset.Zero)
        }, block)
        fun picture(parts: List<Art.Part>): ImageBitmap {
            val image = ImageBitmap(maxOf(1, ceil(size.width).toInt()), maxOf(1, ceil(size.height).toInt()))
            CanvasDrawScope().draw(this, layoutDirection, Canvas(image), size) { placed { for (item in parts) draw(item, count, 0f) } }
            return image
        }
        // What stands still is drawn once and kept.
        val layers = ArrayList<Any>()
        if (isDark) {
            layers.add(picture(art.parts))
        } else {
            var still = ArrayList<Art.Part>()
            for (item in art.parts) {
                if (item !is Art.Group) {
                    still.add(item)
                    continue
                }
                if (still.isNotEmpty()) layers.add(picture(still))
                still = ArrayList()
                layers.add(item)
            }
            if (still.isNotEmpty()) layers.add(picture(still))
        }
        onDrawBehind {
            for (layer in layers) {
                if (layer is ImageBitmap) drawImage(layer, colorFilter = if (isDark) asleep else null)
                else placed { draw(layer as Art.Part, count, clock.value) }
            }
        }
    })
}

private val asleep = ColorFilter.colorMatrix(ColorMatrix().apply {
    setToSaturation(0.2f)
    for (row in 0..2) for (column in 0..2) this[row, column] *= 0.5f
})

/** The part of a drawing that shows the place best. */
val PlaceDrawing.best get() = Rect(Offset(crop[0], crop[1]), Size(crop[2], crop[3]))

/** The middle of the best part, for round pictures. */
val PlaceDrawing.round: Rect
    get() {
        val side = crop[3] * 1.02f
        return Rect(Offset(crop[0] + (crop[2] - side) / 2, crop[1]), Size(side, crop[3]))
    }

/** A name on a sign. */
@Composable
fun Sign(text: String, modifier: Modifier = Modifier, size: TextUnit = 16.sp, isDark: Boolean = false) = Text(
    text,
    modifier
        .drawBehind {
            // The lower edge of the board.
            drawRoundRect(
                if (isDark) Color(0xFF59648A) else Color(0xFFB99F78), Offset(0f, 2.dp.toPx()), this.size,
                androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
        }
        .background(if (isDark) Color(0xFF8C96B8) else Palette.paper, RoundedCornerShape(4.dp))
        .padding(11.dp, 5.dp, 11.dp, 6.dp),
    color = Palette.ink, maxLines = 1, style = TextStyle(fontFamily = signFont, fontSize = size, lineHeight = size * 1.2f))
