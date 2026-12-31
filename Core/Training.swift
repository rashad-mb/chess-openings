import Foundation

/// A move the player has chosen in the opening, with everything needed to judge it.
struct Habit: Identifiable, Hashable, Sendable {
    let side: Side
    let path: [Move]
    let position: Position
    let move: Move
    let tally: Tally
    /// When the latest of these games was, and how it ended.
    let date: Date
    let outcome: Outcome
    /// Same on every launch; also the key of the saved verdict.
    let id: String
}

extension GameTree {
    /// The player's own moves, most played first. Moves they avoided in the last three visits count as fixed and are left out.
    func habits() -> [Habit] {
        var result: [Habit] = []
        for node in nodes.values where node.ply < openingPlies && node.ply % 2 == side.rawValue {
            let branches = node.branches.filter { node.recent.count < 3 || node.recent.contains($0.move) }
            guard !branches.isEmpty else { continue }
            let path = path(to: node)
            let position = path.position
            result += branches.map {
                let latest = games[$0.games[$0.games.count - 1]]
                return Habit(
                    side: side, path: path, position: position, move: $0.move, tally: $0.tally, date: latest.date, outcome: latest.outcome,
                    id: Verdict.id($0.move, in: position))
            }
        }
        return result.sorted { ($0.tally.total, $1.id) > ($1.tally.total, $0.id) }
    }
}

/// A position to train: the player is to move after `path`.
struct Moment: Codable, Hashable, Identifiable, Sendable {
    enum Reason: String, Codable, Sendable {
        /// The player's move there loses something.
        case mistake
        /// The player went wrong there in training.
        case slip
        /// The player is there often.
        case frequent
        /// Picked by the player, from a game or a branch.
        case picked
    }
    let side: Side
    let path: [Move]
    let reason: Reason
    /// What the player did here in their games.
    var move: Move?
    var games = 1
    /// Share of these games won, from 0 to 1. Only for `frequent`.
    var won = 0.0
    /// The latest of these games.
    var date = Date.distantPast
    var outcome = Outcome.draw
    /// What it is worth to train this, for the order.
    var weight = 0.0
    /// The same for every way into the position.
    let id: String

    init(
        side: Side, path: [Move], reason: Reason, move: Move? = nil, games: Int = 1, won: Double = 0, date: Date = .distantPast,
        outcome: Outcome = .draw, weight: Double = 0, id: String? = nil
    ) {
        self.side = side
        self.path = path
        self.reason = reason
        self.move = move
        self.games = games
        self.won = won
        self.date = date
        self.outcome = outcome
        self.weight = weight
        self.id = id ?? path.position.epd
    }

    /// Winning chance a move must give away to be worth training. Below that the engine often only dislikes a style, such
    /// as a slow setup.
    static let cost = 15.0
    /// Without this many moves on the board, there is nothing to find out yet.
    static let firstPly = 3
    /// Whoever gets a position often knows the moves before this one, so earlier positions come last.
    private static let familiarPly = 8
    /// Where a position was lost before the move, or is still won after it, there is little to learn.
    private static let decided = 350

    /// Mistakes, costliest first: how often the player makes them, times what they cost.
    static func mistakes(_ habits: [Habit], _ verdicts: [String: Verdict]) -> [Moment] {
        let found = habits.compactMap { habit -> Moment? in
            guard let verdict = verdicts[habit.id], verdict.best != habit.move, verdict.cost >= cost,
                  habit.path.count >= firstPly, verdict.bestScore >= -decided, verdict.playedScore <= decided else { return nil }
            return Moment(
                side: habit.side, path: habit.path, reason: .mistake, move: habit.move, games: habit.tally.total,
                date: habit.date, outcome: habit.outcome, weight: Double(habit.tally.total) * verdict.cost, id: habit.position.epd)
        }
        // Of two mistakes in one position, the costlier one.
        return found.sorted { ($0.weight, $1.id) > ($1.weight, $0.id) }.unique()
    }

    /// Positions the player gets often and doesn't do well in, within a branch.
    static func frequent(in tree: GameTree, after branch: [Move] = [], limit: Int = 30) -> [Moment] {
        let nodes = tree.nodes.values
            .filter { $0.ply % 2 == tree.side.rawValue && $0.ply >= firstPly && $0.ply < openingPlies && $0.tally.total >= 3 }
            .map { ($0, Double($0.tally.total) * (1.05 - $0.tally.score) * ($0.ply < familiarPly ? 0.001 : 1)) }
            .sorted { ($0.1, $1.0.game, $1.0.ply) > ($1.1, $0.0.game, $0.0.ply) }
        var found: [Moment] = []
        for (node, weight) in nodes where found.count < limit {
            let path = tree.path(to: node)
            guard path.starts(with: branch), !path.position.legalMoves().isEmpty else { continue }
            found.append(Moment(side: tree.side, path: path, reason: .frequent, games: node.tally.total, won: node.tally.won, weight: weight))
        }
        return found
    }
}

extension [Moment] {
    /// The first one for each position.
    func unique() -> [Moment] {
        var seen = Set<String>()
        return filter { seen.insert($0.id).inserted }
    }
}

/// A branch the player trains on its own.
struct Branch: Hashable, Sendable {
    let side: Side
    let path: [Move]
    let name: String

    func contains(_ moment: Moment) -> Bool { moment.side == side && moment.path.starts(with: path) }
}

/// Which game comes next. The costliest mistake comes first, and what was missed comes back two games later. What was solved
/// rests until everything else has been solved too.
struct Schedule: Codable, Hashable, Sendable {
    struct Missed: Codable, Hashable, Sendable {
        let moment: Moment
        let due: Int
    }
    /// Games played so far.
    private var turn = 0
    private var solved = Set<String>()
    private var missed: [Missed] = []
    /// Passed over without a move, oldest first.
    private var skipped: [String] = []

    /// So many other games come before something missed returns.
    static let pause = 2
    private static let kept = 40

    /// Ends a game. `slips` are positions after the first one in which the player went wrong.
    mutating func close(_ moment: Moment, isMissed: Bool, isSolved: Bool, slips: [Moment]) {
        turn += 1
        let back = (slips + (isMissed ? [moment] : [])).map { Missed(moment: $0, due: turn + Schedule.pause) }
        let ids = Set(back.map(\.moment.id) + [moment.id])
        if isMissed { solved.remove(moment.id) } else if isSolved { solved.insert(moment.id) }
        missed = Array((back + missed.filter { !ids.contains($0.moment.id) }).prefix(Schedule.kept))
        skipped.removeAll { $0 == moment.id }
    }

    mutating func skip(_ moment: Moment) {
        skipped.removeAll { $0 == moment.id }
        skipped.append(moment.id)
    }

    /// The next of `moments`, which are in the order of their weight.
    mutating func next(of moments: [Moment], after last: Moment?, in branch: Branch?) -> Moment? {
        let known = Set(missed.map(\.moment.id))
        let waiting = missed.filter { branch?.contains($0.moment) != false && $0.moment.id != last?.id }
        /// Of those due at the same time, the first.
        func earliest(_ items: [Missed]) -> Moment? {
            items.enumerated().min { ($0.element.due, $0.offset) < ($1.element.due, $1.offset) }?.element.moment
        }
        if let due = earliest(waiting.filter { $0.due <= turn }) { return due }
        let open = moments.filter { !known.contains($0.id) && !solved.contains($0.id) && $0.id != last?.id }
        if let first = open.first(where: { !skipped.contains($0.id) }) { return first }
        if let id = skipped.first(where: { id in open.contains { $0.id == id } }) { return open.first { $0.id == id } }
        if let left = earliest(waiting) { return left }
        // Everything is solved, so it starts again.
        solved.subtract(moments.map(\.id))
        return moments.first { $0.id != last?.id } ?? moments.first ?? last
    }
}
