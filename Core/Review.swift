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

/// How good the moves of an opening must be for it to count as clean.
enum Strictness: Int, CaseIterable, Sendable {
    case relaxed, normal, strict

    var name: String {
        switch self {
        case .relaxed: "Relaxed"
        case .normal: "Normal"
        case .strict: "Strict"
        }
    }

    /// Winning chance that a single move may not give away.
    var move: Double {
        switch self {
        case .relaxed: 10
        case .normal: 6
        case .strict: 4
        }
    }

    var explanation: String { "An opening is clean when no move costs \(Int(move)) or more points of your winning chance." }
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
    /// The costliest move. Nil if the opening was clean.
    let slip: Slip?
    /// White's winning chance after the slip, or where the opening ends without one. In percent.
    let whiteChance: Double

    /// Moves that seem to cost this much are searched carefully, because in truth they may cost enough to count.
    static let doubt = 3.0

    /// Nil while some of the moves haven't been judged. `tree` tells which dubious moves work for the player.
    init?(_ game: Game, book: OpeningBook, verdicts: [String: Verdict], tree: GameTree, strictness: Strictness) {
        var worst: Slip?
        var chance = 50.0, worstChance = 50.0
        for item in game.ownMoves {
            guard let verdict = verdicts[item.id], verdict.isSettled(from: GameReview.doubt) else { return nil }
            let own = Verdict.winChance(verdict.playedScore)
            chance = game.side == .white ? own : 100 - own
            guard verdict.best != item.move, verdict.cost >= strictness.move, verdict.cost > worst?.verdict.cost ?? 0 else { continue }
            let tally = tree[item.position.key]?.branches.first { $0.move == item.move }?.tally
            if tally?.worksInPractice(verdict) == true { continue }
            worst = Slip(path: Array(game.moves.prefix(item.ply)), position: item.position, move: item.move, verdict: verdict)
            worstChance = chance
        }
        slip = worst
        whiteChance = worst == nil ? chance : worstChance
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

extension GameReview {
    /// Sums up the opening in a few words.
    var title: String {
        guard let slip else { return "Clean opening" }
        let name = slip.position.san(slip.move)
        return slip.verdict.cost < Mistake.threshold ? "\(name) was inaccurate" : "\(name) was the mistake"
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
