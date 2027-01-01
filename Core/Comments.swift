import Foundation

extension Kind {
    /// Such as "knight".
    var name: String { ["pawn", "knight", "bishop", "rook", "queen", "king"][Int(rawValue) - 1] }
    /// In pawns.
    var value: Int { [1, 3, 3, 5, 9, 0][Int(rawValue) - 1] }
}

extension Side {
    var name: String { self == .white ? "White" : "Black" }
}

extension Position {
    /// "…h6" for a move of Black, "Bg2" for one of White.
    func pretty(_ move: Move) -> String { (turn == .black ? "…" : "") + san(move) }
}

/// A move that would win something if its side could move now.
struct Threat: Hashable, Sendable {
    let move: Move
    let san: String
}

/// What is said above the board: always one label and one short value, such as "Costs" and "the queen".
struct Fact: Hashable, Sendable {
    let label: String
    let value: String
}

/// What the board says after a move. Every comment is a fact that the board or the engine has shown. Where nothing is
/// certain, it says how the player stands.
enum Comments {
    /// What a side has won, in pawns and in words, when the captures of a line are over.
    struct Trade {
        let value: Int
        let what: String
        let isMate: Bool
    }

    /// What `move` takes for nothing: "knight on d4". Nil for pawns, and where it can be taken back.
    static func loose(_ position: Position, _ move: Move) -> String? {
        guard let kind = position.board[move.to].kind, kind != .pawn, !position.after(move).legalMoves().contains(where: { $0.to == move.to }) else { return nil }
        return "\(kind.name) on \(squareName(move.to))"
    }

    /// Nil when the captures of the line aren't over at its end.
    static func trade(_ position: Position, _ line: [Move], for side: Side) -> Trade? {
        func counts(_ position: Position) -> [Int] {
            var all = [Int](repeating: 0, count: 16)
            for piece in position.board { all[Int(piece.raw)] += 1 }
            return all
        }
        let before = counts(position)
        var now = position
        let steps = line.prefix(8).map { move in
            let isCapture = !now.board[move.to].isEmpty || now.board[move.from].kind == .pawn && move.to == now.enPassant
            now = now.after(move)
            return (isCapture: isCapture, counts: counts(now))
        }
        if now.isCheck, now.legalMoves().isEmpty { return Trade(value: 0, what: "", isMate: now.turn != side) }
        // It is over where the next move doesn't capture either.
        guard let end = steps.indices.last(where: { !steps[$0 < steps.count - 1 ? $0 + 1 : $0].isCapture }) else { return nil }
        var won: [Kind: Int] = [:]
        for raw in UInt8(1)...6 {
            let kind = Kind(rawValue: raw)!
            func change(_ owner: Side) -> Int { steps[end].counts[Int(Piece(owner, kind).raw)] - before[Int(Piece(owner, kind).raw)] }
            let difference = change(side) - change(side.other)
            if difference != 0 { won[kind] = difference }
        }
        let value = won.reduce(0) { $0 + $1.value * $1.key.value }
        return Trade(value: value, what: describe(won, value), isMate: false)
    }

    /// The pieces of one side of a trade: "rook and 2 pawns"
    private static func list(_ won: [Kind: Int], _ sign: Int) -> String {
        won.filter { $0.value.signum() == sign }.sorted { ($0.key.value, $0.key.rawValue) > ($1.key.value, $1.key.rawValue) }
            .map { abs($0.value) == 1 ? $0.key.name : "\(abs($0.value)) \($0.key.name)s" }.joined(separator: " and ")
    }

    private static func describe(_ won: [Kind: Int], _ value: Int) -> String {
        func has(_ kind: Kind) -> Bool { won[kind]?.signum() == value.signum() }
        let size = abs(value)
        let only = won.count == 1 ? won.first : nil
        let isPiece = won[.knight] != nil || won[.bishop] != nil
        if let only, abs(only.value) == 1 { return only.key == .queen ? "the queen" : "a \(only.key.name)" }
        if won[.rook] != nil, isPiece, won.count == 2, size == 2 { return "the exchange" }
        if only?.key == .pawn { return size == 2 ? "two pawns" : "pawns" }
        if has(.queen) { return "the queen" }
        if has(.rook), !isPiece { return "a rook" }
        if won[.rook] != nil, size > 4 { return "a lot of material" }
        if won.count < 4, size > 0, won.values.contains(where: { $0.signum() != value.signum() }) {
            return "\(list(won, value.signum())) for \(list(won, -value.signum()))"
        }
        if won[.rook] != nil || won[.queen] != nil { return "material" }
        switch size {
        case 1: return "a pawn"
        case ..<3: return "material"
        case ..<5: return "a piece"
        default: return "a lot of material"
        }
    }

    /// What the side that isn't to move would do if it were. `passed` is the engine's first choice for it then, and `now` the
    /// score of the side to move. Nil unless that is a real threat.
    static func threat(_ position: Position, now: Int, passed: ScoredMove) -> Threat? {
        if position.isCheck { return nil }
        let side = position.turn.other
        let turned = position.with(turn: side)
        guard Verdict.winChance(passed.score) - Verdict.winChance(-now) >= 12, turned.isLegal(passed.move) else { return nil }
        let san = turned.san(passed.move)
        if san.hasSuffix("#") { return Threat(move: passed.move, san: san) }
        guard let trade = trade(turned, passed.line, for: side), !trade.isMate, trade.value >= 1, !turned.board[passed.move.to].isEmpty else { return nil }
        return Threat(move: passed.move, san: san)
    }

    /// How a player stands with this score.
    private static func standing(_ score: Int) -> Fact {
        score < -45 ? Fact(label: "Good move", value: "") : Fact(label: "Position", value: level(score))
    }

    private static func level(_ score: Int) -> String {
        switch score {
        case 9000...: "Mate"
        case 251...: "Winning"
        case 121...: "Clearly better"
        case 46...: "Slightly better"
        default: "Level"
        }
    }

    /// After a costly move: what the `reply` to it wins.
    static func wrong(_ position: Position, _ move: Move, reply: ScoredMove?) -> Fact {
        let after = position.after(move)
        guard let reply else { return Fact(label: "Position", value: "A draw") }
        if after.san(reply.move).hasSuffix("#") { return Fact(label: "Costs", value: "the game") }
        if reply.score > 9000 { return Fact(label: "Leads to", value: "mate") }
        if let trade = trade(position, [move] + reply.line, for: position.turn), !trade.isMate, trade.value <= -1 {
            return Fact(label: "Costs", value: trade.what)
        }
        // Nothing falls at once: the opponent's next move shows what the answer was for.
        if reply.line.count > 2 {
            let now = reply.line.prefix(2).reduce(after) { $0.after($1) }
            return Fact(label: "Then comes", value: now.san(reply.line[2]))
        }
        return Fact(label: "Position", value: reply.score > 150 ? "Clearly worse" : reply.score > 40 ? "Slightly worse" : "Advantage gone")
    }

    /// After a good move, the first of these that is certain: what it wins, which `threat` it stops, what it now threatens
    /// (`own`). `previous` is the opponent's last capture, if it was one, and `reply` their best move now. Otherwise how the
    /// player stands.
    static func right(_ position: Position, _ played: ScoredMove, previous: Move?, threat: Threat?, reply: ScoredMove?, own: Threat?) -> Fact {
        let move = played.move
        let after = position.after(move)
        if after.isCheck, after.legalMoves().isEmpty { return Fact(label: "Position", value: "Checkmate") }
        let isCapture = !position.board[move.to].isEmpty
        // Taking back explains itself.
        if isCapture, previous?.to == move.to { return standing(played.score) }
        if isCapture, let trade = trade(position, played.line, for: position.turn), !trade.isMate, trade.value >= 1 {
            return Fact(label: "Wins", value: trade.what)
        }
        if let threat {
            if !after.isLegal(threat.move) { return Fact(label: "Stops", value: threat.san) }
            if let reply {
                let left = reply.move == threat.move ? trade(after, reply.line, for: after.turn) : nil
                if reply.move != threat.move || left.map({ !$0.isMate && $0.value < 1 }) == true {
                    return Fact(label: "Defuses", value: threat.san)
                }
            }
        }
        return own.map { Fact(label: "Threatens", value: $0.san) } ?? standing(played.score)
    }
    /// Whether the piece on `from` looks at a square, whatever stands there.
    private static func sees(_ position: Position, _ from: Square, _ to: Square) -> Bool {
        let piece = position.board[from], file = to & 7 - from & 7, rank = to >> 3 - from >> 3
        let x = abs(file), y = abs(rank)
        if from == to { return false }
        switch piece.kind {
        case nil: return false
        case .pawn: return x == 1 && rank == (piece.side == .white ? 1 : -1)
        case .knight: return x * y == 2
        case .king: return x < 2 && y < 2
        case let kind:
            guard x == y && kind != .rook || (x == 0 || y == 0) && kind != .bishop else { return false }
            return (1..<max(x, y)).allSatisfy { position.board[from + (file.signum() + rank.signum() * 8) * $0].isEmpty }
        }
    }

    /// The piece that guards `square` and stops doing so with `move`, as an arrow from it.
    static func lostGuard(_ position: Position, _ move: Move, _ square: Square) -> Move? {
        sees(position, move.from, square) && move.to != square && !sees(position.after(move), move.to, square) ? Move(move.from, square) : nil
    }

    /// How many moves of the answer to a mistake to show: until the loss is on the board, otherwise the answer, the player's
    /// move and what follows.
    static func plies(_ position: Position, _ move: Move, _ line: [Move]) -> Int {
        func balance(_ now: Position) -> Int {
            now.board.reduce(0) { sum, piece in sum + (piece.kind.map { piece.side == position.turn ? $0.value : -$0.value } ?? 0) }
        }
        let start = balance(position)
        var now = position.after(move)
        let lost = line.prefix(8).map { next in
            now = now.after(next)
            return balance(now) - start
        }
        if now.isCheck, now.legalMoves().isEmpty { return lost.count }
        var worst = 0, end = -1
        for i in stride(from: 0, to: min(lost.count, 7), by: 2) {
            let left = max(lost[i], i + 1 < lost.count ? lost[i + 1] : lost[i])
            if left <= -1, left < worst { (worst, end) = (left, i) }
        }
        return max(end + 1, min(3, lost.count))
    }
}
