import Foundation

enum Side: Int, Codable, CaseIterable, Hashable, Sendable {
    case white, black
    var other: Side { self == .white ? .black : .white }
}

enum Kind: UInt8, Sendable {
    case pawn = 1, knight, bishop, rook, queen, king
}

struct Piece: Hashable, Sendable {
    /// 0 is an empty square; otherwise the kind, plus 8 for black.
    var raw: UInt8

    static let none = Piece(raw: 0)
    init(raw: UInt8) { self.raw = raw }
    init(_ side: Side, _ kind: Kind) { raw = kind.rawValue | (side == .black ? 8 : 0) }

    var isEmpty: Bool { raw == 0 }
    var kind: Kind? { Kind(rawValue: raw & 7) }
    var side: Side { raw & 8 == 0 ? .white : .black }

    func belongs(to side: Side) -> Bool { raw != 0 && self.side == side }

    /// Asset name, such as "wN".
    var imageName: String {
        (side == .white ? "w" : "b") + String(" PNBRQK"[String.Index(utf16Offset: Int(raw & 7), in: " PNBRQK")])
    }
}

/// Squares run from a1 = 0 to h8 = 63.
typealias Square = Int

func squareName(_ s: Square) -> String { "\("abcdefgh".map(String.init)[s & 7])\(s >> 3 + 1)" }

struct Move: Hashable, Codable, Sendable {
    let raw: UInt16

    init(raw: UInt16) { self.raw = raw }
    init(_ from: Square, _ to: Square, promotion: Kind? = nil) {
        raw = UInt16(from | to << 6) | UInt16(promotion?.rawValue ?? 0) << 12
    }
    init?(uci: String) {
        let c = Array(uci.utf8)
        guard c.count == 4 || c.count == 5 else { return nil }
        func square(_ i: Int) -> Square? {
            guard (97...104).contains(c[i]), (49...56).contains(c[i + 1]) else { return nil }
            return Int(c[i] - 97) + Int(c[i + 1] - 49) * 8
        }
        guard let from = square(0), let to = square(2) else { return nil }
        self.init(from, to, promotion: c.count == 5 ? Move.promotions[c[4]] : nil)
    }
    init(from decoder: Decoder) throws { raw = try decoder.singleValueContainer().decode(UInt16.self) }
    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        try c.encode(raw)
    }

    private static let promotions: [UInt8: Kind] = [
        UInt8(ascii: "n"): .knight, UInt8(ascii: "b"): .bishop,
        UInt8(ascii: "r"): .rook, UInt8(ascii: "q"): .queen,
    ]

    var from: Square { Int(raw & 63) }
    var to: Square { Int(raw >> 6 & 63) }
    var promotion: Kind? { Kind(rawValue: UInt8(raw >> 12)) }
    var uci: String {
        let suffix = promotion.map { ["", "", "n", "b", "r", "q", ""][Int($0.rawValue)] } ?? ""
        return squareName(from) + squareName(to) + suffix
    }
}

struct Position: Hashable, Sendable {
    private(set) var board = [Piece](repeating: .none, count: 64)
    private(set) var turn = Side.white
    /// Bits: 1 white short, 2 white long, 4 black short, 8 black long.
    private(set) var castling: UInt8 = 0
    /// Set only when an en passant capture is actually legal, so that equal positions compare equal.
    private(set) var enPassant: Square?

    static let start = Position(fen: "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1")!

    init?(fen: String) {
        let parts = fen.split(separator: " ")
        guard parts.count >= 4 else { return nil }
        var rank = 7, file = 0
        for c in parts[0] {
            if c == "/" {
                rank -= 1
                file = 0
            } else if let gap = c.wholeNumberValue {
                file += gap
            } else {
                guard let index = "PNBRQK".firstIndex(of: Character(c.uppercased())), rank >= 0, file < 8 else { return nil }
                let kind = Kind(rawValue: UInt8("PNBRQK".distance(from: "PNBRQK".startIndex, to: index)) + 1)!
                board[rank * 8 + file] = Piece(c.isUppercase ? .white : .black, kind)
                file += 1
            }
        }
        turn = parts[1] == "b" ? .black : .white
        for (bit, c) in zip([1, 2, 4, 8] as [UInt8], "KQkq") where parts[2].contains(c) { castling |= bit }
        if let target = Move(uci: "a1" + parts[3])?.to { setEnPassant(target) }
    }

    /// FEN without move counters, which do not matter in openings.
    var epd: String {
        var text = ""
        for rank in (0..<8).reversed() {
            var gap = 0
            for file in 0..<8 {
                let p = board[rank * 8 + file]
                guard let kind = p.kind else { gap += 1; continue }
                if gap > 0 { text += "\(gap)"; gap = 0 }
                let letter = ["", "p", "n", "b", "r", "q", "k"][Int(kind.rawValue)]
                text += p.side == .white ? letter.uppercased() : letter
            }
            if gap > 0 { text += "\(gap)" }
            if rank > 0 { text += "/" }
        }
        let rights = zip([1, 2, 4, 8] as [UInt8], "KQkq").filter { castling & $0.0 != 0 }.map { String($0.1) }.joined()
        return "\(text) \(turn == .white ? "w" : "b") \(rights.isEmpty ? "-" : rights) \(enPassant.map(squareName) ?? "-")"
    }

    var fen: String { epd + " 0 1" }

    // MARK: Hashing

    /// Fixed pseudo-random numbers, so that keys are the same on every launch.
    private static let zobrist: [UInt64] = {
        var state: UInt64 = 0x9E37_79B9_7F4A_7C15
        return (0..<(16 * 64 + 16 + 64 + 1)).map { _ in
            state &+= 0x9E37_79B9_7F4A_7C15
            var z = state
            z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
            z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
            return z ^ (z >> 31)
        }
    }()

    var key: UInt64 {
        let z = Position.zobrist
        var h: UInt64 = 0
        for s in 0..<64 where board[s].raw != 0 { h ^= z[Int(board[s].raw) * 64 + s] }
        h ^= z[1024 + Int(castling)]
        if let ep = enPassant { h ^= z[1040 + ep] }
        if turn == .black { h ^= z[1104] }
        return h
    }

    // MARK: Attacks

    private static let knightSteps = [(1, 2), (2, 1), (2, -1), (1, -2), (-1, -2), (-2, -1), (-2, 1), (-1, 2)]
    private static let straight = [(1, 0), (-1, 0), (0, 1), (0, -1)]
    private static let diagonal = [(1, 1), (1, -1), (-1, 1), (-1, -1)]

    private static func step(_ s: Square, _ d: (Int, Int)) -> Square? {
        let file = s & 7 + d.0, rank = s >> 3 + d.1
        return (0..<8).contains(file) && (0..<8).contains(rank) ? rank * 8 + file : nil
    }

    func isAttacked(_ s: Square, by side: Side) -> Bool {
        let back = side == .white ? -1 : 1
        for d in [(1, back), (-1, back)] {
            if let t = Position.step(s, d), board[t] == Piece(side, .pawn) { return true }
        }
        for d in Position.knightSteps {
            if let t = Position.step(s, d), board[t] == Piece(side, .knight) { return true }
        }
        for (steps, slider) in [(Position.straight, Kind.rook), (Position.diagonal, .bishop)] {
            for d in steps {
                var t = Position.step(s, d), distance = 1
                while let square = t {
                    let p = board[square]
                    if !p.isEmpty {
                        if p.side == side, p.kind == slider || p.kind == .queen || (p.kind == .king && distance == 1) { return true }
                        break
                    }
                    t = Position.step(square, d)
                    distance += 1
                }
            }
        }
        return false
    }

    func inCheck(_ side: Side) -> Bool {
        guard let king = board.firstIndex(of: Piece(side, .king)) else { return false }
        return isAttacked(king, by: side.other)
    }

    var isCheck: Bool { inCheck(turn) }

    // MARK: Moves

    private func targets(from s: Square) -> [Square] {
        guard let kind = board[s].kind else { return [] }
        let side = board[s].side
        var result: [Square] = []
        func free(_ t: Square) -> Bool { !board[t].belongs(to: side) }
        func slide(_ steps: [(Int, Int)]) {
            for d in steps {
                var t = Position.step(s, d)
                while let square = t, free(square) {
                    result.append(square)
                    if !board[square].isEmpty { break }
                    t = Position.step(square, d)
                }
            }
        }
        switch kind {
        case .pawn:
            let up = side == .white ? 1 : -1
            if let one = Position.step(s, (0, up)), board[one].isEmpty {
                result.append(one)
                if s >> 3 == (side == .white ? 1 : 6), let two = Position.step(one, (0, up)), board[two].isEmpty { result.append(two) }
            }
            for file in [-1, 1] {
                if let t = Position.step(s, (file, up)), board[t].belongs(to: side.other) || t == enPassant { result.append(t) }
            }
        case .knight: result = Position.knightSteps.compactMap { Position.step(s, $0) }.filter(free)
        case .bishop: slide(Position.diagonal)
        case .rook: slide(Position.straight)
        case .queen: slide(Position.straight + Position.diagonal)
        case .king:
            result = (Position.straight + Position.diagonal).compactMap { Position.step(s, $0) }.filter(free)
            let home = side == .white ? 4 : 60
            let rights = side == .white ? castling : castling >> 2
            guard s == home, rights & 3 != 0, !isAttacked(home, by: side.other) else { break }
            if rights & 1 != 0, board[home + 1].isEmpty, board[home + 2].isEmpty, !isAttacked(home + 1, by: side.other) {
                result.append(home + 2)
            }
            if rights & 2 != 0, board[home - 1].isEmpty, board[home - 2].isEmpty, board[home - 3].isEmpty,
               !isAttacked(home - 1, by: side.other) {
                result.append(home - 2)
            }
        }
        return result
    }

    private func isSafe(_ move: Move) -> Bool {
        var next = self
        next.relocate(move)
        return !next.inCheck(turn)
    }

    /// Legal destinations of the piece on `s`.
    func legalTargets(from s: Square) -> [Square] {
        guard board[s].belongs(to: turn) else { return [] }
        return targets(from: s).filter { isSafe(Move(s, $0)) }
    }

    func legalMoves() -> [Move] {
        (0..<64).flatMap { s in
            legalTargets(from: s).flatMap { t -> [Move] in
                guard board[s].kind == .pawn, t >> 3 == 0 || t >> 3 == 7 else { return [Move(s, t)] }
                return [.queen, .rook, .bishop, .knight].map { Move(s, t, promotion: $0) }
            }
        }
    }

    func isLegal(_ move: Move) -> Bool { legalTargets(from: move.from).contains(move.to) }

    /// Moves the pieces only; turn, castling rights and en passant stay as they were.
    private mutating func relocate(_ move: Move) {
        let piece = board[move.from]
        if piece.kind == .pawn, move.to == enPassant { board[move.to + (piece.side == .white ? -8 : 8)] = .none }
        if piece.kind == .king, abs(move.to - move.from) == 2 {
            let short = move.to > move.from
            let rook = short ? move.from + 3 : move.from - 4
            board[short ? move.from + 1 : move.from - 1] = board[rook]
            board[rook] = .none
        }
        board[move.from] = .none
        board[move.to] = move.promotion.map { Piece(piece.side, $0) } ?? piece
    }

    /// The position after `move`, which must be legal.
    func after(_ move: Move) -> Position {
        var next = self
        next.relocate(move)
        for (square, bits) in [(0, 2), (4, 3), (7, 1), (56, 8), (60, 12), (63, 4)] where move.from == square || move.to == square {
            next.castling &= ~UInt8(bits)
        }
        next.turn = turn.other
        next.enPassant = nil
        if board[move.from].kind == .pawn, abs(move.to - move.from) == 16 { next.setEnPassant((move.from + move.to) / 2) }
        return next
    }

    func king(_ side: Side) -> Square? { board.firstIndex(of: Piece(side, .king)) }

    /// The same pieces with `side` to move.
    func with(turn side: Side) -> Position {
        guard side != turn else { return self }
        var next = self
        next.turn = side
        next.enPassant = nil
        return next
    }

    private mutating func setEnPassant(_ target: Square) {
        enPassant = target
        let back = turn == .white ? -1 : 1
        let usable = [-1, 1].contains { file in
            guard let s = Position.step(target, (file, back)), board[s] == Piece(turn, .pawn) else { return false }
            return isSafe(Move(s, target))
        }
        if !usable { enPassant = nil }
    }

    // MARK: SAN

    func san(_ move: Move) -> String {
        guard let kind = board[move.from].kind else { return move.uci }
        var text: String
        if kind == .king, abs(move.to - move.from) == 2 {
            text = move.to > move.from ? "O-O" : "O-O-O"
        } else {
            let capture = !board[move.to].isEmpty || (kind == .pawn && move.to == enPassant)
            let from = squareName(move.from)
            if kind == .pawn {
                text = capture ? "\(from.first!)" : ""
            } else {
                text = ["", "", "N", "B", "R", "Q", "K"][Int(kind.rawValue)]
                let rivals = (0..<64).filter { $0 != move.from && board[$0] == board[move.from] && legalTargets(from: $0).contains(move.to) }
                if !rivals.isEmpty {
                    if !rivals.contains(where: { $0 & 7 == move.from & 7 }) {
                        text += "\(from.first!)"
                    } else if !rivals.contains(where: { $0 >> 3 == move.from >> 3 }) {
                        text += "\(from.last!)"
                    } else {
                        text += from
                    }
                }
            }
            if capture { text += "x" }
            text += squareName(move.to)
            if let p = move.promotion { text += "=" + ["", "", "N", "B", "R", "Q", ""][Int(p.rawValue)] }
        }
        let next = after(move)
        if next.isCheck { text += next.legalMoves().isEmpty ? "#" : "+" }
        return text
    }

    func move(san: some StringProtocol) -> Move? {
        var c = Array(san.utf8)
        while let last = c.last, "+#!?".utf8.contains(last) { c.removeLast() }
        guard c.count >= 2 else { return nil }
        if c[0] == UInt8(ascii: "O") || c[0] == UInt8(ascii: "0") {
            let king = turn == .white ? 4 : 60
            let move = Move(king, c.count > 3 ? king - 2 : king + 2)
            return board[king] == Piece(turn, .king) && isLegal(move) ? move : nil
        }
        func kind(_ byte: UInt8) -> Kind? {
            switch byte {
            case UInt8(ascii: "N"): .knight
            case UInt8(ascii: "B"): .bishop
            case UInt8(ascii: "R"): .rook
            case UInt8(ascii: "Q"): .queen
            case UInt8(ascii: "K"): .king
            default: nil
            }
        }
        var promotion: Kind?
        if let p = kind(c[c.count - 1]) {
            promotion = p
            c.removeLast()
            if c.last == UInt8(ascii: "=") { c.removeLast() }
        }
        let piece = kind(c[0])
        if piece != nil { c.removeFirst() }
        guard c.count >= 2, (97...104).contains(c[c.count - 2]), (49...56).contains(c[c.count - 1]) else { return nil }
        let to = Int(c[c.count - 2] - 97) + Int(c[c.count - 1] - 49) * 8
        var file: Int?, rank: Int?
        for b in c.dropLast(2) {
            if (97...104).contains(b) { file = Int(b - 97) } else if (49...56).contains(b) { rank = Int(b - 49) }
        }
        let wanted = Piece(turn, piece ?? .pawn)
        for s in 0..<64 where board[s] == wanted && (file == nil || s & 7 == file) && (rank == nil || s >> 3 == rank) {
            guard targets(from: s).contains(to) else { continue }
            let move = Move(s, to, promotion: promotion)
            if isSafe(move) { return move }
        }
        return nil
    }
}

extension Array where Element == Move {
    /// "1. e4 e5 2. Nf3"
    var notation: String {
        var position = Position.start
        var parts: [String] = []
        for (ply, move) in enumerated() {
            parts.append((ply % 2 == 0 ? "\(ply / 2 + 1). " : "") + position.san(move))
            position = position.after(move)
        }
        return parts.joined(separator: " ")
    }

    var position: Position { reduce(.start) { $0.after($1) } }
}
