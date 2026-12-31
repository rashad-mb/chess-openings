package com.rashadmb.chess.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.GameRange
import com.rashadmb.chess.Lichess

/** A keyboard that leaves usernames as they are typed. */
val usernameKeyboard = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Ascii, ImeAction.Done)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSheet(model: AppModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf(model.username) }
    var lichess by remember { mutableStateOf<Lichess.Usage?>(null) }
    val browser = LocalUriHandler.current
    LaunchedEffect(Unit) { lichess = Lichess.usage() }
    fun load() {
        model.signIn(name)
        onClose()
    }

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.theme.panel) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp, 0.dp, 24.dp, 20.dp), Arrangement.spacedBy(14.dp)) {
            OutlinedTextField(
                name, { name = it }, Modifier.fillMaxWidth(),
                label = { Text("chess.com username") }, singleLine = true,
                keyboardOptions = usernameKeyboard, keyboardActions = KeyboardActions { load() })
            if (name.isNotBlank() && !name.trim().equals(model.username, ignoreCase = true)) {
                MainButton("Load these games", Modifier.fillMaxWidth(), onClick = ::load)
            }
            Choice("Games from", GameRange.entries.map { it to it.title }, model.range, model::show)
            Choice(
                "Time control", listOf(null to "All") + model.timeClasses.map { it to it.replaceFirstChar(Char::uppercase) },
                model.timeClass) { model.show(it) }
            Themes(model)
            Fact("Games", "${model.gameCount}")
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Last sync")
                TextButton(model::sync, enabled = !model.isSyncing) {
                    Text(if (model.isSyncing) "Syncing" else model.archive.synced?.let { DateUtils.getRelativeTimeSpanString(it * 1000).toString() } ?: "Never")
                }
            }
            model.syncError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.theme.bad) }
            lichess?.takeIf { it.asked > 0 || it.problem != null }?.let {
                Fact("Positions from Lichess", "${it.found} of ${it.asked}")
                it.problem?.let { problem -> Text(problem, style = MaterialTheme.typography.bodySmall, color = Palette.theme.dim) }
            }
            Text(
                "Uses Stockfish 11 (GPL v3), and opening names and evaluations from lichess.org.",
                style = MaterialTheme.typography.bodySmall, color = Palette.theme.dim)
            TextButton({ browser.openUri("https://github.com/rashad-mb/chess-openings") }) { Text("Source code and licence") }
        }
    }
}

/** Every theme as a piece of its board. */
@Composable
private fun Themes(model: AppModel) = Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
    Text("Theme")
    for (row in Theme.entries.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (theme in row) {
            val isUsed = theme == Palette.theme
            Column(
                Modifier.weight(1f).pressable(label = theme.label) { model.show(theme) }.clip(RoundedCornerShape(14.dp)).background(theme.background)
                    .border(2.dp, if (isUsed) theme.accent else theme.outline, RoundedCornerShape(14.dp))
                    .semantics(mergeDescendants = true) { selected = isUsed }.padding(12.dp, 11.dp),
                Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    for (color in listOf(theme.lightSquare, theme.darkSquare)) Box(Modifier.size(20.dp).background(color))
                    Box(Modifier.weight(1f))
                    Box(Modifier.size(14.dp).background(theme.accent, CircleShape))
                }
                Text(theme.label, style = MaterialTheme.typography.labelLarge, color = theme.text, maxLines = 1)
            }
        }
    }
}

@Composable
private fun <T> Choice(name: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) =
    Row(Modifier.fillMaxWidth().height(36.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        var isOpen by remember { mutableStateOf(false) }
        Text(name)
        Box {
            TextButton({ isOpen = true }) {
                Text(options.firstOrNull { it.first == selected }?.second ?: "")
                Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(20.dp))
            }
            DropdownMenu(isOpen, { isOpen = false }, containerColor = Palette.theme.raised) {
                for ((value, label) in options) DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        isOpen = false
                        if (value != selected) onSelect(value)
                    },
                    trailingIcon = { if (value == selected) Icon(Icons.Outlined.Check, "Selected", tint = Palette.theme.accent) })
            }
        }
    }

@Composable
private fun Fact(name: String, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Text(name)
    Text(value, color = Palette.theme.dim)
}
