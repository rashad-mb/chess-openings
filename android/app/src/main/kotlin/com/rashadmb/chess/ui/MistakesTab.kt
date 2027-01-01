package com.rashadmb.chess.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.rashadmb.chess.Round
import com.rashadmb.chess.core.Hole
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.position

/** One position after the other: what goes wrong, the way out, and the plan. */
@Composable
fun MistakesTab(model: AppModel, onAll: () -> Unit) = Column(Modifier.fillMaxSize()) {
    val round = model.round
    TopRow(model) {
        Box(Modifier.weight(1f)) { Scope(model) }
        if (round.spot != null) EngineSwitch(model)
    }
    val spot = round.spot
    if (model.username.isEmpty()) {
        AskForName(model)
        return
    }
    if (spot == null || model.gameCount == 0) {
        NoGames(model)
        return
    }
    BoardScreen(model, round, { isSmall ->
        Track(model, model.hole(spot), Modifier.fillMaxWidth().padding(18.dp, if (isSmall) 5.dp else 10.dp, 18.dp, 0.dp), isSmall)
        // Beside the dots, and at the same place without them.
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = if (isSmall) 30.dp else 43.dp).pressable(onClick = onAll).height(40.dp).padding(start = 18.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("All mistakes", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.theme.accent)
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(20.dp), Palette.theme.accent)
        }
    }) {
        HintButton(round)
        Spacer(Modifier.weight(1f))
        MainButton("Next", isQuiet = round.phase != Round.Phase.ENDED, onClick = model::next)
    }
}

/** Without an account there are no mistakes to show yet. */
@Composable
private fun AskForName(model: AppModel) = Column(Modifier.fillMaxSize().imePadding().padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
    var name by rememberSaveable { mutableStateOf("") }
    Text("Find the mistakes you keep making", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    NameField(name, { name = it }) { model.start(name) }
    model.startError?.let { Text(it, color = Palette.theme.bad, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
    MainButton("Find my mistakes", Modifier.fillMaxWidth(), name.isNotBlank()) { model.start(name) }
}

/**
 * The board with the engine's lines, one line of words and the evaluation above and beside it. Mistakes and lessons differ only in what
 * stands [below] it, and in the [buttons]. Nothing on this screen ever moves.
 */
@Composable
fun BoardScreen(model: AppModel, round: Round, below: @Composable BoxScope.(isSmall: Boolean) -> Unit, buttons: @Composable RowScope.() -> Unit) {
    // Nothing goes on by itself while nobody is looking.
    DisposableEffect(round) { onDispose { round.touch() } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val isSmall = maxHeight < 600.dp
        val row = if (isSmall) 30.dp else 34.dp
        val board = minOf(maxWidth - 34.dp, maxHeight - row * 2 - 170.dp - if (isSmall) 8.dp else 20.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().height(row * 2 + 6.dp).padding(horizontal = 10.dp)) {
                for (i in 0 until Round.SHOWN) {
                    val lines = round.lines
                    val item = lines?.moves?.getOrNull(i)
                    if (lines == null || item == null) Spacer(Modifier.height(row))
                    else EngineLine(lines, item, Modifier.height(row)) { round.preview(item) }
                }
            }
            NoteLine(round.note)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EvaluationBar(round.whiteChance, round.side, Modifier.width(10.dp).height(board))
                Board(round, Modifier.size(board))
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { below(isSmall) }
            Row(
                Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 14.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                Step(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Back a move", round.canGoBack) { round.step(-1) }
                Step(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Forward a move", round.isBack) { round.step(1) }
                buttons()
            }
        }
    }
}

@Composable
fun EngineSwitch(model: AppModel) = Switch("Engine", model.showsLines, onClick = model::toggleLines)

@Composable
fun HintButton(round: Round) = Switch("Hint", false, round.canHint, round::help)

/** Says where the game comes from when it isn't the mix of all openings, and leads back to it. */
@Composable
private fun Scope(model: AppModel) {
    val name = if (model.isVisit) "From My games" else model.branch?.name ?: return
    Row(
        Modifier.pressable(label = "Leave", onClick = model::leaveScope).height(36.dp).clip(RoundedCornerShape(12.dp))
            .background(Palette.theme.raised).padding(start = 13.dp, end = 9.dp),
        Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
    ) {
        Text(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Outlined.Close, "Leave", Modifier.size(17.dp), Palette.theme.dim)
    }
}

/** One label and one short value, or a whole sentence, always at the same place. */
@Composable
private fun NoteLine(note: Round.Note) = AnimatedContent(
    note, Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 18.dp).semantics { liveRegion = LiveRegionMode.Polite },
    transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(0)) }, contentAlignment = Alignment.CenterStart, label = "note",
) {
    val theme = Palette.theme
    val isLong = it.label.length + it.value.length > 36
    Row(Modifier.fillMaxHeight(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (it.label.isNotEmpty()) Text(it.label, color = theme.dim, fontSize = 18.sp, maxLines = 1)
        Text(
            it.value, color = when (it.isGood) {
                true -> theme.good
                false -> theme.bad
                null -> theme.text
            }, fontSize = if (isLong) 16.sp else 18.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Board(round: Round, modifier: Modifier) {
    val theme = Palette.theme
    val hint = round.hint?.takeIf { round.phase == Round.Phase.ASKING && !round.isBack }
    val warning = round.warning?.takeIf { !round.isBack && round.hintStep < 2 }
    val position = remember(round.shown) { round.shown.position }
    BoardView(
        position, round.side, modifier, round.shown.lastOrNull(),
        // Only one kind of arrow at a time, and the hint comes first.
        if (round.hintStep == 2 && hint != null) listOf(Arrow(hint, theme.accent)) else if (round.isBack) emptyList() else round.arrows.map { Arrow(it, theme.accent) },
        hint = hint?.from?.takeIf { round.hintStep == 1 },
        warning = warning?.let {
            // Before the player takes something protected, there is no answer to it yet.
            Warning(it.grab?.move?.takeIf { move -> round.shown.lastOrNull() != move } ?: it.answer, it.guard)
        },
        plan = if (round.phase == Round.Phase.ENDED && !round.isBack) round.plan else emptyList(),
        hasNotation = true, good = round.good, bad = round.bad, onTouch = round::touch,
        onMove = if (round.canMove) round::play else null)
}

/** What the player's real games say about the hole. Without a hole, it says so. */
@Composable
private fun Track(model: AppModel, hole: Hole?, modifier: Modifier, isSmall: Boolean) = Column(modifier, Arrangement.spacedBy(if (isSmall) 5.dp else 9.dp)) {
    val theme = Palette.theme
    if (hole == null) {
        val (state, position) = model.standIn ?: return@Column
        Text(state, fontSize = if (isSmall) 15.sp else 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(position, fontSize = if (isSmall) 13.sp else 15.sp, lineHeight = if (isSmall) 15.sp else 19.sp, color = theme.dim, maxLines = 1)
        return@Column
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value, color) in listOf(
            Triple("Your games", hole.games.size, theme.text), Triple("Fell in", hole.fell, theme.bad),
            Triple("Stayed out", hole.games.size - hole.fell, theme.good), Triple("Punished", hole.punished, theme.text))) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, color = theme.dim, maxLines = 1)
                Text("$value", fontSize = if (isSmall) 15.sp else 18.sp, lineHeight = if (isSmall) 19.sp else 23.sp, fontWeight = FontWeight.SemiBold, color = color)
            }
        }
    }
    Dots(hole, 18, size = if (isSmall) 8.dp else 9.dp, gap = if (isSmall) 3.dp else 3.5.dp)
}

@Composable
private fun Step(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) = Box(
    Modifier.pressable(enabled, label, onClick).size(44.dp).alpha(if (enabled) 1f else 0.35f)
        .border(2.dp, Palette.theme.outline, RoundedCornerShape(14.dp)), Alignment.Center) { Icon(icon, label, tint = Palette.theme.dim) }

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

@Composable
private fun EngineLine(lines: Round.Lines, item: ScoredMove, modifier: Modifier, onClick: () -> Unit) {
    val theme = Palette.theme
    val side = if (lines.path.size % 2 == 0) Side.WHITE else Side.BLACK
    Row(
        modifier.fillMaxWidth().pressable(!lines.isOld, "Play this line", onClick).alpha(if (lines.isOld) 0.3f else 1f).padding(horizontal = 8.dp),
        Arrangement.spacedBy(9.dp), Alignment.CenterVertically,
    ) {
        Text(evaluation(item.score, side), Modifier.width(44.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        val text = remember(lines.path, item, theme) { line(lines.path, item.line.take(8), theme) }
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
