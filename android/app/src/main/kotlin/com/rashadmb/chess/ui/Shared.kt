package com.rashadmb.chess.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.GameRange
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Tally
import com.rashadmb.chess.core.label
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** "1 move", "2 moves" */
fun counted(n: Int, noun: String) = "$n $noun${if (n == 1) "" else "s"}"

/** "+0.6", always from White's side, like every chess site shows it. */
fun evaluation(score: Int, mover: Side): String {
    val white = if (mover == Side.WHITE) score else -score
    val sign = if (white > 0) "+" else "−"
    if (abs(white) > 9000) return "${sign}M${maxOf(1, (10_001 - abs(white)) / 2)}"
    val text = "%.1f".format(Locale.ROOT, abs(white) / 100.0)
    return if (text == "0.0") text else sign + text
}

val Tally.percent get() = "${(score * 100).roundToInt()}%"

// Buttons

/** The main action of a screen. */
@Composable
fun ProminentButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    KeyButton(text, Palette.brand, Color(0xFFC4842B), Palette.ink, modifier, enabled, onClick)

/** Any other button beside it. */
@Composable
fun PlainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    KeyButton(text, Palette.raised, Color(0xFF243866), Color.White, modifier, enabled, onClick)

/** One choice out of a few, such as White or Black. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, fill: Boolean = false, onSelect: (T) -> Unit) {
    Row(modifier.height(40.dp).clip(CircleShape).background(Palette.card).padding(3.dp)) {
        for ((value, name) in options) {
            Box(
                Modifier
                    .then(if (fill) Modifier.weight(1f) else Modifier)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(if (value == selected) Palette.raised else Color.Transparent)
                    .selectable(value == selected, role = Role.Tab) { onSelect(value) }
                    .padding(horizontal = if (fill) 4.dp else 16.dp),
                Alignment.Center,
            ) {
                Text(name, style = MaterialTheme.typography.labelLarge, color = if (value == selected) Color.White else Palette.dim, maxLines = 1)
            }
        }
    }
}

@Composable
fun SidePicker(side: Side, modifier: Modifier = Modifier, fill: Boolean = false, onSelect: (Side) -> Unit) =
    Segments(Side.entries.map { it to it.label }, side, modifier, fill, onSelect)

// Bars

/** Account on the left; filters and sync on the right. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainBar(model: AppModel, color: Color = Palette.night, title: @Composable () -> Unit) {
    var showsAccount by remember { mutableStateOf(false) }
    CenterAlignedTopAppBar(
        title = title,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = color, scrolledContainerColor = color),
        navigationIcon = {
            IconButton({ showsAccount = true }) { Icon(Icons.Outlined.PersonOutline, "Account", tint = Palette.brand) }
        },
        actions = {
            Filter(model)
            if (model.isSyncing) {
                Box(Modifier.size(48.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            } else {
                IconButton(model::sync) { Icon(Icons.Outlined.Refresh, "Sync games", tint = Palette.brand) }
            }
        })
    if (showsAccount) AccountSheet(model) { showsAccount = false }
}

@Composable
private fun Filter(model: AppModel) {
    var isOpen by remember { mutableStateOf(false) }
    @Composable
    fun choice(name: String, isSelected: Boolean, onSelect: () -> Unit) = DropdownMenuItem(
        text = { Text(name) },
        onClick = {
            isOpen = false
            if (!isSelected) onSelect()
        },
        trailingIcon = { if (isSelected) Icon(Icons.Outlined.Check, "Selected", tint = Palette.brand) })
    Box {
        IconButton({ isOpen = true }) { Icon(Icons.Outlined.FilterList, "Filter", tint = Palette.brand) }
        DropdownMenu(isOpen, { isOpen = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            for (range in GameRange.entries) choice(range.title, range == model.range) { model.show(range) }
            HorizontalDivider()
            choice("Every time control", model.timeClass == null) { model.show(null as String?) }
            for (name in model.timeClasses) {
                choice(name.replaceFirstChar(Char::uppercase), name == model.timeClass) { model.show(name) }
            }
        }
    }
}

/** For a screen that covers everything else. */
@Composable
fun CloseBar(title: String, onClose: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) =
    CloseBar(onClose, actions) { Text(title, style = MaterialTheme.typography.titleMedium) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloseBar(onClose: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, title: @Composable () -> Unit) = CenterAlignedTopAppBar(
    title = title,
    navigationIcon = { IconButton(onClose) { Icon(Icons.Outlined.Close, "Close") } },
    actions = actions,
    colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.night))

/** The end of a training or puzzle session. */
@Composable
fun DoneView(text: String, onClose: () -> Unit, more: @Composable () -> Unit = {}) = Column(
    Modifier.fillMaxSize().padding(28.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally
) {
    Spacer(Modifier.weight(1f))
    val size = remember { Animatable(0.3f) }
    LaunchedEffect(Unit) { size.animateTo(1f, spring(0.45f, 300f)) }
    Icon(Icons.Filled.CheckCircle, null, Modifier.size(64.dp).scale(size.value), Palette.brand)
    Text("Done", style = MaterialTheme.typography.headlineMedium)
    Text(text, color = Palette.dim, textAlign = TextAlign.Center)
    Spacer(Modifier.weight(1f))
    ProminentButton("Finish", Modifier.fillMaxWidth(), onClick = onClose)
    more()
}

// Lists

fun LazyListScope.header(text: String, busy: Boolean = false) = item {
    Row(
        Modifier.padding(start = 12.dp, end = 12.dp, top = 20.dp, bottom = 8.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.titleSmall, color = Palette.dim)
    }
}

/** Rows that together make up one rounded card. */
fun <T> LazyListScope.card(items: List<T>, onClick: (T) -> Unit, row: @Composable LazyItemScope.(T) -> Unit) = items(items.size) { index ->
    val top = if (index == 0) 20.dp else 0.dp
    val bottom = if (index == items.lastIndex) 20.dp else 0.dp
    val item = items[index]
    Column(
        Modifier
            .fillMaxWidth()
            .clip(if (items.size == 1 || index == 0 || index == items.lastIndex) RoundedCornerShape(top, top, bottom, bottom) else RectangleShape)
            .background(Palette.card)
            .clickable { onClick(item) }
    ) {
        Box(Modifier.padding(16.dp, 12.dp)) { row(item) }
        if (index < items.lastIndex) HorizontalDivider(Modifier.padding(start = 16.dp))
    }
}

@Composable
fun Chevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.faint)

/** What a screen shows when it has nothing else. */
@Composable
fun Empty(icon: ImageVector, title: String, text: String, actions: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(48.dp), Palette.dim)
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(text, color = Palette.dim, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        actions()
    }
}

/** What a list shows when it has no games to work with. */
@Composable
fun NoGames(model: AppModel) {
    val error = model.syncError
    if (error != null) {
        Empty(Icons.Outlined.CloudOff, "Couldn't load your games", error) { ProminentButton("Try again", onClick = model::sync) }
    } else if (model.isSyncing || !model.isReady) {
        Column(
            Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator()
            if (model.isSyncing) Text(model.syncStatus, color = Palette.dim)
        }
    } else {
        Empty(Icons.Outlined.Inbox, "No games", "Nothing matches the filter. Try a longer period.")
    }
}

// Results

/** Who stands better: White's share is light. The player's color is at the bottom, like on the board. */
@Composable
fun EvaluationBar(whiteChance: Double, side: Side, modifier: Modifier) {
    val share by animateFloatAsState((whiteChance / 100).toFloat().coerceIn(0.02f, 0.98f), label = "evaluation")
    val white = Color(0xFFF1F3F1)
    val black = Color(0xFF55595A)
    Column(modifier.clip(RoundedCornerShape(3.dp)).clearAndSetSemantics {
        contentDescription = "White has a ${whiteChance.roundToInt()}% winning chance"
    }) {
        Box(Modifier.fillMaxWidth().weight(if (side == Side.WHITE) 1 - share else share).background(if (side == Side.WHITE) black else white))
        Box(Modifier.fillMaxWidth().weight(if (side == Side.WHITE) share else 1 - share).background(if (side == Side.WHITE) white else black))
    }
}

@Composable
fun ResultBar(tally: Tally, modifier: Modifier = Modifier) {
    val label = "${tally.win} won, ${tally.draw} drawn, ${tally.loss} lost"
    Row(modifier.height(6.dp).clip(CircleShape).clearAndSetSemantics { contentDescription = label }) {
        for ((n, color) in listOf(tally.win to Palette.win, tally.draw to Color(0xFF77777C), tally.loss to Palette.loss)) {
            if (n > 0) Box(Modifier.weight(n.toFloat()).fillMaxHeight().background(color))
        }
    }
}

@Composable
fun SideDot(side: Side) = Box(
    Modifier
        .size(12.dp)
        .background(Color.Gray, CircleShape)
        .padding(1.dp)
        .background(if (side == Side.WHITE) Color.White else Color.Black, CircleShape)
        .clearAndSetSemantics { contentDescription = side.label })

/** How much of something is done. It fills up with a little swing. */
@Composable
fun Progress(done: Int, total: Int, modifier: Modifier = Modifier) {
    val share = if (total == 0) 0f else done.toFloat() / total
    val shown by animateFloatAsState(share, spring(0.65f, 200f), label = "progress")
    Box(modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(Palette.raised)) {
        if (shown > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(shown.coerceIn(0f, 1f)).widthIn(min = 12.dp).background(Palette.brand, CircleShape)) {
            Box(Modifier.fillMaxWidth().padding(7.dp, 2.5.dp).height(3.dp).background(Color.White.copy(alpha = 0.35f), CircleShape))
        }
    }
}

val semibold = FontWeight.SemiBold

@Composable
fun Gap(width: Int) = Spacer(Modifier.width(width.dp))
