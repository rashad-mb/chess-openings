import Foundation

/// Spaced-repetition state of one of the player's own moves.
struct Card: Codable, Hashable, Sendable {
    /// Days until the next review after a correct answer.
    var interval = 0.0
    var due: Date
    var lapses = 0

    mutating func review(correct: Bool, now: Date) {
        if correct {
            interval = interval == 0 ? 1 : interval < 3 ? 3 : min(interval * 2.3, 365)
            due = now.addingTimeInterval(interval * 86_400)
        } else {
            interval = 0
            lapses += 1
            due = now
        }
    }
}

struct RepertoireMove: Codable, Hashable, Sendable {
    /// The position the move is played in.
    let epd: String
    let move: Move
    /// Nil for the opponent's moves.
    var card: Card?
}

/// One color's repertoire: a graph of positions, stored as a flat list of moves.
struct Repertoire: Codable, Sendable {
    let side: Side
    private var moves: [UInt64: [RepertoireMove]] = [:]

    init(side: Side) { self.side = side }

    private enum CodingKeys: CodingKey { case side, moves }
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        side = try c.decode(Side.self, forKey: .side)
        for item in try c.decode([RepertoireMove].self, forKey: .moves) {
            if let key = Position(fen: item.epd)?.key { moves[key, default: []].append(item) }
        }
    }
    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(side, forKey: .side)
        try c.encode(moves.values.flatMap { $0 }, forKey: .moves)
    }

    // MARK: Reading

    var isEmpty: Bool { moves.isEmpty }
    /// How many of the player's own moves are stored.
    var count: Int { cards.count }
    private var cards: [Card] { moves.values.flatMap { $0.compactMap(\.card) } }
    func dueCount(now: Date) -> Int { cards.filter { $0.due <= now }.count }

    func moves(at key: UInt64) -> [RepertoireMove] { moves[key] ?? [] }
    /// The player's own moves at a position.
    func answers(at key: UInt64) -> [RepertoireMove] { moves(at: key).filter { $0.card != nil } }
    func contains(_ move: Move, at key: UInt64) -> Bool { moves(at: key).contains { $0.move == move } }

    /// Whether every move of the player on the way is stored.
    func covers(_ line: [Move]) -> Bool {
        var position = Position.start
        for move in line {
            if position.turn == side, !contains(move, at: position.key) { return false }
            position = position.after(move)
        }
        return true
    }

    // MARK: Editing

    /// Adds every move of a line from the starting position. A last move by the opponent is left out, since nothing answers it.
    mutating func add(_ line: [Move], now: Date) {
        var line = line
        if line.position.turn == side, !line.isEmpty { line.removeLast() }
        var position = Position.start
        for move in line {
            if !contains(move, at: position.key) {
                let card = position.turn == side ? Card(due: now) : nil
                moves[position.key, default: []].append(RepertoireMove(epd: position.epd, move: move, card: card))
            }
            position = position.after(move)
        }
    }

    /// Removes a move and everything that can no longer be reached without it.
    mutating func remove(_ move: Move, at position: Position) {
        moves[position.key]?.removeAll { $0.move == move }
        let reachable = Set(walk().map(\.key))
        moves = moves.filter { reachable.contains($0.key) && !$0.value.isEmpty }
    }

    mutating func review(_ move: Move, at key: UInt64, correct: Bool, now: Date) {
        guard let i = moves[key]?.firstIndex(where: { $0.move == move }) else { return }
        moves[key]![i].card?.review(correct: correct, now: now)
    }

    // MARK: Walking

    struct Stop {
        let key: UInt64
        let position: Position
        let path: [Move]
    }

    /// Every position in the repertoire once, nearest first, by its shortest path.
    func walk() -> [Stop] {
        var stops = [Stop(key: Position.start.key, position: .start, path: [])]
        var seen: Set = [stops[0].key]
        var next = 0
        while next < stops.count {
            let stop = stops[next]
            next += 1
            for item in moves(at: stop.key) {
                let position = stop.position.after(item.move)
                let key = position.key
                if seen.insert(key).inserted { stops.append(Stop(key: key, position: position, path: stop.path + [item.move])) }
            }
        }
        return stops
    }

    struct Gap: Identifiable, Hashable, Sendable {
        /// Ends with the opponent's move that has no answer.
        let path: [Move]
        let tally: Tally
        var id: [Move] { path }
    }

    /// Opponent moves from the player's games that the repertoire has no answer to, most common first.
    func gaps(in tree: GameTree, minimum: Int) -> [Gap] {
        guard !isEmpty else { return [] }
        var result: [Gap] = []
        for stop in walk() where stop.position.turn != side && stop.path.count < Mistake.plies {
            for branch in tree[stop.key]?.branches ?? [] where branch.tally.total >= minimum {
                if answers(at: stop.position.after(branch.move).key).isEmpty {
                    result.append(Gap(path: stop.path + [branch.move], tally: branch.tally))
                }
            }
        }
        return result.sorted { ($0.tally.total, $1.path.count) > ($1.tally.total, $0.path.count) }
    }

    /// Complete lines, for browsing.
    func lines() -> [[Move]] {
        walk().filter { stop in
            !stop.path.isEmpty && moves(at: stop.key).isEmpty
        }.map(\.path)
    }

    /// Fills the repertoire with the player's most played moves, replacing those the engine calls bad.
    mutating func add(from tree: GameTree, verdicts: [String: Verdict], minimum: Int, now: Date) {
        var queue: [(Position, [Move])] = [(.start, [])]
        var seen = Set<UInt64>()
        while !queue.isEmpty {
            let (position, path) = queue.removeFirst()
            let key = position.key
            guard path.count < 16, seen.insert(key).inserted, let node = tree[key] else { continue }
            let branches = node.branches.filter { $0.tally.total >= minimum }
            if position.turn != side {
                queue += branches.map { (position.after($0.move), path + [$0.move]) }
                continue
            }
            var choices = answers(at: key).map(\.move)
            if choices.isEmpty, let favourite = branches.first?.move {
                let verdict = verdicts["\(position.epd)|\(favourite.uci)"]
                choices = [verdict.map { $0.cost >= Mistake.threshold ? $0.best : favourite } ?? favourite]
            }
            for move in choices {
                add(path + [move], now: now)
                queue.append((position.after(move), path + [move]))
            }
        }
    }

    // MARK: Training

    /// Whether a move should be asked. With `everything`, all moves count until they are in `done`.
    func isDue(_ item: RepertoireMove, now: Date, everything: Bool, done: Set<String>) -> Bool {
        guard let card = item.card, !done.contains(item.id) else { return false }
        return everything || card.due <= now
    }

    /// A line from the starting position that passes through due moves, or nil when nothing is due.
    func trainingLine(now: Date, everything: Bool, done: Set<String>) -> [Move]? {
        let isDue = { (item: RepertoireMove) in self.isDue(item, now: now, everything: everything, done: done) }
        for stop in walk() {
            guard let first = moves(at: stop.key).first(where: isDue) else { continue }
            var line = stop.path + [first.move]
            var position = stop.position.after(first.move)
            var seen: Set = [stop.key]
            // Carry on for as long as something further down is due.
            while seen.insert(position.key).inserted {
                let here = moves(at: position.key)
                guard let next = here.first(where: isDue) ?? here.first(where: { leadsToDue(position.after($0.move), isDue) }) else { break }
                line.append(next.move)
                position = position.after(next.move)
            }
            return line
        }
        return nil
    }

    private func leadsToDue(_ start: Position, _ isDue: (RepertoireMove) -> Bool) -> Bool {
        var stack = [start]
        var seen = Set<UInt64>()
        while let position = stack.popLast() {
            let key = position.key
            guard seen.insert(key).inserted else { continue }
            for item in moves(at: key) {
                if isDue(item) { return true }
                stack.append(position.after(item.move))
            }
        }
        return false
    }
}

extension RepertoireMove: Identifiable {
    var id: String { "\(epd)|\(move.uci)" }
}
