package com.rashadmb.chess.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.Helper
import com.rashadmb.chess.Round
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.position

/** The training: one board, one loop. */
@Composable
fun BoardTab(model: AppModel) = Column(Modifier.fillMaxSize()) {
    val round = model.round
    // Nothing goes on by itself while nobody is looking.
    DisposableEffect(Unit) { onDispose { round.touch() } }
    TopRow(model) { Scope(model) }
    if (round.moment == null || model.gameCount == 0) {
        NoGames(model)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The words and the lines below need their space on every phone.
        val gap = if (maxWidth < 380.dp) 5.dp else 8.dp
        val isSmall = maxHeight < 600.dp
        val rows = if (isSmall) 26.dp else 36.dp
        val board = minOf(maxWidth - 40.dp, maxHeight - rows * 3 - 64.dp - if (isSmall) 74.dp else 100.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 22.dp), Alignment.CenterStart) { Comment(round.text, isSmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EvaluationBar(round.whiteChance, round.side, Modifier.width(10.dp).height(board))
                Board(model, Modifier.size(board))
            }
            Box(Modifier.fillMaxWidth().height(rows * 3 + 6.dp).padding(14.dp, 6.dp, 14.dp, 0.dp)) { HelperView(model, isSmall) }
            Row(
                Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 14.dp),
                Arrangement.spacedBy(gap), Alignment.CenterVertically,
            ) {
                for (helper in Helper.entries) Switch(helper.label, model.helper == helper) { round.toggle(helper) }
                Switch("Hint", false, round.canHint, round::help)
                Spacer(Modifier.weight(1f))
                MainButton("Next game", isQuiet = round.phase != Round.Phase.ENDED, onClick = model::next)
            }
        }
    }
}

/** Says where the game comes from when it isn't the mix of all openings, and leads back to it. */
@Composable
private fun Scope(model: AppModel) {
    val round = model.round
    val name = if (round.isVisit) "From My games" else round.branch?.name ?: return
    Row(
        Modifier.pressable(label = "Leave", onClick = model::leaveScope).height(36.dp).clip(RoundedCornerShape(12.dp))
            .background(Palette.theme.raised).padding(start = 13.dp, end = 9.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Outlined.Close, "Leave", Modifier.size(17.dp), Palette.theme.dim)
    }
}

@Composable
private fun Comment(text: String, isSmall: Boolean) = AnimatedContent(
    text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    // Words that are only added to don't move those that were there.
    transitionSpec = {
        if (initialState.isNotEmpty() && targetState.startsWith(initialState)) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
        else fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 8 } togetherWith fadeOut(tween(60))
    },
    contentAlignment = Alignment.CenterStart, label = "comment",
) {
    val isLong = it.length > 95
    val size = if (isSmall) (if (isLong) 15.sp else 17.sp) else if (isLong) 17.sp else 20.sp
    Text(it, fontSize = size, lineHeight = size * 1.32f, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Board(model: AppModel, modifier: Modifier) {
    val round = model.round
    val theme = Palette.theme
    val hint = round.hint
    // Only one kind of arrow at a time, and the hint comes first.
    val arrows = if (round.phase != Round.Phase.ASKING && round.phase != Round.Phase.ENDED) emptyList()
    else if (round.hintStep == 2 && hint != null) listOf(Arrow(hint, theme.accent))
    else if (model.helper == Helper.PLAN) round.plan.orEmpty().flatMap { it.moves }.map { Arrow(it, theme.accent) }
    else emptyList()
    val position = remember(round.shown) { round.shown.position }
    BoardView(
        position, round.side, modifier, round.shown.lastOrNull(), arrows,
        hint = hint?.from?.takeIf { round.hintStep == 1 && round.phase == Round.Phase.ASKING },
        good = round.good, bad = round.bad, onTouch = round::touch,
        onMove = if (round.phase == Round.Phase.ASKING) round::play else null)
}

@Composable
private fun Switch(text: String, isOn: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val theme = Palette.theme
    Box(
        Modifier.pressable(enabled, onClick = onClick).height(44.dp).alpha(if (enabled) 1f else 0.35f)
            .border(2.dp, if (isOn) theme.accent else theme.outline, RoundedCornerShape(14.dp))
            .semantics { selected = isOn }.padding(horizontal = 13.dp),
        Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = if (isOn) theme.accent else theme.dim, maxLines = 1) }
}

/** The plan or the engine's lines, whichever is open. */
@Composable
private fun HelperView(model: AppModel, isSmall: Boolean) {
    val round = model.round
    val note = round.note
    if (note != null) {
        val isPlan = model.helper == Helper.PLAN && !round.plan.isNullOrEmpty()
        Text(
            note, Modifier.padding(8.dp, 4.dp), fontSize = if (isSmall) 14.sp else 16.sp, lineHeight = if (isSmall) 19.sp else 22.sp,
            fontWeight = FontWeight.SemiBold, color = if (isPlan) Palette.theme.accent else Palette.theme.dim)
        return
    }
    val comparison = round.comparison?.takeIf { model.helper == Helper.ENGINE } ?: return
    Column {
        for (item in comparison.moves) {
            EngineLine(comparison, item, Modifier.weight(1f)) { round.preview(item) }
        }
        repeat(3 - comparison.moves.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun EngineLine(comparison: Round.Comparison, item: ScoredMove, modifier: Modifier, onClick: () -> Unit) {
    val theme = Palette.theme
    val isWrong = comparison.isWrong(item)
    val isOwn = item.move == comparison.played && !comparison.isBad
    val side = if (comparison.path.size % 2 == 0) Side.WHITE else Side.BLACK
    Row(
        modifier.fillMaxWidth().pressable(label = "Play this line", onClick = onClick).clip(RoundedCornerShape(9.dp))
            .then(if (isOwn) Modifier.background(theme.raised) else Modifier).padding(horizontal = 8.dp),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
    ) {
        Icon(if (isWrong) Icons.Outlined.Close else Icons.Outlined.Check, if (isWrong) "Costly" else "Good", Modifier.size(18.dp), if (isWrong) theme.bad else theme.good)
        Text(evaluation(item.score, side), Modifier.width(44.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        val text = remember(comparison, item, theme) { line(comparison.path, item.line.take(8), theme) }
        Text(text, Modifier.weight(1f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** "5… Qa5 6. Bd2", with the first move in color. */
private fun line(path: List<Move>, moves: List<Move>, theme: Theme) = buildAnnotatedString {
    var position = path.position
    moves.forEachIndexed { i, move ->
        val ply = path.size + i
        if (ply % 2 == 0 || i == 0) withStyle(SpanStyle(theme.faint)) { append("${ply / 2 + 1}${if (ply % 2 == 0) "." else "…"} ") }
        if (i == 0) withStyle(SpanStyle(theme.accent, fontWeight = FontWeight.SemiBold)) { append(position.san(move)) }
        else append(position.san(move))
        append(" ")
        position = position.after(move)
    }
}
