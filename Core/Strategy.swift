import Foundation

/// One idea of a plan: a piece on its way, square by square.
struct Idea: Hashable, Sendable {
    let kind: Kind
    let route: [Square]

    var moves: [Move] { zip(route, route.dropFirst()).map { Move($0, $1) } }
    private var isShort: Bool { route[route.count - 1] > route[0] }

    /// "e5", "Nf1", "O-O"
    var name: String {
        if kind == .king { return isShort ? "O-O" : "O-O-O" }
        return ["", "", "N", "B", "R", "Q", ""][Int(kind.rawValue)] + squareName(route[route.count - 1])
    }

    /// "push e5", "bring your knight to g3 via f1"
    func text(owner: String) -> String {
        let goal = squareName(route[route.count - 1])
        switch kind {
        case .king: return isShort ? "castle short" : "castle long"
        case .pawn: return route.count == 2 ? "push \(goal)" : "push the \(goal.prefix(1))-pawn to \(goal)"
        default:
            let via = route.dropFirst().dropLast().map(squareName).joined(separator: " and ")
            return "bring \(owner) \(kind.name) to \(goal)" + (via.isEmpty ? "" : " via \(via)")
        }
    }

    /// How far the piece has come after some moves, and what is left. `rest` is nil when it arrived or went elsewhere.
    func after(_ moves: [Move]) -> (isDone: Bool, rest: Idea?) {
        var square = route[0], reached = 0
        let last = route.count - 1
        for move in moves {
            if move.from == square {
                square = move.to
                if reached < last, square == route[reached + 1] { reached += 1 } else if square == route[last] { reached = last }
            } else if move.to == square {
                return (reached == last, nil) // taken
            }
        }
        if reached == last { return (true, nil) }
        return (false, square == route[reached] ? Idea(kind: kind, route: Array(route.dropFirst(reached))) : nil)
    }
}

/// What one side wants to do in the next moves.
struct Strategy: Hashable, Sendable {
    let side: Side
    let ideas: [Idea]

    /// What the ideas have in common. `opponent` is the square of the other king.
    func title(opponent: Square) -> String {
        let pawns = ideas.filter { $0.kind == .pawn }.map { $0.route[$0.route.count - 1] }
        /// Moving a pawn by one square is usually not an attack.
        func storms(_ files: ClosedRange<Int>) -> Bool {
            pawns.contains { files.contains($0 & 7) && (side == .white ? $0 >> 3 : 7 - $0 >> 3) >= 3 }
        }
        if storms(6...7) && opponent & 7 >= 5 || storms(0...1) && opponent & 7 <= 2 { return "Attack the king" }
        if storms(0...1) { return "Pawns on the queenside" }
        if storms(6...7) { return "Space on the kingside" }
        if pawns.contains(where: { (2...5).contains($0 & 7) }) { return "Pawns in the center" }
        return ideas.contains { $0.kind == .king } ? "Get the king safe" : "Better squares for the pieces"
    }

    /// The ideas in a sentence, for the player `reader`. `position` is where they start.
    func text(in position: Position, reader: Side) -> String {
        let isOwn = side == reader
        let own = position.with(turn: side)
        let parts = ideas.enumerated().map { i, idea -> String in
            var text = idea.text(owner: isOwn ? "your" : "their")
            // The first move is on the board, so what it attacks can be said.
            if i == 0, idea.route.count == 2, own.isLegal(idea.moves[0]),
               let attack = own.ideas(of: idea.moves[0], reader: reader).first(where: { $0.hasPrefix("attacks") }) {
                text += ", which \(attack)"
            }
            return text
        }
        func list(_ items: [String]) -> String {
            items.count < 2 ? items.joined() : items.dropLast().joined(separator: ", ") + " and " + items[items.count - 1]
        }
        // A list with a clause in it reads better as two sentences.
        let sentence = parts.count > 1 && parts[0].contains(", which") ? "\(parts[0]). Then \(list(Array(parts.dropFirst())))" : list(parts)
        return isOwn ? sentence.prefix(1).uppercased() + sentence.dropFirst() + "." : "They want to \(sentence)."
    }
}

/// What strong players do next, by pawn structure. tools/make_plans.py makes the table and explains it; its function
/// `plan` is the reference for `ideas`.
struct StrategyBook: Sendable {
    /// A plan with fewer ideas isn't one.
    static let minimum = 2
    /// The table starts where openings begin to differ.
    static let firstPly = 9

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

    /// Up to three ideas for `side` that can be played one after the other. Without the moves in `unsound`.
    func ideas(in position: Position, for side: Side, without unsound: Set<Move> = []) -> [Idea] {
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
            if canPlay(next.flatMap(\.idea.moves), in: position, side) { chosen = next }
            if chosen.count == 3 { break }
        }
        return chosen.map(\.idea)
    }

    /// Whether the moves are legal one after the other, without the opponent moving and without taking anything.
    private func canPlay(_ moves: [Move], in position: Position, _ side: Side) -> Bool {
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
