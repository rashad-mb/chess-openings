package com.rashadmb.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.R

private enum class Tab(val label: String, val icon: ImageVector) {
    FIX("Fix", Icons.Outlined.GridView),
    GAMES("My games", Icons.Outlined.History),
    LINES("Lines", Icons.Outlined.AccountTree),
}

@Composable
fun App(model: AppModel) = Surface(Modifier.fillMaxSize(), color = Palette.theme.background) {
    if (model.username.isEmpty() || model.isStarting) {
        StartScreen(model)
        return@Surface
    }
    var tab by rememberSaveable { mutableStateOf(Tab.FIX) }
    // The list of all holes, in the place of the board.
    var showsHoles by rememberSaveable { mutableStateOf(false) }
    val states = rememberSaveableStateHolder()
    val lines = remember { LinesState() }
    BackHandler(tab != Tab.FIX || showsHoles) {
        if (tab == Tab.FIX) showsHoles = false else if (tab != Tab.LINES || !lines.back()) tab = Tab.FIX
    }
    Scaffold(
        containerColor = Palette.theme.background,
        bottomBar = {
            NavigationBar(containerColor = Palette.theme.background) {
                for (item in Tab.entries) {
                    NavigationBarItem(item == tab, {
                        tab = item
                        // Fix always opens with the board.
                        if (item == Tab.FIX) showsHoles = false
                    }, { Icon(item.icon, null) }, label = { Text(item.label) })
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(bottom = padding.calculateBottomPadding())) {
            states.SaveableStateProvider(tab.name) {
                val toBoard = {
                    tab = Tab.FIX
                    showsHoles = false
                }
                when (tab) {
                    Tab.FIX -> if (showsHoles) HolesList(model, toBoard) else FixTab(model) { showsHoles = true }
                    Tab.GAMES -> GamesTab(model, toBoard)
                    Tab.LINES -> LinesTab(model, lines, toBoard)
                }
            }
        }
    }
}
