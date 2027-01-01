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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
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
import androidx.compose.foundation.layout.statusBarsPadding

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

val Tally.percent get() = "${(won * 100).roundToInt()}%"

/** The main action of a screen. Quiet until there is a reason to press it. */
@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, isQuiet: Boolean = false, onClick: () -> Unit) {
    val theme = Palette.theme
    if (isQuiet) KeyButton(text, theme.raised, theme.shadow, theme.text, modifier, enabled, onClick)
    else KeyButton(text, theme.accent, theme.accentEdge, theme.ink, modifier, enabled, onClick)
}

/** One choice out of a few, such as White or Black. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    val theme = Palette.theme
    Row(modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(theme.panel).padding(3.dp)) {
        for ((value, name) in options) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (value == selected) theme.selected else Color.Transparent)
                    .selectable(value == selected, role = Role.Tab) { onSelect(value) },
                Alignment.Center,
            ) {
                Text(name, style = MaterialTheme.typography.labelLarge, color = if (value == selected) theme.text else theme.dim, maxLines = 1)
            }
        }
    }
}

/** The row at the top of every tab, with the way to the profile. */
@Composable
fun TopRow(model: AppModel, onBack: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    var showsProfile by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        // Leads back from a list that stands in the place of a tab.
        if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Back", tint = Palette.theme.dim) }
        else IconButton({ showsProfile = true }) { Icon(Icons.Outlined.PersonOutline, "Profile", tint = Palette.theme.dim) }
        content()
    }
    if (showsProfile) ProfileSheet(model) { showsProfile = false }
}

/** What a screen shows when it has nothing else. */
@Composable
fun Empty(icon: ImageVector, title: String, text: String, actions: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(48.dp), Palette.theme.dim)
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(text, color = Palette.theme.dim, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        actions()
    }
}

/** What a list shows when it has no games to work with. */
@Composable
fun NoGames(model: AppModel) {
    val error = model.syncError
    if (error != null) {
        Empty(Icons.Outlined.CloudOff, "Couldn't load your games", error) { MainButton("Try again", onClick = model::sync) }
    } else if (model.isSyncing || !model.isReady) {
        Column(
            Modifier.fillMaxSize(), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator()
            if (model.isSyncing) Text(model.syncStatus, color = Palette.theme.dim)
        }
    } else {
        Empty(Icons.Outlined.Inbox, "No games", "Nothing matches the period and time control in your profile.")
    }
}

/** Who stands better: White's share is light. The player's color is at the bottom, like on the board. */
@Composable
fun EvaluationBar(whiteChance: Double, side: Side, modifier: Modifier) {
    val share by animateFloatAsState((whiteChance / 100).toFloat().coerceIn(0.02f, 0.98f), label = "evaluation")
    val white = Palette.theme.whitePiece
    val black = Palette.theme.selected
    Column(modifier.clip(RoundedCornerShape(3.dp)).clearAndSetSemantics {
        contentDescription = "White has a ${whiteChance.roundToInt()}% winning chance"
    }) {
        Box(Modifier.fillMaxWidth().weight(if (side == Side.WHITE) 1 - share else share).background(if (side == Side.WHITE) black else white))
        Box(Modifier.fillMaxWidth().weight(if (side == Side.WHITE) share else 1 - share).background(if (side == Side.WHITE) white else black))
    }
}
