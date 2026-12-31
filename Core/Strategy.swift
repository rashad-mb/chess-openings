import Foundation

/// One idea of a plan: a piece on its way, square by square.
struct Idea: Hashable, Sendable {
    let kind: Kind
    let route: [Square]

    var moves: [Move] { zip(route, route.dropFirst()).map { Move($0, $1) } }
}

/// What strong players do next, by pawn structure. tools/make_plans.py makes the table and explains it; its function
/// `plan` is the reference for `ideas`.
struct StrategyBook: Sendable {
    /// A plan with fewer ideas isn't one.
    static let minimum = 2
    /// So many are filled up to.
    static let enough = 4

    /// The rest of each line, which is only read when its structure is on the board.
    private var lines: [Substring: Substring] = [:]

    init(tsv: String) {
        for line in tsv.split(separator: "\n") {
            if let end = line.firstIndex(of: "\t") { lines[line[..<end]] = line[line.index(after: end)...] }
        }
    }

    private struct Entry {
        let text: String
        let score: Int
        let time: Int
        let idea: Idea
    }

    /// Ideas by the piece they belong to. An entry without numbers says that strong players do nothing in particular.
    private func entries(_ structure: String) -> [Substring: [Substring]]? {
        guard let line = lines[Substring(structure)] else { return nil }
        var found: [Substring: [Substring]] = [:]
        for item in line.split(separator: "\t") {
            let parts = item.split(separator: " ")
            guard let piece = parts[0].firstIndex(where: \.isLowercase) else { continue }
            found[parts[0][..<parts[0].index(piece, offsetBy: 2)]] = parts
        }
        return found
    }

    /// Up to `limit` ideas for `side` that can be played one after the other. Without the moves in `unsound`.
    func ideas(in position: Position, for side: Side, without unsound: Set<Move> = [], limit: Int = 5) -> [Idea] {
        func turned(_ s: Square) -> Square { side == .white ? s : s ^ 56 }
        let levels = StrategyBook.keys(position, side).map(entries)
        let kings = StrategyBook.wing(position, side) + StrategyBook.wing(position, side.other)
        let found = (0..<64).compactMap { s -> Entry? in
            guard position.board[s].belongs(to: side), let kind = position.board[s].kind else { return nil }
            let isFlank = kind == .pawn && [0, 1, 6, 7].contains(s & 7)
            let context = (isFlank ? kings : "") + ["", "P", "N", "B", "R", "Q", "K"][Int(kind.rawValue)] + squareName(turned(s))
            let level = levels.first { $0?[Substring(context)] != nil } ?? nil
            guard let parts = level?[Substring(context)], parts.count == 4, let score = Int(parts[2]), let time = Int(parts[3]) else { return nil }
            let squares = Array(parts[0].utf8.dropFirst(context.utf8.count - 2))
            let route = stride(from: 0, to: squares.count, by: 2).map { turned(Int(squares[$0] - 97) + Int(squares[$0 + 1] - 49) * 8) }
            let idea = Idea(kind: kind, route: route)
            // A knight that hasn't moved yet should get there first.
            if kind == .knight, (0..<64).contains(where: { other in
                other != s && position.board[other] == position.board[s] && turned(other) >> 3 == 0
                    && route.dropFirst().contains { StrategyBook.isKnightMove(other, $0) }
            }) { return nil }
            return unsound.contains(idea.moves[0]) ? nil : Entry(text: String(parts[0]), score: score, time: time, idea: idea)
        }.sorted { ($1.score, $0.text) < ($0.score, $1.text) }

        var chosen: [Entry] = []
        for entry in found {
            let next = (chosen + [entry]).sorted { ($0.time, $0.text) < ($1.time, $1.text) }
            if StrategyBook.canPlay(next.flatMap(\.idea.moves), in: position, side) { chosen = next }
            if chosen.count == limit { break }
        }
        return chosen.map(\.idea)
    }

    /// Where the structure says too little, the player's next moves in the engine's `line` fill the plan up. Captures depend on
    /// the opponent, so quiet moves come first.
    static func fill(_ ideas: [Idea], in position: Position, for side: Side, with line: [Move]) -> [Idea] {
        var own: [(idea: Idea, isCapture: Bool)] = []
        var now = position
        for move in line {
            guard now.isLegal(move) else { break }
            if now.turn == side { own.append((Idea(kind: now.board[move.from].kind!, route: [move.from, move.to]), !now.board[move.to].isEmpty)) }
            now = now.after(move)
        }
        var chosen = ideas
        for (idea, isCapture) in own where chosen.count < enough {
            // No arrow goes on from the end of another, because nothing says which one comes first.
            if isCapture || chosen.contains(where: { $0.route.contains(idea.route[0]) || $0.route.contains(idea.route[1]) }) { continue }
            if canPlay((chosen + [idea]).flatMap(\.moves), in: position, side) { chosen.append(idea) }
        }
        return chosen.count >= minimum ? chosen : Array(own.map(\.idea).filter { idea in !own.contains { $0.idea.route[1] == idea.route[0] } }.prefix(3))
    }

    /// Whether the moves are legal one after the other, without the opponent moving and without taking anything.
    private static func canPlay(_ moves: [Move], in position: Position, _ side: Side) -> Bool {
        var now = position
        for move in moves {
            now = now.with(turn: side)
            guard now.board[move.to].isEmpty, now.isLegal(move) else { return false }
            now = now.after(move)
        }
        return true
    }

    private static func isKnightMove(_ a: Square, _ b: Square) -> Bool { abs(a & 7 - b & 7) * abs(a >> 3 - b >> 3) == 2 }

    private static func wing(_ position: Position, _ side: Side) -> String {
        switch position.king(side).map({ $0 & 7 }) ?? 4 {
        case 6...: "K"
        case ...2: "Q"
        default: "C"
        }
    }

    /// From the exact pawn structure to a rough one.
    private static func keys(_ position: Position, _ side: Side) -> [String] {
        let ranks = [side, side.other].flatMap { owner in
            (2...5).map { file -> String in
                let found = (0..<8).filter { position.board[$0 * 8 + file] == Piece(owner, .pawn) }.map { side == .white ? $0 + 1 : 8 - $0 }
                return "\((owner == side ? found.min() : found.max()) ?? 0)"
            }
        }
        func key(_ level: String, _ files: Range<Int>) -> String { level + (ranks[files] + ranks[files.lowerBound + 4..<files.upperBound + 4]).joined() }
        return [key("A", 0..<4), key("B", 0..<3), key("C", 1..<3)]
    }
}
