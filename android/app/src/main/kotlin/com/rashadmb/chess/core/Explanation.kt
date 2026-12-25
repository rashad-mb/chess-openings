package com.rashadmb.chess.core

import kotlin.math.abs

/** Material on the board for one side, in pawns. */
fun Position.material(side: Side): Int = (0..63).sumOf { s ->
    if (this[s].belongsTo(side)) intArrayOf(0, 1, 3, 3, 5, 9, 0)[this[s].raw and 7] else 0
}

/** Whether a side may still castle at some point. */
fun Position.canCastle(side: Side) = castling and (if (side == Side.WHITE) 3 else 12) != 0

/** What happens after a move when both sides play well. [moves] begins with the move in question. */
data class Continuation(val start: Position, val moves: List<Move>) {

    /** Cut at the first quiet moment after [minimum] moves, so that it doesn't stop in the middle of an exchange. */
    fun settled(minimum: Int): Continuation {
        val count = (minimum until moves.size).firstOrNull(::isQuiet) ?: moves.size
        return Continuation(start, moves.take(count))
    }

    /** The position after the first [count] moves. */
    fun position(count: Int): Position = moves.take(count).fold(start) { p, move -> p.after(move) }

    /**
     * What concretely goes wrong for the player who made the first move, compared with a better move,
     * or null when there is only a worse position.
     */
    fun drawback(better: Continuation): String? {
        val side = start.turn
        val end = position(moves.size)
        if (end.turn == side && end.isCheck && end.legalMoves().isEmpty()) return "You get checkmated."

        val lost = better.balance - balance
        when {
            lost < 1 -> {}
            lost == 1 -> return "Compared with the better move, you end up a pawn down."
            lost == 2 -> return "Compared with the better move, you end up two pawns down."
            lost == 3 -> return "Compared with the better move, you end up a piece down."
            else -> return "Compared with the better move, you end up $lost pawns' worth of material down."
        }

        if (losesCastling && !better.losesCastling) return "Your king can't castle any more."
        return null
    }

    /**
     * Material lead of the player who made the first move. In the middle of an exchange the count means
     * nothing, so this looks at the last quiet moment.
     */
    private val balance: Int
        get() {
            var count = moves.size
            while (count > 1 && !isQuiet(count)) count--
            val quiet = position(count)
            return quiet.material(start.turn) - quiet.material(start.turn.other)
        }

    private val losesCastling: Boolean
        get() {
            val side = start.turn
            val castled = moves.withIndex().any { (ply, move) ->
                ply % 2 == 0 && position(ply)[move.from].kind == Kind.KING && abs(move.to - move.from) == 2
            }
            return start.canCastle(side) && !position(moves.size).canCastle(side) && !castled
        }

    /** Neither the last move nor the reply to it captures. */
    private fun isQuiet(count: Int): Boolean {
        if (!position(count - 1)[moves[count - 1].to].isEmpty) return false
        return count == moves.size || position(count)[moves[count].to].isEmpty
    }
}

/** Why one move is worse than another, in words. */
class Explanation(played: Continuation, better: Continuation) {
    /** What the opponent can do after the worse move, and what that leads to. */
    val problem: String

    /** What the better move does. */
    val solution: String

    init {
        val start = played.start
        val side = start.turn
        val wrongMove = played.moves[0]
        val rightMove = better.moves[0]
        val playedName = start.san(wrongMove)
        val betterName = start.san(rightMove)
        val wrong = start.after(wrongMove)
        val right = start.after(rightMove)
        val answer = played.moves.getOrNull(1)

        val sentences = ArrayList<String>()
        if (answer != null) {
            val reply = wrong.san(answer)
            val ideas = wrong.ideas(answer, side)
            sentences.add(
                if (ideas.isEmpty()) "${side.other.label}'s best answer to $playedName is $reply."
                else "$playedName allows $reply, which ${ideas.joinToString(" and ")}.")
        }
        sentences.add(played.drawback(better) ?: "It leaves you worse off than $betterName does.")
        problem = sentences.joinToString(" ")

        val reasons = ArrayList<String>()
        val ideas = start.ideas(rightMove, side)
        if (ideas.isNotEmpty()) reasons.add("$betterName ${ideas.joinToString(" and ")}.")
        // The worse move took a guard away from the square the opponent goes to.
        if (answer != null) {
            val target = answer.to
            if (wrong[target].belongsTo(side) && right[target] == wrong[target] && wrong.guards(target, side).isEmpty()) {
                right.guards(target, side).firstOrNull()?.let {
                    reasons.add("With $betterName, your ${right[it].kind!!.label} on ${squareName(it)} keeps protecting ${squareName(target)}.")
                }
            }
        }
        val good = if (reasons.isEmpty()) "$betterName keeps your position healthier." else reasons.joinToString(" ")
        // The same move a little later means that only the order was wrong.
        solution = good + when ((2 until better.moves.size step 2).firstOrNull { better.moves[it] == wrongMove }) {
            null -> ""
            2 -> " $playedName works right after it."
            else -> " $playedName comes a few moves later."
        }
    }
}
