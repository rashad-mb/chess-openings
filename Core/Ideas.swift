import Foundation

extension Kind {
    var name: String { ["", "pawn", "knight", "bishop", "rook", "queen", "king"][Int(rawValue)] }
    /// In pawns. The king is worth more than anything that could attack it.
    var value: Int { [0, 1, 3, 3, 5, 9, 100][Int(rawValue)] }
}

extension Position {
    /// Squares the piece on `s` attacks, including those of its own side that it defends.
    func attacks(from s: Square) -> [Square] {
        guard let kind = board[s].kind else { return [] }
        func step(_ from: Square, _ file: Int, _ rank: Int) -> Square? {
            let f = from & 7 + file, r = from >> 3 + rank
            return (0..<8).contains(f) && (0..<8).contains(r) ? r * 8 + f : nil
        }
        let straight = [(1, 0), (-1, 0), (0, 1), (0, -1)], diagonal = [(1, 1), (1, -1), (-1, 1), (-1, -1)]
        func slide(_ steps: [(Int, Int)]) -> [Square] {
            steps.flatMap { file, rank in
                var found: [Square] = []
                var t = step(s, file, rank)
                while let square = t {
                    found.append(square)
                    if !board[square].isEmpty { break }
                    t = step(square, file, rank)
                }
                return found
            }
        }
        switch kind {
        case .pawn:
            let up = board[s].side == .white ? 1 : -1
            return [step(s, -1, up), step(s, 1, up)].compactMap { $0 }
        case .knight:
            return [(1, 2), (2, 1), (2, -1), (1, -2), (-1, -2), (-2, -1), (-2, 1), (-1, 2)].compactMap { step(s, $0.0, $0.1) }
        case .bishop: return slide(diagonal)
        case .rook: return slide(straight)
        case .queen: return slide(straight + diagonal)
        case .king: return (straight + diagonal).compactMap { step(s, $0.0, $0.1) }
        }
    }

    /// Pieces of `side` that defend `target`, without the king.
    func guards(of target: Square, by side: Side) -> [Square] {
        (0..<64).filter { board[$0].belongs(to: side) && board[$0].kind != .king && attacks(from: $0).contains(target) }
    }

    /// Pieces of `side` that could be taken at a profit: attacked by something cheaper, or attacked and not defended.
    func loose(_ side: Side) -> Set<Square> {
        var cheapest: [Square: Int] = [:]
        var defended = Set<Square>()
        for s in 0..<64 {
            guard let kind = board[s].kind else { continue }
            for t in attacks(from: s) {
                if board[s].side == side { defended.insert(t) } else { cheapest[t] = min(cheapest[t] ?? .max, kind.value) }
            }
        }
        return Set((0..<64).filter { s in
            guard board[s].belongs(to: side), let kind = board[s].kind, kind != .king, let attacker = cheapest[s] else { return false }
            return attacker < kind.value || !defended.contains(s)
        })
    }

    /// What a legal move does, as verb phrases for the player `reader`: "attacks your queen on a5".
    /// Everything here can be seen on the board; nothing is a judgement.
    func ideas(of move: Move, reader: Side) -> [String] {
        let next = after(move)
        let mover = turn, piece = board[move.from]
        func owner(_ side: Side) -> String { side == reader ? "your" : "their" }
        func named(_ squares: some Collection<Square>, in position: Position) -> String {
            squares.sorted { (position.board[$0].kind!.value, $1) > (position.board[$1].kind!.value, $0) }.prefix(2).map {
                "\(owner(position.board[$0].side)) \(position.board[$0].kind!.name) on \(squareName($0))"
            }.joined(separator: " and ")
        }

        if next.isCheck, next.legalMoves().isEmpty { return ["is checkmate"] }
        var found: [String] = []

        if !board[move.to].isEmpty {
            found.append("takes \(named([move.to], in: self))")
        } else if piece.kind == .pawn, move.to == enPassant {
            found.append("takes \(owner(mover.other)) pawn in passing")
        }
        if next.isCheck { found.append("gives check") }

        let threats = next.loose(mover.other).subtracting(loose(mover.other))
        if !threats.isEmpty { found.append("attacks \(named(threats, in: next))") }

        let before = loose(mover), after = next.loose(mover)
        if before.contains(move.from), !after.contains(move.to), board[move.to].isEmpty {
            found.append("moves \(owner(mover)) \(piece.kind!.name) out of danger")
        }
        let saved = before.subtracting(after).filter { $0 != move.from }
        if !saved.isEmpty { found.append("protects \(named(saved, in: self))") }

        let home = mover == .white ? 0 : 7
        if piece.kind == .king, abs(move.to - move.from) == 2 {
            found.append("brings \(owner(mover)) king to safety")
        } else if piece.kind == .knight || piece.kind == .bishop, move.from >> 3 == home, move.to >> 3 != home {
            found.append("develops \(owner(mover)) \(piece.kind!.name)")
        } else if piece.kind == .pawn {
            let center: Set<Square> = [27, 28, 35, 36]
            let hit = next.attacks(from: move.to).filter { center.contains($0) && next.board[$0] == Piece(mover.other, .pawn) && !threats.contains($0) }
            if !hit.isEmpty {
                found.append("challenges \(named(hit, in: next))")
            } else if center.contains(move.to), board[move.to].isEmpty {
                found.append("takes space in the center")
            }
        }
        return Array(found.prefix(2))
    }
}
