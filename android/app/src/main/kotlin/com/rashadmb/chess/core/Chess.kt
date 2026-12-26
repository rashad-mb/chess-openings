package com.rashadmb.chess.core

import kotlin.math.abs
import kotlinx.serialization.Serializable

// A port of Core/Chess.swift. Core/*.kt follows Core/*.swift file by file, so that both apps behave the same.

enum class Side {
    WHITE, BLACK;

    val other get() = if (this == WHITE) BLACK else WHITE
}

enum class Kind(val letter: String) {
    PAWN(""), KNIGHT("N"), BISHOP("B"), ROOK("R"), QUEEN("Q"), KING("K");

    /** 1 for a pawn to 6 for a king. */
    val number get() = ordinal + 1

    companion object {
        fun of(number: Int): Kind? = entries.getOrNull(number - 1)
    }
}

/** 0 is an empty square; otherwise the kind, plus 8 for black. */
@JvmInline
value class Piece(val raw: Int) {
    constructor(side: Side, kind: Kind) : this(kind.number or if (side == Side.BLACK) 8 else 0)

    val isEmpty get() = raw == 0
    val kind get() = Kind.of(raw and 7)
    val side get() = if (raw and 8 == 0) Side.WHITE else Side.BLACK

    fun belongsTo(side: Side) = raw != 0 && this.side == side

    /** Such as "wN". */
    val imageName get() = (if (side == Side.WHITE) "w" else "b") + " PNBRQK"[raw and 7]

    companion object {
        val NONE = Piece(0)
    }
}

/** Squares run from a1 = 0 to h8 = 63. */
typealias Square = Int

fun squareName(s: Square) = "${'a' + (s and 7)}${(s shr 3) + 1}"

private fun square(file: Char, rank: Char): Square? =
    if (file in 'a'..'h' && rank in '1'..'8') (file - 'a') + (rank - '1') * 8 else null

@JvmInline
@Serializable
value class Move(val raw: Int) {
    constructor(from: Square, to: Square, promotion: Kind? = null) :
        this(from or (to shl 6) or ((promotion?.number ?: 0) shl 12))

    val from: Square get() = raw and 63
    val to: Square get() = raw shr 6 and 63
    val promotion get() = Kind.of(raw shr 12)
    val uci get() = squareName(from) + squareName(to) + (promotion?.letter?.lowercase() ?: "")

    companion object {
        fun of(uci: String): Move? {
            if (uci.length != 4 && uci.length != 5) return null
            val from = square(uci[0], uci[1]) ?: return null
            val to = square(uci[2], uci[3]) ?: return null
            val promotion = when (uci.getOrNull(4)) {
                'n' -> Kind.KNIGHT
                'b' -> Kind.BISHOP
                'r' -> Kind.ROOK
                'q' -> Kind.QUEEN
                else -> null
            }
            return Move(from, to, promotion)
        }
    }
}

/** A position that never changes; moves make new ones. */
class Position private constructor(
    private val board: ByteArray,
    val turn: Side,
    /** Bits: 1 white short, 2 white long, 4 black short, 8 black long. */
    val castling: Int,
    enPassantTarget: Square?,
) {
    /** Set only when an en passant capture is actually legal, so that equal positions compare equal. */
    val enPassant: Square? = enPassantTarget?.takeIf(::isUsable)

    operator fun get(s: Square) = Piece(board[s].toInt())

    override fun equals(other: Any?) = other is Position && turn == other.turn && castling == other.castling &&
        enPassant == other.enPassant && board.contentEquals(other.board)

    override fun hashCode() = key.hashCode()

    /** FEN without move counters, which do not matter in openings. */
    val epd: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildString {
            for (rank in 7 downTo 0) {
                var gap = 0
                for (file in 0..7) {
                    val p = this@Position[rank * 8 + file]
                    if (p.isEmpty) {
                        gap++
                        continue
                    }
                    if (gap > 0) append(gap)
                    gap = 0
                    val letter = " PNBRQK"[p.raw and 7]
                    append(if (p.side == Side.WHITE) letter else letter.lowercaseChar())
                }
                if (gap > 0) append(gap)
                if (rank > 0) append('/')
            }
            append(if (turn == Side.WHITE) " w " else " b ")
            append("KQkq".filterIndexed { i, _ -> castling and (1 shl i) != 0 }.ifEmpty { "-" })
            append(' ')
            append(enPassant?.let(::squareName) ?: "-")
        }
    }

    val fen get() = "$epd 0 1"

    val key: Long by lazy(LazyThreadSafetyMode.PUBLICATION) {
        var h = 0L
        for (s in 0..63) if (board[s].toInt() != 0) h = h xor zobrist[board[s] * 64 + s]
        h = h xor zobrist[1024 + castling]
        enPassant?.let { h = h xor zobrist[1040 + it] }
        if (turn == Side.BLACK) h = h xor zobrist[1104]
        h
    }

    // Attacks

    fun isAttacked(s: Square, by: Side): Boolean = isAttacked(board, s, by)

    val isCheck get() = inCheck(board, turn)

    // Moves

    private fun targets(s: Square): List<Square> {
        val piece = this[s]
        val kind = piece.kind ?: return emptyList()
        val side = piece.side
        val result = ArrayList<Square>()
        fun jump(steps: Array<IntArray>) {
            for (d in steps) {
                val t = step(s, d[0], d[1])
                if (t >= 0 && !this[t].belongsTo(side)) result.add(t)
            }
        }
        fun slide(steps: Array<IntArray>) {
            for (d in steps) {
                var t = step(s, d[0], d[1])
                while (t >= 0 && !this[t].belongsTo(side)) {
                    result.add(t)
                    if (!this[t].isEmpty) break
                    t = step(t, d[0], d[1])
                }
            }
        }
        when (kind) {
            Kind.PAWN -> {
                val up = if (side == Side.WHITE) 1 else -1
                val one = step(s, 0, up)
                if (one >= 0 && this[one].isEmpty) {
                    result.add(one)
                    if (s shr 3 == (if (side == Side.WHITE) 1 else 6)) {
                        val two = step(one, 0, up)
                        if (this[two].isEmpty) result.add(two)
                    }
                }
                for (file in intArrayOf(-1, 1)) {
                    val t = step(s, file, up)
                    if (t >= 0 && (this[t].belongsTo(side.other) || t == enPassant)) result.add(t)
                }
            }
            Kind.KNIGHT -> jump(knightSteps)
            Kind.BISHOP -> slide(diagonal)
            Kind.ROOK -> slide(straight)
            Kind.QUEEN -> {
                slide(straight)
                slide(diagonal)
            }
            Kind.KING -> {
                jump(straight)
                jump(diagonal)
                val home = if (side == Side.WHITE) 4 else 60
                val rights = if (side == Side.WHITE) castling else castling shr 2
                if (s == home && rights and 3 != 0 && !isAttacked(home, side.other)) {
                    if (rights and 1 != 0 && this[home + 1].isEmpty && this[home + 2].isEmpty &&
                        !isAttacked(home + 1, side.other)
                    ) result.add(home + 2)
                    if (rights and 2 != 0 && this[home - 1].isEmpty && this[home - 2].isEmpty && this[home - 3].isEmpty &&
                        !isAttacked(home - 1, side.other)
                    ) result.add(home - 2)
                }
            }
        }
        return result
    }

    private fun isSafe(move: Move) = !inCheck(relocated(move, enPassant), turn)

    /** Legal destinations of the piece on [s]. */
    fun legalTargets(s: Square): List<Square> =
        if (this[s].belongsTo(turn)) targets(s).filter { isSafe(Move(s, it)) } else emptyList()

    fun legalMoves(): List<Move> = (0..63).flatMap { s ->
        legalTargets(s).flatMap { t ->
            if (this[s].kind == Kind.PAWN && (t shr 3 == 0 || t shr 3 == 7)) {
                listOf(Kind.QUEEN, Kind.ROOK, Kind.BISHOP, Kind.KNIGHT).map { Move(s, t, it) }
            } else {
                listOf(Move(s, t))
            }
        }
    }

    fun isLegal(move: Move) = move.to in legalTargets(move.from)

    /** The board with the pieces moved. */
    private fun relocated(move: Move, enPassant: Square?): ByteArray {
        val next = board.copyOf()
        val piece = this[move.from]
        if (piece.kind == Kind.PAWN && move.to == enPassant) next[move.to + if (piece.side == Side.WHITE) -8 else 8] = 0
        if (piece.kind == Kind.KING && abs(move.to - move.from) == 2) {
            val short = move.to > move.from
            val rook = if (short) move.from + 3 else move.from - 4
            next[if (short) move.from + 1 else move.from - 1] = next[rook]
            next[rook] = 0
        }
        next[move.from] = 0
        next[move.to] = (move.promotion?.let { Piece(piece.side, it) } ?: piece).raw.toByte()
        return next
    }

    /** The position after [move], which must be legal. */
    fun after(move: Move): Position {
        var rights = castling
        for ((square, bits) in castlingSquares) if (move.from == square || move.to == square) rights = rights and bits.inv()
        val target = if (this[move.from].kind == Kind.PAWN && abs(move.to - move.from) == 16) (move.from + move.to) / 2 else null
        return Position(relocated(move, enPassant), turn.other, rights, target)
    }

    fun king(side: Side): Square = board.indexOf(Piece(side, Kind.KING).raw.toByte())

    /** The same pieces with [side] to move. */
    fun withTurn(side: Side) = if (side == turn) this else Position(board, side, castling, null)

    private fun isUsable(target: Square): Boolean {
        val back = if (turn == Side.WHITE) -1 else 1
        return intArrayOf(-1, 1).any { file ->
            val s = step(target, file, back)
            s >= 0 && this[s] == Piece(turn, Kind.PAWN) && !inCheck(relocated(Move(s, target), target), turn)
        }
    }

    // SAN

    fun san(move: Move): String {
        val kind = this[move.from].kind ?: return move.uci
        val text = StringBuilder()
        if (kind == Kind.KING && abs(move.to - move.from) == 2) {
            text.append(if (move.to > move.from) "O-O" else "O-O-O")
        } else {
            val capture = !this[move.to].isEmpty || (kind == Kind.PAWN && move.to == enPassant)
            val from = squareName(move.from)
            if (kind == Kind.PAWN) {
                if (capture) text.append(from[0])
            } else {
                text.append(kind.letter)
                val rivals = (0..63).filter {
                    it != move.from && this[it] == this[move.from] && move.to in legalTargets(it)
                }
                if (rivals.isNotEmpty()) {
                    text.append(
                        when {
                            rivals.none { it and 7 == move.from and 7 } -> from.take(1)
                            rivals.none { it shr 3 == move.from shr 3 } -> from.takeLast(1)
                            else -> from
                        })
                }
            }
            if (capture) text.append('x')
            text.append(squareName(move.to))
            move.promotion?.let { text.append('=').append(it.letter) }
        }
        val next = after(move)
        if (next.isCheck) text.append(if (next.legalMoves().isEmpty()) '#' else '+')
        return text.toString()
    }

    fun move(san: String): Move? {
        var c = san.trimEnd('+', '#', '!', '?')
        if (c.length < 2) return null
        if (c[0] == 'O' || c[0] == '0') {
            val king = if (turn == Side.WHITE) 4 else 60
            val move = Move(king, if (c.length > 3) king - 2 else king + 2)
            return move.takeIf { this[king] == Piece(turn, Kind.KING) && isLegal(it) }
        }
        fun kind(letter: Char) = Kind.entries.firstOrNull { it.letter == letter.toString() }
        val promotion = kind(c.last())
        if (promotion != null) c = c.dropLast(1).removeSuffix("=")
        if (c.isEmpty()) return null
        val piece = kind(c[0])
        if (piece != null) c = c.drop(1)
        if (c.length < 2) return null
        val to = square(c[c.length - 2], c.last()) ?: return null
        val file = c.dropLast(2).lastOrNull { it in 'a'..'h' }?.minus('a')
        val rank = c.dropLast(2).lastOrNull { it in '1'..'8' }?.minus('1')
        val wanted = Piece(turn, piece ?: Kind.PAWN)
        for (s in 0..63) {
            if (this[s] != wanted || (file != null && s and 7 != file) || (rank != null && s shr 3 != rank)) continue
            if (to !in targets(s)) continue
            val move = Move(s, to, promotion)
            if (isSafe(move)) return move
        }
        return null
    }

    companion object {
        /** Fixed pseudo-random numbers. */
        private val zobrist: LongArray = run {
            val gamma = 0x9E3779B97F4A7C15uL.toLong()
            var state = gamma
            LongArray(16 * 64 + 16 + 64 + 1) {
                state += gamma
                var z = state
                z = (z xor (z ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
                z = (z xor (z ushr 27)) * 0x94D049BB133111EBuL.toLong()
                z xor (z ushr 31)
            }
        }

        private fun steps(vararg d: Pair<Int, Int>) = Array(d.size) { intArrayOf(d[it].first, d[it].second) }
        private val knightSteps =
            steps(1 to 2, 2 to 1, 2 to -1, 1 to -2, -1 to -2, -2 to -1, -2 to 1, -1 to 2)
        private val straight = steps(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        private val diagonal = steps(1 to 1, 1 to -1, -1 to 1, -1 to -1)
        private val castlingSquares = listOf(0 to 2, 4 to 3, 7 to 1, 56 to 8, 60 to 12, 63 to 4)

        /** -1 when the step leaves the board. */
        private fun step(s: Square, dFile: Int, dRank: Int): Square {
            val file = (s and 7) + dFile
            val rank = (s shr 3) + dRank
            return if (file in 0..7 && rank in 0..7) rank * 8 + file else -1
        }

        private fun isAttacked(board: ByteArray, s: Square, by: Side): Boolean {
            val back = if (by == Side.WHITE) -1 else 1
            val pawn = Piece(by, Kind.PAWN).raw
            for (file in -1..1 step 2) {
                val t = step(s, file, back)
                if (t >= 0 && board[t].toInt() == pawn) return true
            }
            val knight = Piece(by, Kind.KNIGHT).raw
            for (d in knightSteps) {
                val t = step(s, d[0], d[1])
                if (t >= 0 && board[t].toInt() == knight) return true
            }
            fun ray(steps: Array<IntArray>, slider: Kind): Boolean {
                for (d in steps) {
                    var t = step(s, d[0], d[1])
                    var distance = 1
                    while (t >= 0) {
                        val p = Piece(board[t].toInt())
                        if (!p.isEmpty) {
                            val kind = p.kind
                            if (p.side == by && (kind == slider || kind == Kind.QUEEN || (kind == Kind.KING && distance == 1))) return true
                            break
                        }
                        t = step(t, d[0], d[1])
                        distance++
                    }
                }
                return false
            }
            return ray(straight, Kind.ROOK) || ray(diagonal, Kind.BISHOP)
        }

        private fun inCheck(board: ByteArray, side: Side): Boolean {
            val king = board.indexOf(Piece(side, Kind.KING).raw.toByte())
            return king >= 0 && isAttacked(board, king, side.other)
        }

        fun of(fen: String): Position? {
            val parts = fen.split(' ')
            if (parts.size < 4) return null
            val board = ByteArray(64)
            var rank = 7
            var file = 0
            for (c in parts[0]) {
                when {
                    c == '/' -> {
                        rank--
                        file = 0
                    }
                    c in '1'..'8' -> file += c - '0'
                    else -> {
                        val number = "PNBRQK".indexOf(c.uppercaseChar()) + 1
                        if (number == 0 || rank < 0 || file > 7) return null
                        board[rank * 8 + file] = (number or if (c.isUpperCase()) 0 else 8).toByte()
                        file++
                    }
                }
            }
            val castling = "KQkq".foldIndexed(0) { i, bits, c -> if (c in parts[2]) bits or (1 shl i) else bits }
            val target = if (parts[3].length == 2) square(parts[3][0], parts[3][1]) else null
            return Position(board, if (parts[1] == "b") Side.BLACK else Side.WHITE, castling, target)
        }

        val START = of("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")!!
    }
}

/** "1. e4 e5 2. Nf3" */
val List<Move>.notation: String
    get() {
        var position = Position.START
        return mapIndexed { ply, move ->
            val text = (if (ply % 2 == 0) "${ply / 2 + 1}. " else "") + position.san(move)
            position = position.after(move)
            text
        }.joinToString(" ")
    }

val List<Move>.position: Position get() = fold(Position.START) { p, move -> p.after(move) }
