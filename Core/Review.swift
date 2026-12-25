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
    /// White's winning chance after the slip, or where the opening ends without one. In percent.
    let whiteChance: Double

    /// Winning chance a move must give away to count here. Higher than for repeated mistakes, because this is
    /// about the one moment that mattered.
    static let threshold = 10.0

    /// Nil while some of the moves before the first slip haven't been judged.
    init?(_ game: Game, book: OpeningBook, verdicts: [String: Verdict]) {
        var slip: Slip?
        var chance = 50.0
        for item in game.ownMoves {
            guard let verdict = verdicts[item.id] else { return nil }
            let own = Verdict.winChance(verdict.playedScore)
            chance = game.side == .white ? own : 100 - own
            if verdict.best != item.move, verdict.cost >= GameReview.threshold {
                slip = Slip(path: Array(game.moves.prefix(item.ply)), position: item.position, move: item.move, verdict: verdict)
                break
            }
        }
        self.slip = slip
        whiteChance = chance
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

    var weight: Double { Double(games.count) * verdict.cost }

    /// Learned once the position was solved after the last time the chance was missed.
    func isLearned(_ records: [String: PuzzleRecord]) -> Bool {
        guard let record = records[position.epd] else { return false }
        return record.streak > 0 && record.last > latest
    }
}
