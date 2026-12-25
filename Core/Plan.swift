import Foundation

/// Something in an opening that costs the player points, with the positions to practise it in.
struct Fix: Hashable, Sendable {
    enum Source: Hashable, Sendable {
        /// A mistake the player repeats.
        case repeated(Lesson)
        /// An opponent's mistake that the player lets go.
        case missed(MissedChance)
        /// An opponent's move that the player has no answer to.
        case unanswered(Repertoire.Gap)
    }
    let opening: String
    let source: Source
    let puzzles: [Puzzle]
    let weight: Double

    var puzzle: Puzzle { puzzles[0] }

    /// How many games it happened in.
    var count: Int {
        switch source {
        case .repeated(let lesson): lesson.tally.total
        case .missed(let chance): chance.games.count
        case .unanswered(let gap): gap.tally.total
        }
    }

    /// A bad score has many causes, so an unanswered move only gets the blame for this many percentage points.
    private static let blame = 15.0

    /// Everything there is to fix with one color, costliest first. `answers` holds the best move for positions
    /// without an answer. What was practised and hasn't happened again is left out.
    static func find(
        lessons: [Lesson], chances: [MissedChance], gaps: [Repertoire.Gap], answers: [String: Move],
        records: [String: PuzzleRecord], book: OpeningBook
    ) -> [Fix] {
        func family(_ path: [Move]) -> String { book.name(of: path)?.family ?? "Opening" }
        var result: [Fix] = []
        // One position is one problem, even when it shows in more than one way.
        var seen = Set<String>()
        for lesson in lessons {
            let puzzles = lesson.mistakes.map(Puzzle.init)
            seen.formUnion(puzzles.map(\.id))
            if !lesson.isLearned(records) {
                result.append(Fix(opening: lesson.opening, source: .repeated(lesson), puzzles: puzzles, weight: lesson.weight))
            }
        }
        for chance in chances {
            guard seen.insert(chance.position.epd).inserted, !chance.isLearned(records) else { continue }
            result.append(Fix(opening: family(chance.path), source: .missed(chance), puzzles: [Puzzle(chance)], weight: chance.weight))
        }
        for gap in gaps {
            let loss = min((0.5 - gap.tally.score) * 100, blame)
            let position = gap.path.position
            guard loss > 0, let answer = answers[position.epd], seen.insert(position.epd).inserted else { continue }
            let puzzle = Puzzle(side: position.turn, path: gap.path, best: answer, mistake: nil, games: gap.tally.total)
            result.append(Fix(opening: family(gap.path), source: .unanswered(gap), puzzles: [puzzle], weight: loss * Double(gap.tally.total)))
        }
        return result.sorted { ($0.weight, $1.puzzle.id) > ($1.weight, $0.puzzle.id) }
    }
}

/// One opening with what to do in it.
struct OpeningPlan: Hashable, Sendable {
    let side: Side
    let name: String
    /// How the games with it went.
    let tally: Tally
    /// Shortest way into the opening.
    let path: [Move]
    /// Only the costliest few, so that there is always a clear next step.
    let fixes: [Fix]

    var weight: Double { fixes.reduce(0) { $0 + $1.weight } }

    static let fixes = 3

    /// All openings the player has games or lines in: first those that cost the most points, then the most played.
    static func all(side: Side, results: [OpeningResult], fixes: [Fix], lines: [String: [[Move]]]) -> [OpeningPlan] {
        let played = Dictionary(results.map { ($0.name, $0) }) { first, _ in first }
        let byName = Dictionary(grouping: fixes, by: \.opening)
        return Set(played.keys).union(byName.keys).union(lines.keys).map { name in
            let top = Array((byName[name] ?? []).prefix(OpeningPlan.fixes))
            let path = played[name]?.path ?? top.first?.puzzle.path ?? lines[name]?.first ?? []
            return OpeningPlan(side: side, name: name, tally: played[name]?.tally ?? Tally(), path: path, fixes: top)
        }
        .sorted { ($0.weight, $0.tally.total, $1.name) > ($1.weight, $1.tally.total, $0.name) }
    }
}

extension Repertoire {
    /// A few lines to play next: those that lead through the positions in `through` first, then those the player's
    /// games follow the longest. Lines with moves the player doesn't know yet come before the others.
    func linesToPlay(_ lines: [[Move]], tree: GameTree, through: Set<UInt64>, count: Int = 3) -> [[Move]] {
        struct Rank {
            var isNew = 0, hasFix = 0, games = 0
        }
        let ranked = lines.map { line in
            var rank = Rank(isNew: answers(in: line).allSatisfy { $0.card!.isKnown } ? 0 : 1)
            var position = Position.start
            for move in line {
                if through.contains(position.key) { rank.hasFix = 1 }
                position = position.after(move)
                rank.games += tree[position.key]?.tally.total ?? 0
            }
            return (line: line, rank: rank)
        }
        // Equal ones keep their order.
        return ranked.enumerated().sorted {
            let (a, b) = ($0.element.rank, $1.element.rank)
            return (a.isNew, a.hasFix, a.games, $1.offset) > (b.isNew, b.hasFix, b.games, $0.offset)
        }
        .prefix(count).map(\.element.line)
    }
}

/// Positions the player often gets, each with their answer: from the repertoire, otherwise the move they usually play,
/// or the engine's when that one is bad. Most frequent first. Needs no new engine work.
func answerPuzzles(habits: [Habit], verdicts: [String: Verdict], repertoire: Repertoire) -> [Puzzle] {
    Dictionary(grouping: habits.filter { !$0.path.isEmpty }, by: \.position.epd).values.compactMap { group -> Puzzle? in
        let favourite = group.max { ($0.tally.total, $1.id) < ($1.tally.total, $0.id) }!
        let verdict = verdicts[favourite.id]
        let isBad = verdict.map { $0.best != favourite.move && $0.cost >= Mistake.threshold } ?? false
        let own = verdict.map { isBad ? $0.best : favourite.move }
        guard let best = repertoire.answers(at: favourite.position.key).first?.move ?? own else { return nil }
        return Puzzle(
            side: favourite.side, path: favourite.path, best: best, mistake: isBad && favourite.move != best ? favourite.move : nil,
            games: group.reduce(0) { $0 + $1.tally.total })
    }
    .sorted { ($0.games, $1.path.count, $1.id) > ($1.games, $0.path.count, $0.id) }
}

extension GameTree {
    /// Where the player's games often get to and then part ways, most frequent first. For playing on.
    func frequentPositions(minimum: Int? = nil, limit: Int = 40) -> [[Move]] {
        let minimum = minimum ?? max(2, games.count / 300)
        return nodes.values
            .filter { node in
                (6...Mistake.plies).contains(node.ply) && node.tally.total >= minimum && !node.branches.contains { $0.tally.total >= minimum }
            }
            .sorted { ($0.tally.total, $0.game, $1.ply) > ($1.tally.total, $1.game, $0.ply) }
            .prefix(limit).map(path)
    }
}
