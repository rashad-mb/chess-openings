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
import androidx.compose.material.icons.outlined.Landscape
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
    OPENINGS("Openings", Icons.Outlined.Landscape),
    MISTAKES("Mistakes", Icons.Outlined.GridView),
    TREE("Tree", Icons.Outlined.AccountTree),
}

@Composable
fun App(model: AppModel) = Surface(Modifier.fillMaxSize(), color = Palette.theme.background) {
    if (model.username.isEmpty() && !model.isGuest || model.isStarting) {
        StartScreen(model)
        return@Surface
    }
    // The first search ends at the mistake it has found.
    var tab by rememberSaveable { mutableStateOf(if (model.hasJustStarted) Tab.MISTAKES else Tab.OPENINGS) }
    // The list of all mistakes, in the place of the board, and the games, in the place of the tree.
    var showsAll by rememberSaveable { mutableStateOf(false) }
    var showsGames by rememberSaveable { mutableStateOf(false) }
    val openings = remember { OpeningsState() }
    val states = rememberSaveableStateHolder()
    val lines = remember { LinesState() }
    BackHandler(tab != Tab.OPENINGS) {
        when {
            tab == Tab.MISTAKES && showsAll -> showsAll = false
            tab == Tab.TREE && showsGames -> showsGames = false
            tab != Tab.TREE || !lines.back() -> tab = Tab.OPENINGS
        }
    }
    Scaffold(
        containerColor = Palette.theme.background,
        bottomBar = {
            NavigationBar(containerColor = Palette.theme.background) {
                for (item in Tab.entries) {
                    NavigationBarItem(item == tab, {
                        // A second tap leads back to the list of openings. A lesson goes on where it was.
                        if (item == tab && item == Tab.OPENINGS) {
                            model.lessonRound.clear()
                            model.open(null)
                        }
                        tab = item
                        // Mistakes always opens with the board, and Tree with the tree.
                        showsAll = false
                        showsGames = false
                    }, { Icon(item.icon, null) }, label = { Text(item.label) })
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(bottom = padding.calculateBottomPadding())) {
            states.SaveableStateProvider(tab.name) {
                val toBoard = {
                    tab = Tab.MISTAKES
                    showsAll = false
                }
                when (tab) {
                    Tab.OPENINGS -> OpeningsTab(model, openings, toBoard)
                    Tab.MISTAKES -> if (showsAll) AllMistakes(model, toBoard) else MistakesTab(model) { showsAll = true }
                    Tab.TREE -> if (showsGames) GamesTab(model, { showsGames = false }, toBoard)
                    else TreeTab(model, lines, { showsGames = true }, toBoard) { course, lesson ->
                        model.lessonRound.clear()
                        openings.reset()
                        openings.lesson = lesson
                        openings.lit = course.share(model.learning).toFloat()
                        model.open(course)
                        tab = Tab.OPENINGS
                    }
                }
            }
        }
    }
}
