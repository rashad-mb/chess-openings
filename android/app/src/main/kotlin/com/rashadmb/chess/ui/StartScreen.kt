package com.rashadmb.chess.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.R
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.parseMoves
import com.rashadmb.chess.core.position
import java.util.Locale
import kotlinx.coroutines.delay

/** The first screen after installing: a board shows what the app does, and one question follows. */
@Composable
fun StartScreen(model: AppModel) = BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(24.dp, 14.dp)) {
    var name by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    fun go() {
        focus.clearFocus()
        model.start(name)
    }
    // Set as soon as the player is known to exist.
    val isLoading = model.isStarting && model.player != null
    val demo = remember { Demo() }
    LaunchedEffect(isLoading) { if (isLoading) demo.reset() else demo.run() }
    // The keyboard takes most of the board's place.
    val board = minOf(maxWidth, maxHeight - 309.dp)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.height(38.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ic_app), null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
            Text("Patzer", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.weight(1f))
        AnimatedContent(
            if (isLoading) "Looking through your games" else demo.text, Modifier.height(46.dp),
            transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(0)) }, contentAlignment = Alignment.TopCenter, label = "line",
        ) { Text(it, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        if (board > 90.dp) {
            BoardView(
                demo.moves.position, Side.WHITE, Modifier.size(board).clearAndSetSemantics { }, demo.moves.lastOrNull(),
                corners = 10.dp, warning = demo.warning?.let { Warning(it, null) }, good = demo.good)
            if (isLoading) SearchProgress(model, Modifier.padding(top = 13.dp).width(board))
            else Row(Modifier.padding(top = 13.dp).height(18.dp).clearAndSetSemantics { }, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                for (i in 0 until 9) DemoDot(i, demo.closed)
            }
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().height(160.dp).padding(top = 20.dp)) {
            if (isLoading) Facts(model) else Column {
                NameField(name, { name = it }, ::go)
                Text(
                    model.startError.orEmpty(), Modifier.height(32.dp).padding(4.dp, 6.dp, 4.dp, 0.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = Palette.theme.bad, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                MainButton("Find my mistakes", Modifier.fillMaxWidth(), name.isNotBlank() && !model.isStarting, onClick = ::go)
            }
        }
    }
}

@Composable
private fun NameField(name: String, onChange: (String) -> Unit, onDone: () -> Unit) {
    val theme = Palette.theme
    BasicTextField(
        name, onChange, Modifier.fillMaxWidth().semantics { contentDescription = "Your chess.com name" }, singleLine = true,
        textStyle = TextStyle(theme.text, 18.sp, FontWeight.SemiBold), cursorBrush = SolidColor(theme.accent),
        keyboardOptions = usernameKeyboard, keyboardActions = KeyboardActions { onDone() },
    ) { field ->
        Box(
            Modifier.height(54.dp).background(theme.panel, RoundedCornerShape(16.dp)).border(2.dp, theme.outline, RoundedCornerShape(16.dp))
                .padding(horizontal = 18.dp), Alignment.CenterStart) {
            if (name.isEmpty()) Text("Your chess.com name", Modifier.clearAndSetSemantics { }, color = theme.dim, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            field()
        }
    }
}

/** What chess.com says about the player, while the search runs. */
@Composable
private fun Facts(model: AppModel) {
    val player = model.player ?: return
    var shown by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        repeat(3) {
            delay(if (it == 0) 300 else 450)
            shown++
        }
    }
    val favorite = player.favorite
    val facts = listOfNotNull(
        favorite?.let { it.replaceFirstChar(Char::uppercase) to "${player.ratings.getValue(it).now}" },
        player.ratings.values.sumOf { it.games }.takeIf { it > 0 }?.let { "Games, all time" to "%,d".format(Locale.ENGLISH, it) },
        player.since?.let { "Playing since" to "$it" })
    Row(Modifier.fillMaxWidth().padding(6.dp), Arrangement.SpaceBetween) {
        facts.forEachIndexed { i, (label, value) ->
            AnimatedVisibility(i < shown, enter = fadeIn(tween(350))) {
                Column {
                    Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.theme.dim)
                    Text(value, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun DemoDot(index: Int, closed: Int) {
    val theme = Palette.theme
    val isIn = index < Demo.FELL
    val isOut = !isIn && index < Demo.FELL + closed
    val color by animateColorAsState(if (isIn) theme.bad else if (isOut) theme.good else Color.Transparent, tween(250), label = "dot")
    Box(Modifier.size(12.dp).background(color, CircleShape).then(if (isIn || isOut) Modifier else Modifier.border(2.dp, theme.branch, CircleShape)))
}

/** The mistake, the way out, and the games after it, over and over. */
private class Demo {
    private val start = parseMoves("1. Nf3 d5 2. g3 Nf6 3. Bg2 Nc6 4. d3 e5 5. Nbd2 Bc5 6. O-O O-O", 12)
    var moves by mutableStateOf(start)
        private set
    var warning by mutableStateOf<Move?>(null)
        private set
    var text by mutableStateOf(LINES[0])
        private set
    var good by mutableIntStateOf(0)
        private set
    var closed by mutableIntStateOf(0)
        private set

    fun reset() {
        moves = start
        warning = null
        closed = 0
    }

    suspend fun run() {
        val mistake = Move.of("f1e1")!!
        val answer = Move.of("c5f2")!!
        while (true) {
            reset()
            text = LINES[0]
            delay(1100)
            moves = start + mistake
            delay(700)
            warning = answer
            delay(1000)
            warning = null
            moves = start + mistake + answer
            delay(1500)
            moves = start
            text = LINES[1]
            delay(1000)
            moves = start + Move.of("e2e3")!!
            good++
            delay(1600)
            text = LINES[2]
            repeat(4) {
                delay(480)
                closed++
            }
            delay(2200)
        }
    }

    companion object {
        /** So many games in which the made-up player fell in. */
        const val FELL = 5
        private val LINES = listOf("Finds the mistake you keep making", "You fix it on the board", "Your next games show that it’s gone")
    }
}
