import Foundation

/// A position from the player's games with the move to find in it.
struct Puzzle: Identifiable, Hashable, Sendable {
    let side: Side
    /// Moves that lead to the position.
    let path: [Move]
    let best: Move
    /// What the player did in their games, when that was a mistake.
    let mistake: Move?
    /// How many games reached the position.
    let games: Int
    /// Set when the opponent has just made a mistake that the player didn't punish.
    var isChance = false

    /// The position, so that every way of reaching it is the same puzzle.
    let id: String
    var position: Position { Position(fen: id)! }

    init(side: Side, path: [Move], best: Move, mistake: Move?, games: Int) {
        self.side = side
        self.path = path
        id = path.position.epd
        self.best = best
        self.mistake = mistake
        self.games = games
    }

    init(_ mistake: Mistake) {
        let habit = mistake.habit
        self.init(side: habit.side, path: habit.path, best: mistake.better, mistake: habit.move, games: habit.tally.total)
    }

    init(_ chance: MissedChance) {
        self.init(side: chance.side, path: chance.path, best: chance.verdict.best, mistake: chance.move, games: chance.games.count)
        isChance = true
    }

    /// Another move that gives away less than this is accepted too.
    static let tolerance = 3.0
    /// How many good moves solve a puzzle, one after the other.
    static let moves = 3
}

struct PuzzleRecord: Codable, Hashable, Sendable {
    /// Right answers in a row.
    var streak = 0
    var misses = 0
    var last = Date.distantPast

    mutating func review(correct: Bool, now: Date) {
        streak = correct ? streak + 1 : 0
        if !correct { misses += 1 }
        last = now
    }
}

extension Array where Element == Puzzle {
    /// The next puzzle: missed ones come back after a few others, then new ones, taking turns between
    /// the player's own mistakes and typical positions, and finally the ones solved longest ago.
    func next(records: [String: PuzzleRecord], recent: [String]) -> Puzzle? {
        let open = filter { !recent.suffix(3).contains($0.id) }
        func record(_ puzzle: Puzzle) -> PuzzleRecord { records[puzzle.id] ?? PuzzleRecord() }

        let missed = open.filter { record($0).streak == 0 && record($0).misses > 0 }
        if let puzzle = missed.min(by: { record($0).last < record($1).last }) { return puzzle }

        let new = open.filter { records[$0.id] == nil }
        let wantsMistake = recent.count % 2 == 0
        if let puzzle = new.first(where: { ($0.mistake != nil) == wantsMistake }) ?? new.first { return puzzle }

        return open.min { record($0).last < record($1).last } ?? first
    }
}
