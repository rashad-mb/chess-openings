package com.rashadmb.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.TrackChanges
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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.R
import com.rashadmb.chess.core.Fix
import com.rashadmb.chess.core.Lesson
import com.rashadmb.chess.core.MissedChance
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.label

enum class Tab(val label: String, val icon: ImageVector) {
    OPENINGS("Openings", Icons.AutoMirrored.Outlined.MenuBook),
    GAMES("Games", Icons.Outlined.Checklist),
    PUZZLES("Puzzles", Icons.Outlined.TrackChanges),
    TREE("Tree", Icons.AutoMirrored.Outlined.CallSplit),
}

/** A screen opened on top of a tab. It holds its own state, so that the state survives going deeper and back. */
sealed class Screen {
    class Explorer(val state: ExplorerState) : Screen()
    class LessonDetail(val state: LessonState) : Screen()
    class Opening(val state: OpeningState) : Screen()
    class Lines(val side: Side, val name: String) : Screen()

    /** The openings that aren't on the map, which has those in [shown]. */
    class Others(val shown: List<String>) : Screen()
    class Review(val state: ReviewState) : Screen()
    class Chance(val chance: MissedChance) : Screen()
}

/** Where the user is. */
class Navigator {
    var tab by mutableStateOf(Tab.OPENINGS)
    private val stacks = Tab.entries.associateWith { mutableStateListOf<Screen>() }
    val stack get() = stacks.getValue(tab)

    /** Covers everything else while it runs. */
    var training by mutableStateOf<TrainingSession?>(null)
    var puzzles by mutableStateOf<PuzzleSession?>(null)
    var playOn by mutableStateOf<PlayOnSession?>(null)

    /** Back from training. */
    fun close() {
        puzzles = null
        training = null
        playOn = null
    }

    fun open(fix: Fix) = when (val source = fix.source) {
        is Fix.Source.Repeated -> open(source.lesson)
        is Fix.Source.Missed -> open(Screen.Chance(source.chance))
        is Fix.Source.Unanswered -> open(fix.puzzle.side, fix.puzzle.path)
    }

    fun open(side: Side, line: List<Move>) {
        stack.add(Screen.Explorer(ExplorerState(side, line)))
    }

    fun open(lesson: Lesson) {
        stack.add(Screen.LessonDetail(LessonState(lesson)))
    }

    fun open(screen: Screen) {
        stack.add(screen)
    }

    /** Where on the map the open place grew from, and shrinks back to. Null when it was opened in another way. */
    var origin by mutableStateOf<Rect?>(null)
        private set
    var isLeaving by mutableStateOf(false)
        private set

    fun visit(opening: OpeningState, from: Rect) {
        isLeaving = false
        origin = from.takeIf { !it.isEmpty }
        stack.add(Screen.Opening(opening))
    }

    fun back() {
        if (origin != null && stack.size == 1) isLeaving = true else stack.removeLastOrNull()
    }

    /** The open place has shrunk back into the map. */
    fun arrive() {
        isLeaving = false
        origin = null
        stack.removeLastOrNull()
    }

    fun select(tab: Tab) {
        if (tab == this.tab) stack.clear() else this.tab = tab
        if (stack.isEmpty()) origin = null
    }
}

@Composable
fun App(model: AppModel, nav: Navigator) = Surface(Modifier.fillMaxSize(), color = Palette.night) {
    if (model.username.isEmpty()) {
        SignIn(model)
        return@Surface
    }
    // Remembered here, so that the tabs look the same after training.
    val states = rememberSaveableStateHolder()
    val training = nav.training
    if (training != null) {
        Box(Modifier.settling(training)) { TrainingView(model, training, nav::close) }
        return@Surface
    }
    val puzzles = nav.puzzles
    if (puzzles != null) {
        Box(Modifier.settling(puzzles)) { PuzzleView(model, puzzles, nav::close) }
        return@Surface
    }

    val playOn = nav.playOn
    if (playOn != null) {
        Box(Modifier.settling(playOn)) { PlayOnView(model, playOn, nav::close) }
        return@Surface
    }

    val screen = nav.stack.lastOrNull()
    BackHandler(screen != null, nav::back)
    BackHandler(screen == null && nav.tab != Tab.OPENINGS) { nav.tab = Tab.OPENINGS }
    Scaffold(
        containerColor = Palette.night,
        bottomBar = {
            // The other screens have their own button there.
            if (screen == null || screen is Screen.Explorer) NavigationBar(containerColor = Palette.bar) {
                for (tab in Tab.entries) {
                    NavigationBarItem(tab == nav.tab, { nav.select(tab) }, { Icon(tab.icon, null) }, label = { Text(tab.label) })
                }
            }
        },
    ) { padding ->
        val opened = remember(nav.origin) { Animatable(if (nav.origin == null) 1f else 0f) }
        LaunchedEffect(nav.origin, nav.isLeaving) {
            if (nav.origin == null) return@LaunchedEffect
            opened.animateTo(if (nav.isLeaving) 0f else 1f, tween(if (nav.isLeaving) 340 else 460, easing = FastOutSlowInEasing))
            if (nav.isLeaving) nav.arrive()
        }
        CompositionLocalProvider(LocalClock provides rememberClock()) { Box(Modifier.padding(bottom = padding.calculateBottomPadding())) {
            val origin = nav.origin
            // The place grows out of its picture on the map, which stays behind it until then.
            val isGrowing = origin != null && screen is Screen.Opening && opened.value < 1f
            if (screen == null || isGrowing) states.SaveableStateProvider(nav.tab.name) {
                when (nav.tab) {
                    Tab.OPENINGS -> MapView(model, nav)
                    Tab.GAMES -> GamesView(model, nav)
                    Tab.PUZZLES -> PuzzlesView(model, nav)
                    Tab.TREE -> TreeView(model, nav)
                }
            }
            // A place that grows needs no other entrance.
            if (screen != null) Box(Modifier.fillMaxSize().settling(screen.takeIf { origin == null || it !is Screen.Opening })) { when (screen) {
                is Screen.Explorer -> Column {
                    BackBar(screen.state.side.label, nav::back)
                    Explorer(model, nav, screen.state)
                }
                is Screen.LessonDetail -> LessonView(model, nav, screen.state)
                is Screen.Opening -> Surface(
                    Modifier.fillMaxSize().then(if (isGrowing) Modifier.clip(Growing(origin!!, opened.value)) else Modifier), color = Palette.night,
                ) { OpeningView(model, nav, screen.state) }
                is Screen.Others -> OthersView(model, nav, screen.shown)
                is Screen.Lines -> LinesView(model, nav, screen.side, screen.name)
                is Screen.Review -> ReviewView(model, nav, screen.state)
                is Screen.Chance -> ChanceView(model, nav, screen.chance)
            } }
        } }
    }
}

/** A circle around a picture that grows until it holds the whole screen. */
private class Growing(private val from: Rect, private val part: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val center = lerp(from.center, size.center, part)
        val radius = from.width / 2 + (size.toRect().bottomRight.getDistance() / 2 * 1.05f - from.width / 2) * part
        return Outline.Generic(Path().apply { addOval(Rect(center, radius)) })
    }
}

@Composable
fun BackBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) = BackBar(onBack, actions) {
    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackBar(onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, color: Color = Palette.night, title: @Composable () -> Unit) = CenterAlignedTopAppBar(
    title = title,
    navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
    actions = actions,
    colors = TopAppBarDefaults.topAppBarColors(containerColor = color))

@Composable
private fun SignIn(model: AppModel) {
    var name by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Land(Modifier.fillMaxSize())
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
