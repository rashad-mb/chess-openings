package com.rashadmb.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.R
import com.rashadmb.chess.core.GameReview
import com.rashadmb.chess.core.Hesitation
import com.rashadmb.chess.core.Lesson
import com.rashadmb.chess.core.MissedChance
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.label

enum class Tab(val label: String, val icon: ImageVector) {
    MISTAKES("Mistakes", Icons.Outlined.WarningAmber),
    TREE("Tree", Icons.AutoMirrored.Outlined.CallSplit),
    REPERTOIRE("Repertoire", Icons.AutoMirrored.Outlined.MenuBook),
    TRAIN("Train", Icons.Outlined.TrackChanges),
}

/** A screen opened on top of a tab. It holds its own state, so that the state survives going deeper and back. */
sealed class Screen {
    class Explorer(val state: ExplorerState) : Screen()
    class LessonDetail(val state: LessonState) : Screen()
    class FindingList(val state: FindingState) : Screen()
    class Review(val review: GameReview) : Screen()
    class Chance(val chance: MissedChance) : Screen()
    class HesitationDetail(val hesitation: Hesitation) : Screen()
}

/** Where the user is. */
class Navigator {
    var tab by mutableStateOf(Tab.MISTAKES)
    private val stacks = Tab.entries.associateWith { mutableStateListOf<Screen>() }
    val stack get() = stacks.getValue(tab)

    /** Covers everything else while it runs. */
    var training by mutableStateOf<TrainingSession?>(null)
    var puzzles by mutableStateOf<PuzzleSession?>(null)
    var playOn by mutableStateOf<PlayOnSession?>(null)

    fun open(side: Side, line: List<Move>) {
        stack.add(Screen.Explorer(ExplorerState(side, line)))
    }

    fun open(lesson: Lesson) {
        stack.add(Screen.LessonDetail(LessonState(lesson)))
    }

    fun open(screen: Screen) {
        stack.add(screen)
    }

    fun back() {
        stack.removeLastOrNull()
    }

    fun select(tab: Tab) {
        if (tab == this.tab) stack.clear() else this.tab = tab
    }
}

@Composable
fun App(model: AppModel, nav: Navigator) = Surface(Modifier.fillMaxSize(), color = Color.Black) {
    if (model.username.isEmpty()) {
        SignIn(model)
        return@Surface
    }
    // Remembered here, so that the tabs look the same after training.
    val states = rememberSaveableStateHolder()
    val training = nav.training
    if (training != null) {
        TrainingView(model, training, onPlayOn = {
            nav.training = null
            nav.playOn = PlayOnSession(model, training.side, mapOf("" to training.lines))
        }) { nav.training = null }
        return@Surface
    }
    val puzzles = nav.puzzles
    if (puzzles != null) {
        PuzzleView(model, puzzles) { nav.puzzles = null }
        return@Surface
    }

    val playOn = nav.playOn
    if (playOn != null) {
        PlayOnView(model, playOn) { nav.playOn = null }
        return@Surface
    }

    val screen = nav.stack.lastOrNull()
    BackHandler(screen != null, nav::back)
    BackHandler(screen == null && nav.tab != Tab.MISTAKES) { nav.tab = Tab.MISTAKES }
    Scaffold(
        containerColor = Color.Black,
        bottomBar = {
            // The other screens have their own button there.
            if (screen == null || screen is Screen.Explorer) NavigationBar(containerColor = Palette.card) {
                for (tab in Tab.entries) {
                    NavigationBarItem(tab == nav.tab, { nav.select(tab) }, { Icon(tab.icon, null) }, label = { Text(tab.label) })
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(bottom = padding.calculateBottomPadding())) {
            when (screen) {
                is Screen.Explorer -> Column {
                    BackBar(screen.state.side.label, nav::back)
                    Explorer(model, nav, screen.state)
                }
                is Screen.LessonDetail -> LessonView(model, nav, screen.state)
                is Screen.FindingList -> FindingView(model, nav, screen.state)
                is Screen.Review -> ReviewView(model, nav, screen.review)
                is Screen.Chance -> ChanceView(model, nav, screen.chance)
                is Screen.HesitationDetail -> HesitationView(model, nav, screen.hesitation)
                null -> states.SaveableStateProvider(nav.tab.name) {
                    when (nav.tab) {
                        Tab.MISTAKES -> MistakesView(model, nav)
                        Tab.TREE -> TreeView(model, nav)
                        Tab.REPERTOIRE -> RepertoireView(model, nav)
                        Tab.TRAIN -> TrainView(model, nav)
                    }
                }
            }
        }
    }
}

@Composable
fun BackBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) = BackBar(onBack, actions) {
    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackBar(onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, title: @Composable () -> Unit) = CenterAlignedTopAppBar(
    title = title,
    navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
    actions = actions,
    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black))

@Composable
private fun SignIn(model: AppModel) {
    var name by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(28.dp),
        Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.ic_app), null, Modifier.size(112.dp).clip(RoundedCornerShape(28.dp)))
        Text("What's your chess.com username?", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        OutlinedTextField(
            name, { name = it }, Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text("Username") }, singleLine = true,
            keyboardOptions = usernameKeyboard, keyboardActions = KeyboardActions { model.signIn(name) })
        ProminentButton("Load my games", Modifier.fillMaxWidth(), name.isNotBlank()) { model.signIn(name) }
    }
}
