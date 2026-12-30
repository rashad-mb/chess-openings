package com.rashadmb.chess.ui

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.Lichess
import com.rashadmb.chess.core.Side
import kotlinx.coroutines.launch

/** A keyboard that leaves usernames as they are typed. */
val usernameKeyboard = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Ascii, ImeAction.Done)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountSheet(model: AppModel, onClose: () -> Unit) {
    var name by remember { mutableStateOf(model.username) }
    var result by remember { mutableStateOf<String?>(null) }
    var lichess by remember { mutableStateOf<Lichess.Usage?>(null) }
    val scope = rememberCoroutineScope()
    val browser = LocalUriHandler.current
    val export = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            result = if (model.backup(uri)) "Repertoire exported." else "Couldn't write that file."
        }
    }
    val import = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            result = model.restore(uri)?.let { "Added ${counted(it, "new move")}." } ?: "That file isn't a repertoire from this app."
        }
    }
    LaunchedEffect(Unit) { lichess = Lichess.usage() }
    fun load() {
        model.signIn(name)
        onClose()
    }

    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.card) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp, 0.dp, 24.dp, 24.dp), Arrangement.spacedBy(16.dp)) {
            Text("Account", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                name, { name = it }, Modifier.fillMaxWidth(),
                label = { Text("chess.com username") }, singleLine = true,
                keyboardOptions = usernameKeyboard, keyboardActions = KeyboardActions { load() })
            if (name.isNotBlank() && !name.trim().equals(model.username, ignoreCase = true)) {
                ProminentButton("Load these games", Modifier.fillMaxWidth(), onClick = ::load)
            }
            Fact("Games", "${model.archive.games.size}")
            Fact("Last sync", model.archive.synced?.let { DateUtils.getRelativeTimeSpanString(it * 1000).toString() } ?: "Never")
            lichess?.takeIf { it.asked > 0 || it.problem != null }?.let {
                Fact("Found on Lichess", "${it.found} of ${counted(it.asked, "position")}")
                Text(
                    listOfNotNull("Since the app was opened. Your phone works out the rest.", it.problem).joinToString(" "),
                    style = MaterialTheme.typography.bodySmall, color = Palette.dim)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlainButton("Export repertoire", Modifier.weight(1f), Side.entries.any { !model.repertoire(it).isEmpty }) {
                    export.launch("Openings repertoire.json")
                }
                PlainButton("Import repertoire", Modifier.weight(1f)) { import.launch(arrayOf("*/*")) }
            }
            Text(
                result ?: "Deleting the app deletes your repertoire. Importing adds to what you have, and also reads files from the iPhone app.",
                style = MaterialTheme.typography.bodySmall, color = Palette.dim)
            TextButton({ browser.openUri("https://github.com/rashad-mb/chess-openings") }) { Text("Source code and licence") }
            Text(
                "Uses Stockfish 11 (GPL v3), pieces by Colin M.L. Burnett (GPL v2+), the font Young Serif (OFL) and opening names and evaluations from lichess.org.",
                style = MaterialTheme.typography.bodySmall, color = Palette.dim)
        }
    }
}

@Composable
private fun Fact(name: String, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Text(name)
    Text(value, color = Palette.dim)
}
