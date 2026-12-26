package com.rashadmb.chess.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rashadmb.chess.AppModel
import com.rashadmb.chess.core.Idea
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.PlayOn
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Slip
import com.rashadmb.chess.core.Square
import com.rashadmb.chess.core.Strategy
import com.rashadmb.chess.core.StrategyBook
import com.rashadmb.chess.core.Verdict
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Plays on against the engine from where a prepared line ends. A move that gives something away stops the game: the
 * engine shows its lines, and the move can be taken back. [starts] holds the lines to start from, by opening.
 * [isFrequent] when these are positions from games rather than the ends of lines.
 */
class PlayOnSession(private val model: AppModel, val side: Side, val starts: Map<String, List<List<Move>>>, val isFrequent: Boolean = false) {
    sealed interface Phase {
        /** Looking for what to do from here, before the player's first move. */
        data object Planning : Phase

        /** The plan is on the board. */
        data object Briefing : Phase

        /** The opponent is about to move. */
        data object Replying : Phase
        data object Asking : Phase
        data class Checking(val move: Move, val before: List<Move>) : Phase
        data class Stopped(val slip: Slip) : Phase {
            /** Anything less was playable, so the game may go on. */
            val isMistake get() = slip.cost >= PlayOn.THRESHOLD
        }
        data object Finished : Phase
    }

    var phase by mutableStateOf<Phase>(Phase.Replying)
        private set
    var path by mutableStateOf(emptyList<Move>())
        private set

    /** The evaluation in centipawns for White. */
    var score by mutableStateOf<Int?>(null)
        private set
    var good by mutableIntStateOf(0)
        private set
    var slips by mutableStateOf(emptyList<Slip>())
        private set

    /** Moves that were playable, when there was something clearly better. */
    var inaccuracies by mutableStateOf(emptyList<Slip>())
        private set

    /** The square of the piece to move, once the player asked for help. */
    var hint by mutableStateOf<Square?>(null)
        private set

    /** The player's winning chance after their first and their latest move. */
    var chances by mutableStateOf<Pair<Double, Double>?>(null)
        private set
    var isGameOver by mutableStateOf(false)
        private set

    /** What the player could do from where they took over, or null when that isn't clear. */
    var plan by mutableStateOf<Strategy?>(null)
        private set

    /** What the opponent could do from there. */
    var theirPlan by mutableStateOf<Strategy?>(null)
        private set

    /** How long [path] was when the plan was made, or null before that. */
    private var planned: Int? = null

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

    /** What is left of a plan: ideas whose piece is still on its way. */
    fun rest(plan: Strategy?): Strategy? {
        val played = path.drop(planned ?: return null)
        return plan?.ideas?.mapNotNull { it.after(played).rest }?.ifEmpty { null }?.let { Strategy(plan.side, it) }
    }

    /** The ideas of the player's plan, and whether they were carried out. */
    val planResults: List<Pair<Idea, Boolean>>
        get() = plan?.ideas.orEmpty().map { it to it.after(path.drop(planned ?: path.size)).isDone }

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
        score = null
        good = 0
        slips = emptyList()
        inaccuracies = emptyList()
        chances = null
        plan = null
        theirPlan = null
        planned = null
        goOn()
    }

    private fun goOn() {
        hint = null
        isGameOver = position.legalMoves().isEmpty()
        phase = when {
            isGameOver -> Phase.Finished
            position.turn != side -> Phase.Replying
            good >= PlayOn.MOVES || good + inaccuracies.size >= PlayOn.LIMIT -> Phase.Finished
            planned == null && path.size >= StrategyBook.FIRST_PLY -> Phase.Planning
            else -> Phase.Asking
        }
    }

    fun showPlan() {
        if (phase == Phase.Asking) phase = Phase.Briefing
    }

    fun hidePlan() {
        if (phase == Phase.Briefing) phase = Phase.Asking
    }

    /** Does what the phase calls for: the opponent's move, a look at the player's, or the evaluation. */
    suspend fun advance() {
        when (val now = phase) {
            Phase.Replying -> {
                val move = model.reply(path, side)
                delay(500)
                if (move == null) {
                    phase = Phase.Finished
                } else {
                    path = path + move
                    goOn()
                }
            }
            Phase.Planning -> {
                val found = model.strategy(position, side)
                planned = path.size
                plan = found
                phase = if (found == null) Phase.Asking else Phase.Briefing
            }
            Phase.Briefing -> {
                if (path.size == planned && theirPlan == null) theirPlan = model.strategy(position, side.other)
                model.whiteScore(path)?.let { score = it }
            }
            is Phase.Checking -> check(now)
            Phase.Asking -> model.whiteScore(path)?.let { score = it }
            else -> {}
        }
    }

    fun play(move: Move) {
        if (phase != Phase.Asking) return
        phase = Phase.Checking(move, path)
        path = path + move
    }

    private suspend fun check(now: Phase.Checking) {
        val check = model.check(now.move, now.before)
        if (check.score != null) score = if (side == Side.WHITE) check.score else -check.score
        if (check.slip != null) {
            val stop = Phase.Stopped(check.slip)
            if (stop.isMistake) slips = slips + check.slip else inaccuracies = inaccuracies + check.slip
            phase = stop
        } else {
            good++
            keepGoing()
        }
    }

    /** Leaves the player's last move on the board. */
    fun keepGoing() {
        score?.let {
            val chance = Verdict.winChance(if (side == Side.WHITE) it else -it)
            chances = (chances?.first ?: chance) to chance
        }
        goOn()
    }

    /** Back to the position before the slip. */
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
    BackHandler(onBack = onClose)
    LaunchedEffect(session, session.phase, session.path) { session.advance() }
    LaunchedEffect(session.good) { if (session.good > 0) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    LaunchedEffect(session.slips.size) { if (session.slips.isNotEmpty()) haptics.performHapticFeedback(HapticFeedbackType.Reject) }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        CloseBar(onClose, { if (session.starts.size > 1) OpeningMenu(session) }) {
            if (course != null) StepBar(Step.PLAY_ON) else Text("Play on", style = MaterialTheme.typography.titleMedium)
        }
        if (session.phase == PlayOnSession.Phase.Finished) Result(session, course, onClose) else Game(model, session)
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
private fun Game(model: AppModel, session: PlayOnSession) = Column(Modifier.fillMaxSize()) {
    val path = session.path
    val stopped = session.phase as? PlayOnSession.Phase.Stopped
    val player = remember(stopped) { stopped?.let { LinePlayer(it.slip) } }
    val score = player?.score ?: session.score
    val isBriefing = session.phase == PlayOnSession.Phase.Briefing
    var showsTheirs by remember(isBriefing, path) { mutableStateOf(false) }
    val own = remember(isBriefing, path, session.plan) { if (isBriefing) session.rest(session.plan) else null }
    val theirs = remember(isBriefing, path, session.theirPlan) { if (isBriefing) session.rest(session.theirPlan) else null }
    val shown = if (showsTheirs) theirs else own
    Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
                Text(
                    remember(path, model.book) { model.book.name(path)?.name } ?: "Opening", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (score != null) Text(evaluation(score, Side.WHITE), color = Palette.dim, style = MaterialTheme.typography.titleMedium)
            }
            MoveStrip(path, path.size)
        }
        EvaluatedBoard(
            score, player?.position ?: remember(path) { path.position }, session.side, player?.lastMove ?: path.lastOrNull(),
            routes = shown?.ideas.orEmpty().mapIndexed { i, idea -> RouteArrow(idea.route, i + 1, if (shown?.side == session.side) Palette.plan else Palette.threat) },
            hint = session.hint.takeIf { stopped == null }, onMove = if (session.phase == PlayOnSession.Phase.Asking) session::play else null)
        if (stopped != null && player != null) {
            val name = stopped.slip.position.san(stopped.slip.move)
            if (stopped.isMistake) SlipPanel(player, "$name is a mistake", Palette.loss, stopped.slip.problem)
            else SlipPanel(player, "$name is playable, but not best", Color.White, null)
        } else if (shown != null) {
            PlanText(shown, session, theirs != null, showsTheirs) { showsTheirs = it }
        } else {
            Status(session)
        }
    }
    if (isBriefing) {
        ProminentButton("Play it", Modifier.fillMaxWidth().padding(16.dp, 8.dp), onClick = session::hidePlan)
    } else if (stopped == null) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Progress(session.good, PlayOn.MOVES)
            Text("${session.good} of ${PlayOn.MOVES} good moves", color = Palette.dim)
        }
    } else {
        Row(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
            if (!stopped.isMistake) PlainButton("Keep going", Modifier.weight(1f).heightIn(min = 48.dp), onClick = session::keepGoing)
            ProminentButton("Try again", Modifier.weight(1f), onClick = session::takeBack)
        }
    }
}

/** Under the arrows: what they are for. */
@Composable
private fun PlanText(plan: Strategy, session: PlayOnSession, hasTheirs: Boolean, showsTheirs: Boolean, onSelect: (Boolean) -> Unit) {
    val position = session.position
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        if (hasTheirs) Segments(listOf(false to "Your plan", true to "Their plan"), showsTheirs, Modifier.fillMaxWidth(), fill = true, onSelect = onSelect)
        Text(remember(plan, position) { plan.title(position.king(plan.side.other)) }, style = MaterialTheme.typography.titleMedium)
        Text(remember(plan, position) { plan.text(position, session.side) }, color = Palette.dim)
    }
}

@Composable
private fun Status(session: PlayOnSession) {
    val scope = rememberCoroutineScope()
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        when (session.phase) {
            PlayOnSession.Phase.Asking -> {
                Text(
                    if (!session.isFresh) "Your move" else if (session.isFrequent) "You often get here. What now?" else "Your line ends here. What now?", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium)
                if (remember(session.path, session.plan) { session.rest(session.plan) } != null) PlainButton("Plan", Modifier.padding(end = 8.dp), onClick = session::showPlan)
                PlainButton("Hint", enabled = session.hint == null) { scope.launch { session.showHint() } }
            }
            is PlayOnSession.Phase.Checking -> Waiting("Checking your move")
            PlayOnSession.Phase.Planning -> Waiting("Looking for a plan")
            else -> Text("${session.side.other.label} is thinking", color = Palette.dim)
        }
    }
}

@Composable
private fun Result(session: PlayOnSession, course: Course?, onClose: () -> Unit) = Column(Modifier.fillMaxSize()) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(4.dp)) {
            Text(title(session), style = MaterialTheme.typography.titleLarge)
            session.chances?.let { (first, last) ->
                Text("Your winning chance went from ${first.roundToInt()}% to ${last.roundToInt()}%.", color = Palette.dim)
            }
        }
        EvaluatedBoard(session.score, session.position, session.side, session.path.lastOrNull())
        if (session.plan != null) PlanResults(session)
        val slips = session.slips + session.inaccuracies
        if (slips.isNotEmpty()) {
            Text("What was better", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(slips) { slip ->
                    Column(Modifier.width(92.dp), Arrangement.spacedBy(4.dp)) {
                        BoardView(
                            slip.position, session.side,
                            arrows = listOf(Arrow(slip.move, Palette.loss), Arrow(slip.better, Palette.win)))
                        Text(
                            "${slip.position.san(slip.better)}, not ${slip.position.san(slip.move)}",
                            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    Column(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
        if (course != null) ProminentButton("Finish ${course.name}", Modifier.fillMaxWidth(), onClick = onClose)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlainButton("Play again", Modifier.weight(1f).heightIn(min = 48.dp), onClick = session::replay)
            if (course != null) PlainButton("Next position", Modifier.weight(1f).heightIn(min = 48.dp), onClick = session::newGame)
            else ProminentButton("Next position", Modifier.weight(1f), onClick = session::newGame)
        }
    }
}

/** How much of the plan the player got in, in one row. */
@Composable
private fun PlanResults(session: PlayOnSession) = Row(
    Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically
) {
    Text("Your plan", style = MaterialTheme.typography.titleMedium)
    for ((idea, isDone) in session.planResults) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (isDone) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked, if (isDone) "Done" else "Not yet",
                Modifier.size(18.dp), tint = if (isDone) Palette.win else Palette.dim)
            Text(idea.name, color = if (isDone) Color.White else Palette.dim)
        }
    }
}

private fun title(session: PlayOnSession) = when {
    session.isGameOver -> if (session.position.isCheck) "Checkmate" else "Stalemate"
    session.slips.isNotEmpty() -> "Done, with ${counted(session.slips.size, "mistake")} on the way"
    session.inaccuracies.isEmpty() -> "${counted(session.good, "good move")} in a row"
    else -> "${session.good} of ${counted(session.good + session.inaccuracies.size, "move")} were good"
}
