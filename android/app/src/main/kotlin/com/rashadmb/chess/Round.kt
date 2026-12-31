package com.rashadmb.chess

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.rashadmb.chess.core.Branch
import com.rashadmb.chess.core.Comments
import com.rashadmb.chess.core.Idea
import com.rashadmb.chess.core.Moment
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Outcome
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.StrategyBook
import com.rashadmb.chess.core.Threat
import com.rashadmb.chess.core.Verdict
import com.rashadmb.chess.core.label
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.pretty
import com.rashadmb.chess.core.sentence
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What can be open under the board. The plan is about where the pieces belong, the engine about the move just played. */
enum class Helper(val label: String) { PLAN("Plan"), ENGINE("Engine") }

/** "6 times" */
fun times(n: Int) = if (n == 1) "once" else if (n == 2) "twice" else "$n times"

/**
 * One game on the board. It runs to a position, the player moves, and the board answers: a good move gets a reply, a
 * costly one is punished and taken back. After [GOAL] good moves it is over.
 */
class Round(private val model: AppModel, private val scope: CoroutineScope) {
    enum class Phase {
        /** The moves up to the position play themselves. */
        RUNNING,
        /** The player is to move. */
        ASKING,
        THINKING,
        /** What a costly move ran into is on the board. */
        PUNISHING,
        /** A line of the engine plays itself. */
        PREVIEWING,
        ENDED,
    }

    /** Moves the engine compares, best first, and the one that was [played]. */
    class Comparison(val path: List<Move>, val moves: List<ScoredMove>, val played: Move?, val isBad: Boolean = false) {
        fun isWrong(item: ScoredMove) = isBad || Verdict.winChance(moves[0].score) - Verdict.winChance(item.score) >= Verdict.COSTLY
    }

    var moment by mutableStateOf<Moment?>(null)
        private set

    /** Set while only one branch is trained. */
    var branch by mutableStateOf<Branch?>(null)
        private set

    /** Picked from the list of games. */
    var isVisit by mutableStateOf(false)
        private set
    var phase by mutableStateOf(Phase.RUNNING)
        private set
    val side get() = moment?.side ?: Side.WHITE

    /** The moves on the board. While something is shown there, the game itself is in [path]. */
    var shown by mutableStateOf(emptyList<Move>())
        private set
    var path = emptyList<Move>()
        private set
    var text by mutableStateOf("")
        private set

    /** White's winning chance in percent. */
    var whiteChance by mutableStateOf(50.0)
        private set

    /** How many good moves the player has found. */
    var good by mutableIntStateOf(0)
        private set

    /** How many costly ones. */
    var bad by mutableIntStateOf(0)
        private set

    /** The second step of the hint shows the move. */
    var hintStep by mutableIntStateOf(0)
        private set
    var hint by mutableStateOf<Move?>(null)
        private set
    var comparison by mutableStateOf<Comparison?>(null)
        private set

    /** Null while it is being worked out. */
    var plan by mutableStateOf<List<Idea>?>(null)
        private set

    /** Whether the position it started from was missed. */
    var isMissed = false
        private set

    /** Later positions in which the player went wrong. */
    var slips = emptyList<Moment>()
        private set
    val isTouched get() = isMissed || good > 0

    private var startPly = 0
    private var tries = 0
    private var threat: Threat? = null
    private var job: Job? = null
    private var helperJob: Job? = null
    private var hintJob: Job? = null

    /** A touch on the board while it shows something. */
    private val touches = Channel<Unit>(Channel.CONFLATED)
    private var isHurried = false

    /** Empties the board, to go on with [branch] or with everything. */
    fun clear(branch: Branch?) {
        this.branch = branch
        moment = null
        isVisit = false
    }

    fun start(moment: Moment, isVisit: Boolean = false) {
        job?.cancel()
        helperJob?.cancel()
        hintJob?.cancel()
        this.moment = moment
        this.isVisit = isVisit
        phase = Phase.RUNNING
        path = emptyList()
        shown = emptyList()
        text = ""
        whiteChance = 50.0
        good = 0
        bad = 0
        comparison = null
        plan = null
        isMissed = false
        slips = emptyList()
        threat = null
        isHurried = false
        forgetHint()
        while (touches.tryReceive().isSuccess) Unit
        job = scope.launch { run(moment) }
    }

    private suspend fun run(moment: Moment) {
        var line = moment.path
        // A game that ended in the opening is taken up before its end.
        while (line.isNotEmpty() && line.position.legalMoves().isEmpty()) line = line.dropLast(2)
        for ((i, move) in line.withIndex()) {
            pause(if (i == 0) 200 else if (i == line.lastIndex) 260 else 95)
            put(path + move)
        }
        if (path.position.turn != side) {
            pause(300)
            val reply = model.reply(path, side) ?: return end()
            put(path + reply)
        }
        startPly = path.size
        text = opening(moment)
        ask()
    }

    /** Waits, unless the player touches the board. */
    private suspend fun pause(milliseconds: Long) {
        if (phase == Phase.RUNNING && isHurried) return
        if (withTimeoutOrNull(milliseconds) { touches.receive() } != null) isHurried = true
    }

    /** Goes on at once while the board shows something. */
    fun touch() {
        if (phase == Phase.RUNNING || phase == Phase.PUNISHING || phase == Phase.PREVIEWING) touches.trySend(Unit)
    }

    private fun put(path: List<Move>) {
        this.path = path
        shown = path
    }

    private fun opening(moment: Moment): String {
        val position = path.position
        val last = path.lastOrNull()?.let { "${position.turn.other.label} plays ${path.dropLast(1).position.san(it)}. " } ?: ""
        val played = moment.move?.let(position::pretty)
        return when (moment.reason) {
            Moment.Reason.MISTAKE -> if (moment.games > 1) "You played $played here in ${moment.games} games. What’s better?" else {
                val day = day.format(Instant.ofEpochSecond(moment.date).atZone(ZoneId.systemDefault()))
                val end = when (moment.outcome) {
                    Outcome.WIN -> "a win"
                    Outcome.DRAW -> "a draw"
                    Outcome.LOSS -> "a loss"
                }
                "$day, $end. You played $played here. What’s better?"
            }
            Moment.Reason.FREQUENT -> "${last}You’ve had this ${times(moment.games)} and won ${Math.round(moment.won * 100)}%."
            Moment.Reason.SLIP -> "You slipped here before. ${last}Your move."
            Moment.Reason.PICKED -> "${last}Your move."
        }
    }

    // The player's move

    private suspend fun ask() {
        phase = Phase.ASKING
        tries = 0
        forgetHint()
        val position = path.position
        updateHelper()
        // Asked for now, so that the answer to the player's move comes quickly.
        model.suggest(position).firstOrNull()?.let { show(it.score, position) }
        // It isn't pointed out before the player has moved, because seeing it is their job.
        threat = model.threat(position)
    }

    private fun forgetHint() {
        hintJob?.cancel()
        hintStep = 0
        hint = null
    }

    /** [score] is for the side to move. */
    private fun show(score: Int, position: Position) {
        whiteChance = Verdict.winChance(if (position.turn == Side.WHITE) score else -score)
    }

    fun play(move: Move) {
        if (phase != Phase.ASKING) return
        job?.cancel()
        hintJob?.cancel()
        val before = path
        put(before + move)
        phase = Phase.THINKING
        updateHelper()
        job = scope.launch { judge(move, before) }
    }

    private suspend fun judge(move: Move, before: List<Move>) {
        val position = before.position
        val danger = threat
        threat = null
        val after = position.after(move)
        val best = model.suggest(position)
        val verdict = model.verdict(move, position)
        if (verdict == null || best.isEmpty()) {
            put(before)
            text = "The engine didn’t answer. Play the move again."
            phase = Phase.ASKING
            updateHelper()
            return
        }
        val reply = model.suggest(after).firstOrNull()
        val played = best.firstOrNull { it.move == move } ?: ScoredMove(move, verdict.playedScore, listOf(move) + reply?.line.orEmpty())
        if (verdict.best == move || verdict.cost < Verdict.COSTLY) accept(played, before, best, reply, danger)
        else punish(played, before, verdict, reply, danger)
    }

    private suspend fun accept(played: ScoredMove, before: List<Move>, best: List<ScoredMove>, reply: ScoredMove?, danger: Threat?) {
        val position = before.position
        val after = path.position
        good++
        val rows = best.take(3).toMutableList()
        if (rows.none { it.move == played.move }) if (rows.size < 3) rows.add(played) else rows[2] = played
        comparison = Comparison(before, rows, played.move)
        updateHelper()
        reply?.let { show(it.score, after) } ?: show(-played.score, after)
        val old = moment?.move?.takeIf { before.size == startPly && it != played.move }
        var said = ""
        if (old != null) model.suggest(position.after(old)).firstOrNull()?.let {
            said = "Better. ${position.pretty(old)} ran into ${position.after(old).pretty(it.move)}."
        }
        if (said.isEmpty()) said = Comments.right(position, played, before.lastOrNull(), danger, reply, model.threat(after))
        if (said.isNotEmpty()) text = said
        if (reply == null) return end()
        delay(if (said.isEmpty()) 450 else 900)
        val answer = model.reply(path, side) ?: return end()
        val spoken = "${after.turn.label} plays ${after.san(answer)}."
        put(path + answer)
        if (good >= GOAL || path.position.legalMoves().isEmpty()) return end()
        text = if (said.isEmpty()) spoken else "$said $spoken"
        ask()
    }

    private suspend fun punish(played: ScoredMove, before: List<Move>, verdict: Verdict, reply: ScoredMove?, danger: Threat?) {
        val position = before.position
        miss(before)
        tries++
        comparison = Comparison(before, listOf(played), played.move, isBad = true)
        updateHelper()
        reply?.let { show(it.score, path.position) }
        val said = Comments.wrong(position, played.move, reply, danger)
        phase = Phase.PUNISHING
        while (touches.tryReceive().isSuccess) Unit
        if (reply != null) {
            pause(560)
            shown = path + reply.move
        }
        text = said
        bad++
        pause(3400)
        put(before)
        show(verdict.bestScore, position)
        phase = Phase.ASKING
        // After two tries the piece is marked, so that nobody gets stuck.
        if (tries > 1 && hintStep == 0) {
            hint = verdict.best
            hintStep = 1
        }
        updateHelper()
        threat = model.threat(position)
    }

    /** A miss belongs to the position it happened in, not to the game it came from. */
    private fun miss(path: List<Move>) {
        if (path.size <= startPly) {
            isMissed = true
            return
        }
        val slip = Moment(side, path, Moment.Reason.SLIP)
        if (slips.none { it.id == slip.id }) slips = slips + slip
    }

    private suspend fun end() {
        phase = Phase.ENDED
        forgetHint()
        val position = path.position
        updateHelper()
        val isOver = position.legalMoves().isEmpty()
        val score = model.suggest(position).firstOrNull()?.score
        if (score != null) show(score, position)
        val own = (score ?: 0) * if (position.turn == side) 1 else -1
        val result = when {
            isOver && position.isCheck -> if (position.turn == side) "Checkmate. You lost this one." else "Checkmate. You won."
            isOver -> "A draw."
            own > 250 -> "You came out winning."
            own > 70 -> "You came out better."
            own < -250 -> "You came out losing."
            own < -70 -> "You came out a bit worse."
            else -> "You came out level."
        }
        text = if (isMissed || slips.isNotEmpty()) "$result What you missed comes back later." else result
    }

    // Helpers

    val canHint get() = phase == Phase.ASKING && hintStep < 2

    /** First the piece, then the move. */
    fun help() {
        if (!canHint || hintJob?.isActive == true) return
        hintJob = scope.launch {
            val move = model.suggest(path.position).firstOrNull()?.move ?: return@launch
            if (phase != Phase.ASKING) return@launch
            hint = move
            hintStep++
            if (hintStep == 2) miss(path)
        }
    }

    fun toggle(helper: Helper) {
        model.open(if (model.helper == helper) null else helper)
        updateHelper()
    }

    private fun updateHelper() {
        helperJob?.cancel()
        if (phase != Phase.ASKING && phase != Phase.ENDED) return
        plan = null
        val path = path
        when (model.helper) {
            Helper.PLAN -> helperJob = scope.launch {
                val position = path.position
                // It must not give away the move that is being asked for.
                val hidden = HashSet<Move>()
                if (phase == Phase.ASKING) {
                    model.suggest(position).firstOrNull()?.let { hidden.add(it.move) }
                    if (path.size == startPly) moment?.move?.let(hidden::add)
                }
                plan = if (path.size < StrategyBook.FIRST_PLY - 1) emptyList() else model.plan(position, side, hidden)
            }
            Helper.ENGINE -> if (phase == Phase.ENDED) helperJob = scope.launch {
                model.suggest(path.position).ifEmpty { null }?.let { comparison = Comparison(path, it, null) }
            }
            null -> Unit
        }
    }

    /** What the open helper says when it has nothing to show. */
    val note: String?
        get() = when (model.helper) {
            Helper.PLAN -> plan?.let { if (it.isEmpty()) "No clear plan yet in this position." else it.sentence }
            Helper.ENGINE -> if (comparison == null) "Shows how your move compares, once you’ve played it." else null
            null -> null
        }

    /** Plays a line of the engine on the board, and then everything is back where it was. */
    fun preview(line: ScoredMove) {
        val from = comparison ?: return
        val back = phase
        if (back != Phase.ASKING && back != Phase.ENDED) return
        job?.cancel()
        phase = Phase.PREVIEWING
        while (touches.tryReceive().isSuccess) Unit
        isHurried = false
        val chance = whiteChance
        job = scope.launch {
            shown = from.path
            show(line.score, from.path.position)
            for (move in line.line.take(8)) {
                pause(520)
                if (isHurried) break
                shown = shown + move
            }
            if (!isHurried) pause(1100)
            shown = path
            whiteChance = chance
            phase = back
            updateHelper()
            if (back == Phase.ASKING && threat == null) threat = model.threat(path.position)
        }
    }

    companion object {
        /** The game is over after this many good moves. */
        const val GOAL = 8
        private val day = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
    }
}
