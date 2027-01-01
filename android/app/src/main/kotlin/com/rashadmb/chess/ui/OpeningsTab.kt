package com.rashadmb.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.Round
import com.rashadmb.chess.core.Course
import com.rashadmb.chess.core.Learning
import com.rashadmb.chess.core.Lesson
import com.rashadmb.chess.core.PlaceDrawing
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position
import kotlinx.coroutines.delay

/** What the player has picked in an opening. */
class OpeningsState {
    var lesson by mutableStateOf<Lesson?>(null)

    /** A whole game instead of a lesson. */
    var isFull by mutableStateOf(false)

    /** How much of the opening was lit before the last lesson. */
    var lit = 0f

    fun reset() {
        lesson = null
        isFull = false
    }
}

/** The openings to learn: the one the player is in, or all of them. */
@Composable
fun OpeningsTab(model: AppModel, state: OpeningsState, toBoard: () -> Unit) {
    val course = model.course
    val round = model.lessonRound
    BackHandler(course != null) { if (round.lesson != null) round.clear() else model.open(null) }
    if (course != null && round.lesson != null) LessonBoard(model, course) {
        state.reset()
        round.clear()
    }
    else if (course != null) OpeningScreen(model, course, state, toBoard)
    else OpeningsList(model) {
        state.reset()
        state.lit = it.share(model.learning).toFloat()
        model.open(it)
    }
}

/** The drawing of an opening. */
private fun AppModel.place(course: Course): PlaceDrawing? = places?.of(listOf(if ("Sicilian" in course.name) "Sicilian" else course.name))

@Composable
private fun OpeningsList(model: AppModel, onOpen: (Course) -> Unit) = Column(Modifier.fillMaxSize()) {
    var side by rememberSaveable { mutableStateOf<Side?>(null) }
    TopRow(model) { Segments(listOf(null to "All") + Side.entries.map { it to it.label }, side, Modifier.weight(1f)) { side = it } }
    val shown = model.courses?.all.orEmpty().filter { side == null || it.side == side }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // All ten fit on the screen of most phones.
        val picture = ((maxHeight - 20.dp) / 5 - 39.dp - 12.dp).coerceIn(84.dp, 112.dp)
        LazyVerticalGrid(
            GridCells.Fixed(2), Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp, 6.dp, 14.dp, 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shown, { it.name }) { course ->
                Column(Modifier.pressable { onOpen(course) }.clip(RoundedCornerShape(18.dp)).background(Palette.theme.panel)) {
                    Box(Modifier.fillMaxWidth().height(picture)) {
                        model.place(course)?.let { Scene(it, Modifier.fillMaxSize(), course.share(model.learning).toFloat()) }
                        if (model.isSuggested(course)) Text(
                            "For you", Modifier.align(Alignment.TopEnd).padding(8.dp).background(Palette.theme.accent, RoundedCornerShape(9.dp)).padding(8.dp, 3.dp),
                            fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, color = Palette.theme.ink)
                        // The color the player has.
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(9.dp).size(15.dp)
                                .background(if (course.side == Side.WHITE) Palette.theme.whitePiece else Palette.theme.blackPiece, CircleShape)
                                .border(1.5.dp, if (course.side == Side.WHITE) Palette.theme.whiteLine else Palette.theme.blackLine, CircleShape)
                                .semantics { contentDescription = course.side.label })
                    }
                    Text(
                        course.name, Modifier.height(39.dp).padding(12.dp, 10.dp), fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** One opening: its picture, the way through it, and one thing to start. */
@Composable
private fun OpeningScreen(model: AppModel, course: Course, state: OpeningsState, toBoard: () -> Unit) {
    val theme = Palette.theme
    val learning = model.learning
    val lesson = state.lesson ?: course.next(learning) ?: course.lessons.last()
    val isFull = state.isFull || state.lesson == null && course.next(learning) == null
    val chapter = course.chapters.first { lesson in it.lessons }
    val share = course.share(learning).toFloat()
    // What was just learned lights more windows, one by one.
    var lit by remember(course) { mutableFloatStateOf(minOf(state.lit, share)) }
    LaunchedEffect(course, share) {
        state.lit = share
        val from = lit
        if (share > from) delay(350)
        for (i in 1..8) {
            lit = from + (share - from) * i / 8
            if (share > from) delay(110)
        }
    }
    fun marks(lessons: List<Lesson>) = lessons.any { model.hole(it, course) != null }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        val width = maxWidth
        val picture = height * 0.25f
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().height(picture)) {
                model.place(course)?.let { Scene(it, Modifier.fillMaxSize(), lit, isWide = true) }
                Box(
                    Modifier.statusBarsPadding().padding(10.dp, 6.dp).pressable(label = "All openings") { model.open(null) }.size(42.dp)
                        .background(theme.background.copy(alpha = 0.72f), CircleShape), Alignment.Center,
                ) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "All openings", tint = theme.text) }
            }
            Row(Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Text(course.name, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("You are ${course.side.label}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = theme.dim, maxLines = 1)
            }
            // The way through the opening: a stop for each chapter, and a whole game at the end.
            Box(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 12.dp), Alignment.Center) {
                val stops = course.chapters.size + 1
                Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                    val step = size.width / stops
                    drawLine(theme.outline, Offset(step / 2, size.height / 2), Offset(size.width - step / 2, size.height / 2), size.height)
                }
                Row {
                    for (item in course.chapters) Stop(
                        item.name, !isFull && item === chapter, item.lessons.all { learning.state(it) == Learning.State.KNOWN },
                        item.lessons.any { learning.state(it) != Learning.State.NEW }, marks(item.lessons), Modifier.weight(1f)) {
                        state.isFull = false
                        state.lesson = item.lessons.firstOrNull { learning.state(it) != Learning.State.KNOWN } ?: item.lessons.first()
                    }
                    Stop("Game", isFull, false, false, false, Modifier.weight(1f)) { state.isFull = true }
                }
            }
            Row(Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                if (!isFull && chapter.lessons.size > 1) for (item in chapter.lessons) {
                    val isPicked = item === lesson
                    Box(
                        Modifier.pressable { state.lesson = item }.height(36.dp).clip(RoundedCornerShape(12.dp)).background(if (isPicked) theme.selected else theme.panel)
                            .semantics { selected = isPicked }.padding(horizontal = 11.dp), Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                item.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                color = if (learning.state(item) == Learning.State.KNOWN) theme.accent else if (isPicked) theme.text else theme.dim)
                            if (marks(listOf(item))) Mark()
                        }
                    }
                }
            }
            val board = minOf(height - picture - 46.dp - 54.dp - 46.dp - 62.dp - 64.dp - 14.dp, width - 60.dp)
            val before = remember(lesson, isFull) { lesson.line.take(if (isFull) course.start.size else lesson.ply) }
            val position = remember(before) { before.position }
            Box(Modifier.size(board)) {
                BoardView(
                    position, course.side, Modifier.fillMaxSize(), if (isFull) before.lastOrNull() else null,
                    if (isFull) emptyList() else listOf(Arrow(lesson.line[lesson.ply], theme.accent)), corners = 12.dp)
            }
            Column(Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 18.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Text(
                    if (isFull) "A whole game against any answer" else lesson.title, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                val share = lesson.share
                if (!isFull && share != null) Text(
                    "$share in 100 players choose ${position.san(lesson.line[lesson.ply])}", fontSize = 15.sp, lineHeight = 19.sp, color = theme.dim, maxLines = 1)
            }
            val hole = if (isFull) null else remember(lesson, model.holes) { model.hole(lesson, course) }
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                val isNew = learning.state(lesson) == Learning.State.NEW
                fun begin() {
                    state.lesson = null
                    if (isFull) model.playFull(course) else model.learn(lesson)
                }
                if (hole != null) MainButton("Fix your mistake", Modifier.weight(1f)) {
                    model.train(hole)
                    toBoard()
                }
                MainButton(
                    when {
                        isFull -> "Play"
                        isNew -> "Learn it"
                        learning.state(lesson) == Learning.State.LEARNED -> "Do it without help"
                        else -> "Play again"
                    }, Modifier.weight(1f), isQuiet = hole != null, onClick = ::begin)
            }
        }
    }
}

/** One chapter on the way through an opening. */
@Composable
private fun Stop(text: String, isPicked: Boolean, isDone: Boolean, isBegun: Boolean, hasMistake: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val theme = Palette.theme
    Box(modifier.height(54.dp).pressable(onClick = onClick).semantics { selected = isPicked }, Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 3.dp).height(38.dp).clip(RoundedCornerShape(19.dp))
                .background(if (isDone) theme.accent else if (isPicked) theme.selected else theme.raised)
                .then(if (isPicked || isBegun) Modifier.border(2.dp, if (isPicked && isDone) theme.text else if (isPicked || !isDone) theme.accent else theme.raised, RoundedCornerShape(19.dp)) else Modifier),
            Alignment.Center,
        ) { Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (isDone) theme.ink else theme.text, maxLines = 1, softWrap = false) }
        if (hasMistake) Mark(Modifier.align(Alignment.TopEnd).offset((-3).dp, 5.dp))
    }
}

/** A mistake the player repeats lies here. */
@Composable
fun Mark(modifier: Modifier = Modifier, size: Dp = 11.dp) = Box(
    modifier.size(size).background(Palette.theme.background, CircleShape).padding(2.dp).background(Palette.theme.bad, CircleShape)
        .semantics { contentDescription = "A mistake you repeat" })

/** A lesson, on the same board as the mistakes. */
@Composable
private fun LessonBoard(model: AppModel, course: Course, onDone: () -> Unit) = Column(Modifier.fillMaxSize()) {
    val theme = Palette.theme
    val round = model.lessonRound
    TopRow(model, onDone) {
        Text(course.name, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        EngineSwitch(model)
    }
    val lesson = round.lesson ?: return
    val isOver = round.phase == Round.Phase.ENDED
    BoardScreen(model, round, { isSmall ->
        Column(Modifier.fillMaxWidth().padding(18.dp, if (isSmall) 8.dp else 14.dp, 18.dp, 0.dp), Arrangement.spacedBy(if (isSmall) 8.dp else 12.dp)) {
            Text(
                if (round.isFull) "A whole game" else lesson.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // One piece for each small game.
            if (!round.isFull) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
                round.games.forEachIndexed { i, _ ->
                    val isDone = i < round.game || isOver || round.isFree
                    Box(Modifier.weight(1f).height(6.dp).background(if (isDone) theme.accent else if (i == round.game) theme.branch else theme.raised, CircleShape))
                }
            }
        }
    }) {
        if (isOver && !round.isFree) {
            Spacer(Modifier.weight(1f))
            MainButton("Play on", isQuiet = true, onClick = round::playOn)
            MainButton("Done", onClick = onDone)
        } else {
            HintButton(round)
            Spacer(Modifier.weight(1f))
            if (round.isFree) MainButton("Done", isQuiet = !isOver, onClick = onDone)
        }
    }
}
