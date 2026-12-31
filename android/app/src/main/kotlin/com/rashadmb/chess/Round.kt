package com.rashadmb.chess

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.rashadmb.chess.core.Comments
import com.rashadmb.chess.core.Fact
import com.rashadmb.chess.core.Idea
import com.rashadmb.chess.core.Kind
import com.rashadmb.chess.core.Move
import com.rashadmb.chess.core.Position
import com.rashadmb.chess.core.ScoredMove
import com.rashadmb.chess.core.Side
import com.rashadmb.chess.core.Spot
import com.rashadmb.chess.core.Threat
import com.rashadmb.chess.core.Verdict
import com.rashadmb.chess.core.position
import com.rashadmb.chess.core.squareName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One position on the board. The usual mistake plays itself first, with what it allows and what that costs. Then the
 * player finds [GOAL] good moves, and a costly one is punished and taken back. The plan ends it.
 */
class Round(private val model: AppModel, private val scope: CoroutineScope) {
    enum class Phase {
        /** The moves up to the position play themselves. */
        RUNNING,
        /** The board shows something. A touch goes on. */
        SHOWING,
        /** The player is to move. */
        ASKING,
        THINKING,
        ENDED,
    }

    /** The line above the board. [isGood] gives it a color. */
    data class Note(val label: String = "", val value: String = "", val isGood: Boolean? = null) {
        constructor(fact: Fact, isGood: Boolean?) : this(fact.label, fact.value, isGood)
    }

    /** What the player's mistake allows, and the piece that would have prevented it. */
    class Aim(
        val answer: Move, val san: String, val guard: Move?, val isThreat: Boolean, val punishment: ScoredMove,
        /** The mistake itself, where it takes something protected. Its answer isn't on the board before, so there is nothing to stop. */
        val grab: NamedMove? = null)

    /** A move with its name. */
    class NamedMove(val move: Move, val san: String)

    /** The engine's best moves in the position after [path]. Old ones belong to the position before. */
    data class Lines(val path: List<Move>, val moves: List<ScoredMove>, val isOld: Boolean = false)

    var spot by mutableStateOf<Spot?>(null)
        private set
    var phase by mutableStateOf(Phase.RUNNING)
        private set
    val side get() = spot?.side ?: Side.WHITE

    /** The moves on the board. While something is shown there, or the player looks back, the game itself is in [path]. */
    var shown by mutableStateOf(emptyList<Move>())
        private set
    var path by mutableStateOf(emptyList<Move>())
        private set
    var note by mutableStateOf(Note())
        private set

    /** White's winning chance in percent. */
    var whiteChance by mutableStateOf(50.0)
        private set

    /** The answer that must not work, while it is pointed out. */
    var warning by mutableStateOf<Aim?>(null)
        private set

    /** How many good moves the player has found. */
    var good by mutableIntStateOf(0)
        private set

    /** How many costly ones. */
    var bad by mutableIntStateOf(0)
        private set

    /** First the piece, then the move. */
    var hintStep by mutableIntStateOf(0)
        private set
    var hint by mutableStateOf<Move?>(null)
        private set
    var lines by mutableStateOf<Lines?>(null)
        private set

    /** Shown when the position is over. */
    var plan by mutableStateOf(emptyList<Idea>())
        private set

    /** Whether the position comes back soon. */
    var isMissed = false
        private set

    /** Whether the engine's lines were open while the player had to find the first move. */
    var isAided = false
        private set

    /** Whether the player looks at an earlier position. */
    val isBack get() = (phase == Phase.ASKING || phase == Phase.ENDED) && shown.size < path.size

    private var aim: Aim? = null
    private var tries = 0
    private var threat: Threat? = null
    private var isPlayingLine = false
    private var job: Job? = null
    private var hintJob: Job? = null
    private var linesJob: Job? = null
    private var skip: (() -> Unit)? = null

    fun clear() {
        stop()
        spot = null
    }

    private fun stop() {
        job?.cancel()
        hintJob?.cancel()
        linesJob?.cancel()
        skip = null
    }

    fun start(spot: Spot) {
        stop()
        this.spot = spot
        phase = Phase.RUNNING
        path = emptyList()
        note = Note()
        whiteChance = 50.0
        good = 0
        bad = 0
        lines = null
        plan = emptyList()
        warning = null
        aim = null
        threat = null
        isMissed = false
        isAided = false
        isPlayingLine = false
        forgetHint()
        job = scope.launch { run(spot) }
    }

    private suspend fun run(spot: Spot) {
        var line = spot.path
        // A game that ended in the opening is taken up before its end.
        while (line.isNotEmpty() && line.position.legalMoves().isEmpty()) line = line.dropLast(2)
        val from = maxOf(0, line.size - RUN_UP)
        put(line.take(from))
        showing(Phase.RUNNING) {
            for (i in from until line.size) {
                delay(if (i == line.lastIndex) 260 else if (i == from) 200 else 95)
                put(line.take(i + 1))
            }
        }
        put(line)
        if (path.position.turn != side) {
            delay(300)
            val reply = model.suggest(path.position).firstOrNull()?.move ?: return end()
            put(path + reply)
        }
        val move = spot.move
        if (move != null && path.position.isLegal(move)) demonstrate(move, spot)
        note = task
        ask()
    }

    /** Shows something on the board until it is over or the player touches the board. */
    private suspend fun showing(phase: Phase = Phase.SHOWING, block: suspend () -> Unit) {
        this.phase = phase
        coroutineScope {
            val work = launch { block() }
            skip = { work.cancel() }
            work.join()
        }
        skip = null
    }

    /** Goes on at once while the board shows something, and back to the game from an earlier position. */
    fun touch() {
        skip?.invoke()
        if (isBack) look(path.size)
    }

    private fun put(path: List<Move>) {
        this.path = path
        display(path)
    }

    private fun display(moves: List<Move>) {
        shown = moves
        updateLines()
    }

    /** What the player has to do, always on the same line. */
    private val task get() = aim?.let {
        if (it.grab != null) Note("Better than", it.grab.san) else Note(if (it.isThreat) "Stop" else "Don’t allow", it.san)
    } ?: Note("Your move")

    // The mistake

    private suspend fun aim(move: Move, position: Position, answer: Move?): Aim? {
        val after = position.after(move)
        val replies = model.suggest(after)
        val hit = replies.firstOrNull { it.move == answer } ?: replies.firstOrNull() ?: return null
        val grab = if (position[move.to].kind != null && hit.move.to == move.to) NamedMove(move, position.san(move)) else null
        val guard = if (grab == null) Comments.lostGuard(position, move, hit.move.to) else null
        return Aim(hit.move, after.san(hit.move), guard, model.isThreat(hit.move, position), hit, grab)
    }

    /** What goes wrong, before the player moves: their usual move, what it allows, and what that costs. */
    private suspend fun demonstrate(move: Move, spot: Spot) = coroutineScope {
        val base = path
        val position = base.position
        note = if (spot.games > 1) Note("You played ${position.san(move)} in", "${spot.games} games") else Note("You played", position.san(move))
        // Not part of what a touch skips, because the task needs it.
        val finding = async { aim(move, position, spot.answer) }
        showing {
            delay(900)
            val aim = finding.await() ?: return@showing
            display(base + move)
            delay(700)
            warning = aim
            show(aim.punishment.score, position.after(move))
            note = if (aim.guard != null) Note("${name(position[move.from].kind)} no longer guards", squareName(aim.answer.to), false)
            else Note("${position.san(move)} ${if (aim.isThreat) "doesn’t stop" else "allows"}", aim.san, false)
            delay(1700)
            warning = null
            punish(base, move, aim.punishment)
        }
        aim = finding.await()
        warning = aim
        display(base)
        model.suggest(position).firstOrNull()?.let { show(it.score, position) }
        Unit
    }

    private fun name(kind: Kind?) = kind?.name.orEmpty().lowercase().replaceFirstChar(Char::uppercase)

    /** Plays the answer to a mistake until its price is on the board, and names it. */
    private suspend fun punish(base: List<Move>, move: Move, answer: ScoredMove) {
        val position = base.position
        val count = Comments.plies(position, move, answer.line)
        for (i in 1..count) {
            display(base + move + answer.line.take(i))
            delay(if (i < count) 700 else 350)
        }
        note = Note(Comments.wrong(position, move, answer), false)
        delay(2200)
    }

    // The player's move

    private suspend fun ask() {
        phase = Phase.ASKING
        tries = 0
        forgetHint()
        prepare()
    }

    private suspend fun prepare() {
        updateLines()
        val position = path.position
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

    /** [score] is for the side to move in [position], which has to be on the board. */
    private fun show(score: Int, position: Position) {
        if (shown.position == position) whiteChance = Verdict.winChance(if (position.turn == Side.WHITE) score else -score)
    }

    fun play(move: Move) {
        if (phase != Phase.ASKING || isBack) return
        job?.cancel()
        hintJob?.cancel()
        val before = path
        phase = Phase.THINKING
        warning = null
        note = Note()
        put(before + move)
        job = scope.launch { judge(move, before) }
    }

    private suspend fun judge(move: Move, before: List<Move>) {
        val position = before.position
        val danger = threat
        val best = model.suggest(position)
        val verdict = model.verdict(move, position)
        if (verdict == null || best.isEmpty()) {
            put(before)
            note = Note("Engine", "No answer, play again")
            phase = Phase.ASKING
            return
        }
        val after = position.after(move)
        val reply = model.suggest(after).firstOrNull()
        if (verdict.best != move && verdict.cost >= Verdict.COSTLY) return reject(move, before, verdict)
        val played = best.firstOrNull { it.move == move } ?: ScoredMove(move, verdict.playedScore, listOf(move) + reply?.line.orEmpty())
        accept(played, before, reply, danger)
    }

    private suspend fun accept(played: ScoredMove, before: List<Move>, reply: ScoredMove?, danger: Threat?) {
        val isFirst = good == 0
        val after = path.position
        good++
        show(reply?.score ?: -played.score, after)
        val aim = aim
        note = if (isFirst && aim != null) (if (aim.grab != null) Note("Better than", aim.grab.san, true) else Note("Avoids", aim.san, true))
        else Note(Comments.right(before.position, played, before.lastOrNull(), danger, reply, model.threat(after)), true)
        if (reply == null || good == GOAL) return end()
        showing { delay(1300) }
        phase = Phase.THINKING
        put(path + reply.move)
        if (path.position.legalMoves().isEmpty()) return end()
        delay(320)
        note = Note("Your move")
        ask()
    }

    /** A costly move plays on until its price is on the board, and is taken back. */
    private suspend fun reject(move: Move, before: List<Move>, verdict: Verdict) {
        val position = before.position
        isMissed = true
        tries++
        bad++
        val found = aim(move, position, spot?.answer?.takeIf { good == 0 })
        if (found != null) show(found.punishment.score, position.after(move)) else note = Note("Position", "A draw", false)
        showing {
            if (found == null) delay(2200)
            else {
                delay(520)
                punish(before, move, found.punishment)
            }
        }
        put(before)
        show(verdict.bestScore, position)
        if (good == 0 && found != null) {
            // What the first mistake allowed stays the task as long as it is the same.
            if (aim?.san != found.san) aim = found
            warning = aim
        }
        note = if (good == 0) task else Note("Your move")
        phase = Phase.ASKING
        // After two tries the piece is marked, so that nobody gets stuck.
        if (tries > 1 && hintStep == 0) {
            hint = verdict.best
            hintStep = 1
        }
        prepare()
    }

    private suspend fun end() {
        phase = Phase.ENDED
        warning = null
        forgetHint()
        if (path.position.legalMoves().isEmpty()) return
        delay(900)
        aim?.takeIf { good > 0 && it.grab == null }?.let {
            note = Note(it.san, "no longer works", true)
            delay(1700)
        }
        showPlan()
    }

    /** What to do next, by itself. */
    private suspend fun showPlan() {
        val ideas = plan.ifEmpty { model.plan(path.position, side) }
        if (ideas.isEmpty()) return
        plan = ideas
        note = Note("Your plan")
    }

    // Helpers

    val canHint get() = phase == Phase.ASKING && hintStep < 2 && !isBack

    fun help() {
        if (!canHint || hintJob?.isActive == true) return
        hintJob = scope.launch {
            val move = model.suggest(path.position).firstOrNull()?.move ?: return@launch
            if (phase != Phase.ASKING) return@launch
            hint = move
            hintStep++
            if (hintStep == 2) isMissed = true
        }
    }

    val canGoBack get() = (phase == Phase.ASKING || phase == Phase.ENDED) && shown.isNotEmpty()

    /** One move back or forward. The game waits. */
    fun step(by: Int) = look(shown.size + by)

    private fun look(ply: Int) {
        if (phase != Phase.ASKING && phase != Phase.ENDED || ply !in 0..path.size) return
        display(path.take(ply))
        val position = shown.position
        scope.launch { model.suggest(position).firstOrNull()?.let { show(it.score, position) } }
    }

    /** Keeps the engine's lines at the position on the board. Call it whenever that or the switch changes. */
    fun updateLines() {
        if (isPlayingLine) return
        linesJob?.cancel()
        val path = shown
        val position = path.position
        if (!model.showsLines || phase == Phase.RUNNING || position.legalMoves().isEmpty()) {
            lines = null
            return
        }
        if (phase == Phase.ASKING && good == 0 && !isBack) isAided = true
        if (lines?.path != path) lines = lines?.copy(isOld = true)
        linesJob = scope.launch {
            fun put(moves: List<ScoredMove>) {
                lines = Lines(path, moves.take(SHOWN))
                show(moves[0].score, position)
            }
            model.suggest(position).ifEmpty { null }?.let(::put) ?: return@launch
            model.deepen(position, ::put)
        }
    }

    /** Plays a line of the engine on the board, and then everything is back where it was. */
    fun preview(line: ScoredMove) {
        val from = lines?.takeIf { !it.isOld } ?: return
        val back = phase
        if (back != Phase.ASKING && back != Phase.ENDED) return
        job?.cancel()
        linesJob?.cancel()
        val chance = whiteChance
        val here = shown
        isPlayingLine = true
        job = scope.launch {
            showing {
                for (i in 1..minOf(8, line.line.size)) {
                    delay(520)
                    display(from.path + line.line.take(i))
                }
                delay(1100)
            }
            isPlayingLine = false
            phase = back
            shown = here
            whiteChance = chance
            if (back == Phase.ASKING) prepare() else {
                updateLines()
                showPlan()
            }
        }
    }

    companion object {
        /** So many good moves show that the player has understood it. */
        const val GOAL = 3

        /** So many moves before the position play themselves. */
        private const val RUN_UP = 12

        /** So many engine lines fit above the board. */
        const val SHOWN = 2
    }
}
