import Foundation

/// How well the player knows one of their own moves.
struct Card: Codable, Hashable, Sendable {
    /// Right answers in a row.
    var streak = 0
    var misses = 0

    var isKnown: Bool { streak > 0 }

    mutating func review(correct: Bool) {
        if correct {
            streak += 1
        } else {
            streak = 0
            misses += 1
        }
    }
}

extension Card {
    private enum CodingKeys: CodingKey { case streak, misses }
    /// Versions up to 1.0.7 scheduled reviews by date instead.
    private enum OldKeys: CodingKey { case interval, lapses }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let old = try decoder.container(keyedBy: OldKeys.self)
        streak = try c.decodeIfPresent(Int.self, forKey: .streak) ?? ((try old.decodeIfPresent(Double.self, forKey: .interval) ?? 0) > 0 ? 1 : 0)
        misses = try c.decodeIfPresent(Int.self, forKey: .misses) ?? old.decodeIfPresent(Int.self, forKey: .lapses) ?? 0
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
    mutating func add(_ line: [Move]) {
        var line = line
        if line.position.turn == side, !line.isEmpty { line.removeLast() }
        var position = Position.start
        for move in line {
            if !contains(move, at: position.key) {
                let card = position.turn == side ? Card() : nil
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

    mutating func review(_ move: Move, at key: UInt64, correct: Bool) {
        guard let i = moves[key]?.firstIndex(where: { $0.move == move }) else { return }
        moves[key]![i].card?.review(correct: correct)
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

    /// Complete lines. Together they contain every move; a line that transposes into another ends there.
    func lines() -> [[Move]] {
        let stops = walk()
        let shortest = Dictionary(uniqueKeysWithValues: stops.map { ($0.key, $0.path) })
        return stops.flatMap { stop in
            moves(at: stop.key).compactMap { item in
                let path = stop.path + [item.move]
                let next = stop.position.after(item.move).key
                return moves(at: next).isEmpty || shortest[next] != path ? path : nil
            }
        }
    }

    /// Fills the repertoire with the player's most played moves, replacing those the engine calls bad.
    mutating func add(from tree: GameTree, verdicts: [String: Verdict], minimum: Int) {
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
                add(path + [move])
                queue.append((position.after(move), path + [move]))
            }
        }
    }

    // MARK: Training

    /// The player's own moves in a line.
    func answers(in line: [Move]) -> [RepertoireMove] {
        var position = Position.start
        return line.compactMap { move in
            defer { position = position.after(move) }
            return answers(at: position.key).first { $0.move == move }
        }
    }

    /// The line with the most moves to ask that the player doesn't know yet, or nil when all of them are `done`.
    func nextLine(of lines: [[Move]], done: Set<String>) -> [Move]? {
        var best: (line: [Move], score: Int)?
        for line in lines {
            let open = answers(in: line).filter { !done.contains($0.id) }
            guard !open.isEmpty else { continue }
            let score = open.filter { !$0.card!.isKnown }.count
            if score > best?.score ?? -1 { best = (line, score) }
        }
        return best?.line
    }

    // MARK: Backup

    /// Adds the moves of another copy. Where both have a move, the better known one counts.
    mutating func merge(_ other: Repertoire) {
        for (key, items) in other.moves {
            for item in items {
                if let i = moves[key]?.firstIndex(where: { $0.move == item.move }) {
                    if let theirs = item.card, let mine = moves[key]![i].card, theirs.streak > mine.streak { moves[key]![i].card = theirs }
                } else {
                    moves[key, default: []].append(item)
                }
            }
        }
    }
}

extension RepertoireMove: Identifiable {
    var id: String { "\(epd)|\(move.uci)" }
}
