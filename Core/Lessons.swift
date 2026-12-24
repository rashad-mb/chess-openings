import Foundation

/// The same wrong move in the same opening, however the position came about.
struct Lesson: Identifiable, Hashable, Sendable {
    let side: Side
    let opening: String
    /// Every position it happened in, costliest first.
    let mistakes: [Mistake]
    /// When it last happened in a game.
    let latest: Date

    var id: String { "\(side.rawValue)|\(opening)|\(mistakes[0].habit.move.uci)" }
    var main: Mistake { mistakes[0] }
    var tally: Tally {
        mistakes.reduce(into: Tally()) {
            $0.win += $1.habit.tally.win
            $0.draw += $1.habit.tally.draw
            $0.loss += $1.habit.tally.loss
        }
    }
    var weight: Double { mistakes.reduce(0) { $0 + $1.weight } }

    /// Learned once every position was solved after the last time it went wrong in a game.
    func isLearned(_ records: [String: PuzzleRecord]) -> Bool {
        mistakes.allSatisfy { mistake in
            guard let record = records[mistake.habit.position.epd] else { return false }
            return record.streak > 0 && record.last > latest
        }
    }

    /// Groups mistakes into lessons, costliest first.
    static func group(_ mistakes: [Mistake], book: OpeningBook, trees: [Side: GameTree]) -> [Lesson] {
        struct Key: Hashable {
            let side: Side, opening: String, move: Move
        }
        return Dictionary(grouping: mistakes) { mistake in
            Key(side: mistake.habit.side, opening: book.name(of: mistake.habit.path)?.family ?? "Opening", move: mistake.habit.move)
        }
        .map { key, items in
            let games = trees[key.side]?.games ?? []
            let dates = items.flatMap(\.habit.games).filter(games.indices.contains).map { games[$0].date }
            return Lesson(
                side: key.side, opening: key.opening,
                mistakes: items.sorted { ($0.weight, $1.id) > ($1.weight, $0.id) },
                latest: dates.max() ?? .distantPast)
        }
        .sorted { ($0.weight, $1.id) > ($1.weight, $0.id) }
    }
}
