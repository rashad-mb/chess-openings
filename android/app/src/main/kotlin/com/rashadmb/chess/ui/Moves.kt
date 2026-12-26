package com.rashadmb.chess.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.position

/** "4. b4" for White, "4… Bg4" for Black. */
fun numbered(san: String, ply: Int) = "${ply / 2 + 1}${if (ply % 2 == 0) "." else "…"} $san"

/** The moves in notation, played from [start]. */
fun names(start: Position, moves: List<Move>): List<String> {
    var position = start
    return moves.map { move -> position.san(move).also { position = position.after(move) } }
}

/**
 * Moves in one line that scrolls sideways, with the current move highlighted and always in view. [ply] moves have been
 * played; the rest are dimmed. [onSelect] gets the number of moves to go to. Without it, the strip is read-only.
 */
@Composable
fun MoveStrip(moves: List<Move>, ply: Int, onSelect: ((Int) -> Unit)? = null) {
    val names = remember(moves) { names(Position.START, moves) }
    val state = rememberLazyListState()
    LaunchedEffect(ply, moves.size) {
        if (moves.isNotEmpty()) state.animateScrollToItem(maxOf(0, ply - 1), -state.layoutInfo.viewportSize.width / 2)
    }
    LazyRow(Modifier.height(32.dp), state, PaddingValues(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        items(names.size) { i ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (i % 2 == 0) {
                    Text(
                        "${i / 2 + 1}", Modifier.padding(start = if (i == 0) 0.dp else 8.dp, end = 3.dp),
                        style = MaterialTheme.typography.labelMedium, color = Palette.faint)
                }
                Text(
                    names[i],
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (i == ply - 1) Palette.button else Color.Transparent)
                        .then(if (onSelect == null) Modifier else Modifier.clickable { onSelect(i + 1) })
                        .padding(7.dp, 4.dp)
                        .semantics { contentDescription = numbered(names[i], i) },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (i == ply - 1) semibold else null,
                    color = if (i < ply) Color.White else Palette.dim)
            }
        }
    }
}

/** Moves as flowing text: dim numbers, and the current move highlighted. [ply] moves were played before [start]. */
@Composable
fun MoveText(start: Position, ply: Int, moves: List<Move>, modifier: Modifier = Modifier, current: Int? = null, maxLines: Int = Int.MAX_VALUE) {
    val names = remember(start, moves) { names(start, moves) }
    Text(
        buildAnnotatedString {
            names.forEachIndexed { i, name ->
                if ((ply + i) % 2 == 0 || i == 0) {
                    withStyle(SpanStyle(Palette.faint)) { append("${(ply + i) / 2 + 1}${if ((ply + i) % 2 == 0) "." else "…"}\u00A0") }
                }
                withStyle(if (i == current) SpanStyle(Palette.brand, fontWeight = FontWeight.Bold) else SpanStyle(Color.White)) { append(name) }
                append("  ")
            }
        },
        modifier, style = MaterialTheme.typography.bodyMedium, lineHeight = MaterialTheme.typography.bodyLarge.lineHeight,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** The last move of a line, such as "4. b4". */
fun lastMove(line: List<Move>) =
    line.lastOrNull()?.let { numbered(line.dropLast(1).position.san(it), line.size - 1) }.orEmpty()

/** A list row with a small board, for a place in the repertoire. */
@Composable
fun LineRow(line: List<Move>, side: Side, title: String, subtitle: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        BoardView(remember(line) { line.position }, side, Modifier.width(92.dp), line.lastOrNull())
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = Palette.dim)
        }
        Chevron()
    }
}
