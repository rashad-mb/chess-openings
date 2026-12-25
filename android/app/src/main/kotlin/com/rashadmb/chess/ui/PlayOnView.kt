package com.rashadmb.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.PlayOn
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Square
import com.rashadmb.chess.core.Verdict
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Plays on against the engine from where a prepared line ends. A serious mistake stops the game, is explained, and can
 * be taken back. [starts] holds the lines to start from, by opening. [isFrequent] when these are positions from games
 * rather than the ends of lines.
 */
class PlayOnSession(private val model: AppModel, val side: Side, val starts: Map<String, List<List<Move>>>, val isFrequent: Boolean = false) {
    sealed interface Phase {
        /** The opponent is about to move. */
        data object Replying : Phase
        data object Asking : Phase
        data class Checking(val move: Move, val before: List<Move>) : Phase
        data class Stopped(val slip: Slip) : Phase
        data object Finished : Phase
    }

    data class Slip(val path: List<Move>, val position: Position, val move: Move, val better: Move)

    var phase by mutableStateOf<Phase>(Phase.Replying)
        private set
    var path by mutableStateOf(emptyList<Move>())
        private set
    var good by mutableIntStateOf(0)
        private set
    var slips by mutableStateOf(emptyList<Slip>())
        private set

    /** Moves that were playable, when there was something clearly better. */
    var inaccuracies by mutableStateOf(emptyList<Slip>())
        private set

    /** Said about the player's last move. */
    var note by mutableStateOf<String?>(null)
        private set

    /** The square of the piece to move, once the player asked for help. */
    var hint by mutableStateOf<Square?>(null)
        private set

    /** The player's winning chance after their first and their latest move. */
    var chances by mutableStateOf<Pair<Double, Double>?>(null)
        private set
    var isGameOver by mutableStateOf(false)
        private set

    /** Null for all openings. */
    var opening by mutableStateOf<String?>(null)
        private set
    private var start = emptyList<Move>()
    private var upcoming = emptyList<List<Move>>()

    init {
        newGame()
    }

    val position get() = path.position

    /** Whether the player is about to make their first move. */
    val isFresh get() = path.size <= start.size + 1

    fun choose(opening: String?) {
        if (opening == this.opening) return
        this.opening = opening
        upcoming = emptyList()
        newGame()
    }

    fun newGame() {
        if (upcoming.isEmpty()) upcoming = (opening?.let { starts[it].orEmpty() } ?: starts.values.flatten()).shuffled()
        start = upcoming.firstOrNull() ?: return
        upcoming = upcoming.drop(1)
        replay()
    }

    /** The same position from the beginning. */
    fun replay() {
        path = start
        good = 0
        slips = emptyList()
        inaccuracies = emptyList()
        note = null
        chances = null
        goOn()
    }

    private fun goOn() {
        hint = null
        isGameOver = position.legalMoves().isEmpty()
        phase = when {
            isGameOver -> Phase.Finished
            position.turn != side -> Phase.Replying
            good >= PlayOn.MOVES || good + inaccuracies.size >= PlayOn.LIMIT -> Phase.Finished
            else -> Phase.Asking
        }
    }

    /** Does what the phase calls for: the opponent's move, or a look at the player's. */
    suspend fun advance() {
        when (val now = phase) {
            Phase.Replying -> reply()
            is Phase.Checking -> check(now)
            else -> {}
        }
    }

    private suspend fun reply() {
        val position = position
        val played = model.tree(side)[position.key]?.branches.orEmpty()
        // The engine is only needed where the player's opponents haven't shown what they play.
        val engine = if (played.any { it.tally.total >= 2 }) emptyList() else model.suggest(position)
        delay(500)
        val move = PlayOn.reply(played, engine, Random.nextDouble())
        if (move == null) {
            phase = Phase.Finished
            return
        }
        path = path + move
        goOn()
    }

    fun play(move: Move) {
        if (phase != Phase.Asking) return
        phase = Phase.Checking(move, path)
        path = path + move
    }

    private suspend fun check(now: Phase.Checking) {
        val position = now.before.position
        val verdict = model.verdict(now.move, position, PlayOn.TOLERANCE)
        if (verdict != null && verdict.best != now.move && verdict.cost >= PlayOn.THRESHOLD) {
            val slip = Slip(now.before, position, now.move, verdict.best)
            slips = slips + slip
            phase = Phase.Stopped(slip)
            return
        }
        if (verdict != null) {
            val chance = Verdict.winChance(verdict.playedScore)
            chances = (chances?.first ?: chance) to chance
        }
        if (verdict != null && verdict.best != now.move && verdict.cost >= PlayOn.TOLERANCE) {
            inaccuracies = inaccuracies + Slip(now.before, position, now.move, verdict.best)
            note = "${position.san(now.move)} is playable, but ${position.san(verdict.best)} was better."
        } else {
            good++
            note = null
        }
        goOn()
    }

    /** Back to the position before the mistake. */
    fun takeBack() {
        path = (phase as? Phase.Stopped)?.slip?.path ?: return
        goOn()
    }

    suspend fun showHint() {
        val position = position
        val best = model.suggest(position).firstOrNull()?.move
        if (this.position == position && phase == Phase.Asking) hint = best?.from
    }
}

@Composable
fun PlayOnView(model: AppModel, session: PlayOnSession, course: Course?, onClose: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val phase = session.phase
    BackHandler(onBack = onClose)
    LaunchedEffect(session, phase, session.path) { session.advance() }
    LaunchedEffect(session.good) { if (session.good > 0) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    LaunchedEffect(session.slips.size) { if (session.slips.isNotEmpty()) haptics.performHapticFeedback(HapticFeedbackType.Reject) }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        CloseBar(onClose, { if (session.starts.size > 1) OpeningMenu(session) }) {
            if (course != null) StepBar(Step.PLAY_ON) else Text("Play on", style = MaterialTheme.typography.titleMedium)
        }
        when (phase) {
            is PlayOnSession.Phase.Stopped -> key(session.slips.size) { Stopped(model, session, phase.slip) }
            PlayOnSession.Phase.Finished -> Result(session, course, onClose)
            else -> Game(model, session)
        }
    }
}

@Composable
private fun OpeningMenu(session: PlayOnSession) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton({ isOpen = true }) { Icon(Icons.Outlined.FilterList, "Opening", tint = Palette.brand) }
        DropdownMenu(isOpen, { isOpen = false }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            for (name in listOf(null) + session.starts.keys.sorted()) {
                DropdownMenuItem(
                    text = { Text(name ?: "All ${session.side.label} openings") },
                    onClick = {
                        isOpen = false
                        session.choose(name)
                    },
                    trailingIcon = { if (name == session.opening) Icon(Icons.Outlined.Check, "Selected", tint = Palette.brand) })
            }
        }
    }
}

@Composable
private fun Game(model: AppModel, session: PlayOnSession) {
    val path = session.path
    val phase = session.phase
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                remember(path, model.book) { model.book.name(path)?.name } ?: "Opening", Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MoveStrip(path, path.size)
        }
        BoardView(
            remember(path) { path.position }, session.side, Modifier.padding(horizontal = 8.dp), path.lastOrNull(), hint = session.hint,
            onMove = if (phase == PlayOnSession.Phase.Asking) session::play else null)
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            when (phase) {
                PlayOnSession.Phase.Asking -> {
                    Text(
                        if (!session.isFresh) "Your move" else if (session.isFrequent) "You often get here. What now?" else "Your line ends here. What now?", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium)
                    PlainButton("Hint", enabled = session.hint == null) { scope.launch { session.showHint() } }
                }
                is PlayOnSession.Phase.Checking -> Waiting("Checking your move")
                else -> Text("${session.side.other.label} is thinking", color = Palette.dim)
            }
        }
        session.note?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = Palette.dim) }
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Progress(session.good, PlayOn.MOVES)
            Text("${session.good} of ${PlayOn.MOVES} good moves", color = Palette.dim)
        }
    }
}

@Composable
private fun Stopped(model: AppModel, session: PlayOnSession, slip: PlayOnSession.Slip) = Column(Modifier.fillMaxSize()) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp),
        Arrangement.spacedBy(14.dp),
    ) {
        Text("${slip.position.san(slip.move)} is a mistake", color = Palette.loss, style = MaterialTheme.typography.titleLarge)
        CompareView(model, slip.position, slip.path, slip.move, slip.better)
    }
    ProminentButton("Try again", Modifier.fillMaxWidth().padding(16.dp, 8.dp), onClick = session::takeBack)
}

@Composable
private fun Result(session: PlayOnSession, course: Course?, onClose: () -> Unit) = Column(Modifier.fillMaxSize()) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 16.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        Text(title(session), style = MaterialTheme.typography.titleLarge)
        session.chances?.let { (first, last) ->
            Text("Your winning chance went from ${first.roundToInt()}% to ${last.roundToInt()}%.", color = Palette.dim)
        }
        BoardView(session.position, session.side, lastMove = session.path.lastOrNull())
        Slips("What went wrong", session.slips, session.side)
        Slips("What was playable, but not best", session.inaccuracies, session.side)
    }
    Column(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
        if (course != null) {
            ProminentButton("Finish ${course.name}", Modifier.fillMaxWidth(), onClick = onClose)
            PlainButton("Next position", Modifier.fillMaxWidth(), onClick = session::newGame)
        } else {
            ProminentButton("Next position", Modifier.fillMaxWidth(), onClick = session::newGame)
        }
        PlainButton("Play this one again", Modifier.fillMaxWidth(), onClick = session::replay)
    }
}

@Composable
private fun Slips(title: String, slips: List<PlayOnSession.Slip>, side: Side) {
    if (slips.isNotEmpty()) Text(title, style = MaterialTheme.typography.titleMedium)
    for (slip in slips) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            BoardView(
                slip.position, side, Modifier.width(92.dp),
                arrows = listOf(Arrow(slip.move, Palette.loss), Arrow(slip.better, Palette.win)))
            Text(
                "${slip.position.san(slip.better)} instead of ${slip.position.san(slip.move)}",
                style = MaterialTheme.typography.titleMedium)
        }
    }
}

private fun title(session: PlayOnSession) = when {
    session.isGameOver -> if (session.position.isCheck) "Checkmate" else "Stalemate"
    session.slips.isNotEmpty() -> "Done, with ${counted(session.slips.size, "mistake")} on the way"
    session.inaccuracies.isEmpty() -> "${counted(session.good, "good move")} in a row"
    else -> "${session.good} of ${counted(session.good + session.inaccuracies.size, "move")} were good"
}
