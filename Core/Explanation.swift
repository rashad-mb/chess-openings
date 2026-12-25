import Foundation

extension Position {
    /// Material on the board for one side, in pawns.
    func material(_ side: Side) -> Int {
        board.reduce(0) { sum, piece in
            guard piece.belongs(to: side), let kind = piece.kind else { return sum }
            return sum + [0, 1, 3, 3, 5, 9, 0][Int(kind.rawValue)]
        }
    }

    /// Whether a side may still castle at some point.
    func canCastle(_ side: Side) -> Bool { castling & (side == .white ? 3 : 12) != 0 }
}

/// What happens after a move when both sides play well.
struct Continuation: Hashable, Sendable {
    let start: Position
    /// Begins with the move in question.
    let moves: [Move]

    /// Cut at the first quiet moment after `minimum` moves, so that it doesn't stop in the middle of an exchange.
    func settled(minimum: Int) -> Continuation {
        let count = (minimum...max(minimum, moves.count)).first { $0 < moves.count && isQuiet($0) } ?? moves.count
        return Continuation(start: start, moves: Array(moves.prefix(count)))
    }

    /// The position after the first `count` moves.
    func position(after count: Int) -> Position { moves.prefix(count).reduce(start) { $0.after($1) } }

    /// What concretely goes wrong for the player who made the first move, compared with a better move,
    /// or nil when there is only a worse position.
    func drawback(comparedWith better: Continuation) -> String? {
        let side = start.turn
        let end = position(after: moves.count)
        if end.turn == side, end.isCheck, end.legalMoves().isEmpty { return "You get checkmated." }

        switch better.balance - balance {
        case ..<1: break
        case 1: return "Compared with the better move, you end up a pawn down."
        case 2: return "Compared with the better move, you end up two pawns down."
        case 3: return "Compared with the better move, you end up a piece down."
        case let lost: return "Compared with the better move, you end up \(lost) pawns' worth of material down."
        }

        if losesCastling, !better.losesCastling { return "Your king can't castle any more." }
        return nil
    }

    /// Material lead of the player who made the first move. In the middle of an exchange the count means
    /// nothing, so this looks at the last quiet moment.
    private var balance: Int {
        var count = moves.count
        while count > 1, !isQuiet(count) { count -= 1 }
        let quiet = position(after: count)
        return quiet.material(start.turn) - quiet.material(start.turn.other)
    }

    private var losesCastling: Bool {
        let side = start.turn
        let castled = moves.enumerated().contains { ply, move in
            ply % 2 == 0 && position(after: ply).board[move.from].kind == .king && abs(move.to - move.from) == 2
        }
        return start.canCastle(side) && !position(after: moves.count).canCastle(side) && !castled
    }

    /// Neither the last move nor the reply to it captures.
    private func isQuiet(_ count: Int) -> Bool {
        let before = position(after: count - 1)
        guard before.board[moves[count - 1].to].isEmpty else { return false }
        return count == moves.count || position(after: count).board[moves[count].to].isEmpty
    }
}

/// Why one move is worse than another, in words.
struct Explanation: Hashable, Sendable {
    /// What the opponent can do after the worse move, and what that leads to.
    let problem: String
    /// What the better move does.
    let solution: String

    init(played: Continuation, better: Continuation) {
        let start = played.start, side = start.turn
        let playedName = start.san(played.moves[0]), betterName = start.san(better.moves[0])

        var sentences: [String] = []
        if played.moves.count > 1 {
            let next = played.position(after: 1)
            let reply = next.san(played.moves[1])
            let ideas = next.ideas(of: played.moves[1], reader: side)
            sentences.append(ideas.isEmpty
                ? "\(side.other.name)'s best answer to \(playedName) is \(reply)."
                : "\(playedName) allows \(reply), which \(ideas.joined(separator: " and ")).")
        }
        sentences.append(played.drawback(comparedWith: better) ?? "It leaves you worse off than \(betterName) does.")
        problem = sentences.joined(separator: " ")

        let ideas = start.ideas(of: better.moves[0], reader: side)
        var reasons = ideas.isEmpty ? [] : ["\(betterName) \(ideas.joined(separator: " and "))."]
        // The worse move took a guard away from the square the opponent goes to.
        if played.moves.count > 1 {
            let target = played.moves[1].to
            let wrong = start.after(played.moves[0]), right = start.after(better.moves[0])
            if wrong.board[target].belongs(to: side), right.board[target] == wrong.board[target],
               wrong.guards(of: target, by: side).isEmpty, let guardian = right.guards(of: target, by: side).first {
                reasons.append("With \(betterName), your \(right.board[guardian].kind!.name) on \(squareName(guardian)) keeps protecting \(squareName(target)).")
            }
        }
        var good = reasons.isEmpty ? "\(betterName) keeps your position healthier." : reasons.joined(separator: " ")
        // The same move a little later means that only the order was wrong.
        if let later = stride(from: 2, to: better.moves.count, by: 2).first(where: { better.moves[$0] == played.moves[0] }) {
            good += later == 2 ? " \(playedName) works right after it." : " \(playedName) comes a few moves later."
        }
        solution = good
    }
}

extension Side {
    var name: String { self == .white ? "White" : "Black" }
}
