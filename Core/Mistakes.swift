import Foundation

/// What the engine says about one move in one position. Scores are centipawns for the player who moves.
struct Verdict: Codable, Hashable, Sendable {
    let best: Move
    let bestScore: Int
    let playedScore: Int
    /// Nil in verdicts saved before version 1.1.1, which didn't say.
    var isCareful: Bool?

    static func winChance(_ centipawns: Int) -> Double { 100 / (1 + exp(-0.00368208 * Double(centipawns))) }

    /// The key under which the verdict on a move is saved.
    static func id(_ move: Move, in position: Position) -> String { "\(position.epd)|\(move.uci)" }

    /// Percentage points of winning chance given away.
    var cost: Double { max(0, Verdict.winChance(bestScore) - Verdict.winChance(playedScore)) }

    /// Whether the cost can be relied on where moves count from `doubt` on: the quick search is off by up to 4 points.
    /// Moves that cost as much as a mistake have always been searched carefully.
    func isSettled(from doubt: Double) -> Bool { isCareful == true || cost < doubt || cost >= Mistake.threshold }
}

/// A move the player has chosen in the opening, with everything needed to judge it.
struct Habit: Identifiable, Hashable, Sendable {
    let side: Side
    let path: [Move]
    let position: Position
    let move: Move
    let tally: Tally
    let games: [Int]

    /// Same on every launch; also the key of the saved verdict.
    var id: String { "\(position.epd)|\(move.uci)" }
}

extension Tally {
    /// A slightly inferior move that has kept winning over many games is a style, not a failure.
    func worksInPractice(_ verdict: Verdict) -> Bool {
        verdict.cost < 2 * Mistake.threshold && total >= 20 && score > 0.5
    }
}

struct Mistake: Identifiable, Hashable, Sendable {
    enum Reason: Hashable, Sendable {
        case badMove(Verdict)
        case leftRepertoire(expected: Move)
    }
    let habit: Habit
    let reason: Reason

    var id: String { habit.id }
    var better: Move {
        switch reason {
        case .badMove(let verdict): verdict.best
        case .leftRepertoire(let expected): expected
        }
    }
    var weight: Double {
        switch reason {
        case .badMove(let verdict): Double(habit.tally.total) * verdict.cost
        case .leftRepertoire: Double(habit.tally.total) * Mistake.threshold
        }
    }

    /// Winning chance a move must give away to count as bad.
    static let threshold = 6.0
    /// Only the first 12 moves count as the opening.
    static let plies = 24
}

extension GameTree {
    /// The player's own moves, most played first. Moves that they avoided in the last three visits count as fixed and are left out.
    func habits(minimum: Int) -> [Habit] {
        var result: [Habit] = []
        for node in nodes.values where node.ply < Mistake.plies && node.ply % 2 == side.rawValue {
            let branches = node.branches.filter { branch in
                branch.tally.total >= minimum && (node.recent.count < 3 || node.recent.contains(branch.move))
            }
            guard !branches.isEmpty else { continue }
            let path = path(to: node)
            let position = path.position
            result += branches.map {
                Habit(side: side, path: path, position: position, move: $0.move, tally: $0.tally, games: $0.games)
            }
        }
        return result.sorted { ($0.tally.total, $1.id) > ($1.tally.total, $0.id) }
    }

    /// Mistakes, costliest first. A move in the repertoire is the player's choice, so it never counts.
    func mistakes(habits: [Habit], verdicts: [String: Verdict], repertoire: Repertoire) -> [Mistake] {
        habits.compactMap { habit -> Mistake? in
            let known = repertoire.answers(at: habit.position.key)
            if known.contains(where: { $0.move == habit.move }) { return nil }
            if let verdict = verdicts[habit.id], verdict.best != habit.move, verdict.cost >= Mistake.threshold, !habit.tally.worksInPractice(verdict) {
                // The repertoire already has an answer here, so show that one instead of the engine's.
                if let expected = known.first { return Mistake(habit: habit, reason: .leftRepertoire(expected: expected.move)) }
                return Mistake(habit: habit, reason: .badMove(verdict))
            }
            return known.first.map { Mistake(habit: habit, reason: .leftRepertoire(expected: $0.move)) }
        }
        .sorted { ($0.weight, $1.id) > ($1.weight, $0.id) }
    }
}

struct OpeningResult: Hashable, Sendable {
    let side: Side
    let name: String
    let tally: Tally
    /// How many of the games are from the last year of play.
    let recent: Int
    /// Shortest way into the opening.
    let path: [Move]
}

extension GameTree {
    /// How the player does in each opening family, most played first.
    func openingResults(book: OpeningBook) -> [OpeningResult] {
        let year = (games.map(\.date).max() ?? .now).addingTimeInterval(-365 * 86_400)
        var found: [String: (tally: Tally, recent: Int, path: [Move])] = [:]
        for game in games {
            var position = Position.start
            var family: String?
            var entry: [String: Int] = [:]
            for (ply, move) in game.moves.enumerated() {
                position = position.after(move)
                guard let name = book[position.key]?.family else { continue }
                family = name
                if entry[name] == nil { entry[name] = ply + 1 }
            }
            guard let family, let ply = entry[family] else { continue }
            var item = found[family] ?? (Tally(), 0, Array(game.moves.prefix(ply)))
            item.tally.add(game.outcome)
            if game.date > year { item.recent += 1 }
            if ply < item.path.count { item.path = Array(game.moves.prefix(ply)) }
            found[family] = item
        }
        return found
            .map { OpeningResult(side: side, name: $0.key, tally: $0.value.tally, recent: $0.value.recent, path: $0.value.path) }
            .sorted { ($0.tally.total, $1.name) > ($1.tally.total, $0.name) }
    }
}
