import Foundation

/// A position from the player's games in which one move is clearly best.
struct Puzzle: Codable, Identifiable, Hashable, Sendable {
    let side: Side
    /// Moves that lead to the position.
    let path: [Move]
    let best: Move
    /// What the player did in their games, when that was a mistake.
    let mistake: Move?
    /// How many games reached the position.
    let games: Int
    /// Set when the opponent has just made a mistake that the player didn't punish.
    var isChance: Bool?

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

    /// Winning chance by which the best move must beat every other move.
    static let margin = 6.0
    /// Another move that gives away less than this is accepted too.
    static let tolerance = 3.0

    /// Whether a position makes a good puzzle: one move stands out, the game is still open, and it isn't just taking back.
    static func isInstructive(_ position: Position, best: Move, score: Int, second: Int?, lastMove: Move?) -> Bool {
        guard let second, abs(score) <= 400 else { return false }
        if let lastMove, best.to == lastMove.to { return false }
        return Verdict.winChance(score) - Verdict.winChance(second) >= margin
    }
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

extension GameTree {
    struct Candidate: Sendable {
        let path: [Move]
        let position: Position
        /// The player's most frequent move here.
        let played: Move
        let games: Int
    }

    /// Positions with the player to move from the openings they play most, most frequent first. They start at
    /// move 4, where openings begin to differ, and end at move 15.
    func puzzleCandidates(book: OpeningBook, openings: Int = 5) -> [Candidate] {
        let families = games.map { book.name(of: $0.moves)?.family }
        let count = Dictionary(families.compactMap { $0 }.map { ($0, 1) }, uniquingKeysWith: +)
        let top = Set(count.sorted { ($0.value, $1.key) > ($1.value, $0.key) }.prefix(openings).map(\.key))

        var result: [Candidate] = []
        var seen = Set<UInt64>()
        for (index, game) in games.enumerated().reversed() where families[index].map(top.contains) == true {
            var position = Position.start
            for (ply, move) in game.moves.enumerated() {
                defer { position = position.after(move) }
                guard ply >= 6, position.turn == side else { continue }
                let key = position.key
                guard seen.insert(key).inserted, let node = self[key], let favourite = node.branches.first else { continue }
                result.append(Candidate(path: Array(game.moves.prefix(ply)), position: position, played: favourite.move, games: node.tally.total))
            }
        }
        // Equal counts keep the newest games first.
        return result.enumerated().sorted { ($0.element.games, $1.offset) > ($1.element.games, $0.offset) }.map(\.element)
    }
}
