import Foundation

/// One of the player's moves in a game.
struct GameMove: Hashable, Sendable {
    let ply: Int
    let move: Move
    let position: Position
    /// Key of the verdict.
    let id: String
}

extension Game {
    /// The player's own moves in the opening.
    var ownMoves: [GameMove] {
        var result: [GameMove] = []
        var position = Position.start
        for (ply, move) in moves.prefix(Mistake.plies).enumerated() {
            if position.turn == side {
                result.append(GameMove(ply: ply, move: move, position: position, id: Verdict.id(move, in: position)))
            }
            position = position.after(move)
        }
        return result
    }
}

/// How the opening of one game went.
struct GameReview: Identifiable, Hashable, Sendable {
    struct Slip: Hashable, Sendable {
        let path: [Move]
        let position: Position
        let move: Move
        let verdict: Verdict
    }
    let id: String
    let side: Side
    let opponent: String
    let outcome: Outcome
    let date: Date
    let opening: String
    let url: String
    /// Where the opening stands: after move 12, or at the end of a shorter game.
    let end: [Move]
    /// The first move that really hurt. Nil if there was none.
    let slip: Slip?

    /// Winning chance a move must give away to count here. Higher than for repeated mistakes, because this is
    /// about the one moment that mattered.
    static let threshold = 10.0

    /// Nil while some of the moves before the first slip haven't been judged.
    init?(_ game: Game, book: OpeningBook, verdicts: [String: Verdict]) {
        var slip: Slip?
        for item in game.ownMoves {
            guard let verdict = verdicts[item.id] else { return nil }
            if verdict.best != item.move, verdict.cost >= GameReview.threshold {
                slip = Slip(path: Array(game.moves.prefix(item.ply)), position: item.position, move: item.move, verdict: verdict)
                break
            }
        }
        self.slip = slip
        id = game.id
        side = game.side
        opponent = game.opponent
        outcome = game.outcome
        date = game.date
        url = game.url
        end = Array(game.moves.prefix(Mistake.plies))
        opening = book.name(of: game.moves)?.family ?? "Opening"
    }
}

/// An opponent's mistake that the player didn't punish.
struct MissedChance: Identifiable, Hashable, Sendable {
    let side: Side
    /// Ends with the opponent's mistake.
    let path: [Move]
    let position: Position
    /// What the player did instead of punishing it.
    let move: Move
    let verdict: Verdict
    /// Links to the games in which it happened, latest first.
    let games: [String]
    let latest: Date

    var id: String { "\(position.epd)|\(move.uci)" }

    /// The player must have stood clearly better after the opponent's mistake.
    static let advantage = 60.0

    /// Looks for them wherever two of the player's moves in a row have been judged, those missed most often and
    /// at the highest price first. `steps` holds the verdict keys of the player's own moves for each game.
    static func find(in games: [Game], steps: [String: [String]], verdicts: [String: Verdict]) -> [MissedChance] {
        struct Found {
            let game: Game
            let index: Int
            var games: [(url: String, date: Date)]
        }
        var found: [String: Found] = [:]
        for game in games {
            guard let keys = steps[game.id] else { continue }
            for index in keys.indices.dropFirst() {
                guard let now = verdicts[keys[index]], now.cost >= Mistake.threshold,
                      let before = verdicts[keys[index - 1]] else { continue }
                let chance = Verdict.winChance(now.bestScore)
                // The opponent's move is what brought the advantage.
                guard chance >= advantage, chance - Verdict.winChance(before.playedScore) >= Mistake.threshold else { continue }
                found[keys[index], default: Found(game: game, index: index, games: [])].games.append((game.url, game.date))
            }
        }
        return found.map { key, item in
            let path = Array(item.game.moves.prefix(item.game.side.rawValue + 2 * item.index))
            let games = item.games.sorted { $0.date > $1.date }
            return MissedChance(
                side: item.game.side, path: path, position: path.position, move: item.game.moves[path.count],
                verdict: verdicts[key]!, games: games.map(\.url), latest: games[0].date)
        }
        .sorted { ($0.weight, $1.id) > ($1.weight, $0.id) }
    }

    private var weight: Double { Double(games.count) * verdict.cost }

    /// Learned once the position was solved after the last time the chance was missed.
    func isLearned(_ records: [String: PuzzleRecord]) -> Bool {
        guard let record = records[position.epd] else { return false }
        return record.streak > 0 && record.last > latest
    }
}

/// An opening position in which the player keeps using a lot of time.
struct Hesitation: Identifiable, Hashable, Sendable {
    let side: Side
    let path: [Move]
    let position: Position
    /// The player's most frequent move here.
    let usual: Move
    /// How many different moves they have tried here.
    let choices: Int
    /// Typical thinking time in seconds, over the games counted.
    let seconds: Double
    /// Typical thinking time as a share of the starting time.
    let share: Double
    let games: Int

    var id: String { "\(side.rawValue)\(position.epd)" }

    /// A 25th of the starting time: 7 seconds in a 3 minute game, 24 seconds in a 10 minute game.
    static let threshold = 0.04
    /// In bullet that share is only a moment, so it takes this many seconds as well.
    static let seconds = 5.0
    /// Only the latest visits count, so that it goes away once the player knows what to do.
    static let visits = 10
}

extension GameTree {
    /// Positions where the player typically thinks for long, those that cost the most time in total first.
    func hesitations(minimum: Int) -> [Hesitation] {
        var result: [Hesitation] = []
        // The first move says little, because the clock starts before the player is ready.
        for node in nodes.values where node.ply >= 2 && node.ply < Mistake.plies && node.ply % 2 == side.rawValue && node.tally.total >= minimum {
            let key = path(to: node).position.key
            let visits = node.branches.flatMap(\.games).sorted().suffix(Hesitation.visits)
            var times: [(share: Double, seconds: Double)] = []
            for index in visits {
                let game = games[index]
                guard let thinking = game.thinking, let base = game.baseTime else { continue }
                // The position may have come about a move earlier or later than in the game that stands for the node.
                let ply = Array(game.moves.prefix(node.ply)).position.key == key ? node.ply : game.ply(of: key)
                guard let ply, thinking.indices.contains(ply / 2) else { continue }
                times.append((thinking[ply / 2], thinking[ply / 2] * base))
            }
            guard times.count >= minimum, let usual = node.branches.first else { continue }
            let share = median(times.map(\.share)), seconds = median(times.map(\.seconds))
            guard share >= Hesitation.threshold, seconds >= Hesitation.seconds else { continue }
            let path = path(to: node)
            result.append(Hesitation(
                side: side, path: path, position: path.position, usual: usual.move, choices: node.branches.count,
                seconds: seconds, share: share, games: times.count))
        }
        return result.sorted { ($0.share * Double($0.games), $1.id) > ($1.share * Double($1.games), $0.id) }
    }
}

private extension Game {
    func ply(of key: UInt64) -> Int? {
        var position = Position.start
        for (ply, move) in moves.enumerated() {
            if position.key == key { return ply }
            position = position.after(move)
        }
        return nil
    }
}

private func median(_ values: [Double]) -> Double {
    let sorted = values.sorted()
    let middle = sorted.count / 2
    return sorted.count % 2 == 1 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2
}
