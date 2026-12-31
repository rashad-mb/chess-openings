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

/// A move that would win something if its side could move now. `what` is nil when it mates.
struct Threat: Hashable, Sendable {
    let move: Move
    let san: String
    let what: String?
}

/// What the board says after a move. Every comment is a fact that the board or the engine has shown. Where nothing is
/// certain, nothing is claimed.
enum Comments {
    /// What a side has won, in pawns and in words, when the captures of a line are over.
    struct Trade {
        let value: Int
        let what: String
        let isMate: Bool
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
        if san.hasSuffix("#") { return Threat(move: passed.move, san: san, what: nil) }
        guard let trade = trade(turned, passed.line, for: side), !trade.isMate, trade.value >= 1, !turned.board[passed.move.to].isEmpty else { return nil }
        return Threat(move: passed.move, san: san, what: trade.what)
    }

    /// After a costly move: what the `reply` to it wins. `threat` is what the opponent was up to before.
    static func wrong(_ position: Position, _ move: Move, reply: ScoredMove?, threat: Threat?) -> String {
        let after = position.after(move)
        guard let reply else { return after.isCheck ? "" : "That lets the win slip into a draw." }
        let san = after.san(reply.move)
        if san.hasSuffix("#") { return "\(san) is mate." }
        if reply.score > 9000 { return "\(san) leads to mate." }
        if let trade = trade(position, [move] + reply.line, for: position.turn), !trade.isMate, trade.value <= -1 {
            return threat?.move == reply.move ? "\(san) was the threat, and you lose \(trade.what)." : "After \(san) you lose \(trade.what)."
        }
        if reply.score > 150 { return "After \(san) \(after.turn.name) is clearly better." }
        if reply.score > 40 { return "After \(san) \(after.turn.name) is a bit better." }
        return "After \(san) your advantage is gone."
    }

    /// After a good move, the first of these that is certain: what it wins, which `threat` it stops, what it now threatens
    /// (`own`). `previous` is the opponent's last capture, if it was one, and `reply` their best move now. Empty when nothing
    /// is certain.
    static func right(_ position: Position, _ played: ScoredMove, previous: Move?, threat: Threat?, reply: ScoredMove?, own: Threat?) -> String {
        let move = played.move
        let after = position.after(move)
        if after.isCheck, after.legalMoves().isEmpty { return "Checkmate." }
        let isCapture = !position.board[move.to].isEmpty
        // Taking back explains itself.
        if isCapture, previous?.to == move.to { return "" }
        if isCapture, let trade = trade(position, played.line, for: position.turn), !trade.isMate, trade.value >= 1 {
            return "That wins \(trade.what)."
        }
        if let threat {
            if !after.isLegal(threat.move) { return "That stops \(threat.san)." }
            if let reply {
                let left = reply.move == threat.move ? trade(after, reply.line, for: after.turn) : nil
                if reply.move != threat.move || left.map({ !$0.isMate && $0.value < 1 }) == true {
                    return "That takes the sting out of \(threat.san)."
                }
            }
        }
        guard let own else { return "" }
        return own.what.map { "Now you threaten \(own.san), which wins \($0)." } ?? "Now you threaten mate with \(own.san)."
    }
}
