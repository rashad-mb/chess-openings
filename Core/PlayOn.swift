import Foundation

/// Playing on where a prepared line ends.
enum PlayOn {
    /// Zero, or the length of the games in the UI tests, which start the app with `-playOnMoves 2`.
    private static let short: Int = {
        #if DEBUG
        return UserDefaults.standard.integer(forKey: "playOnMoves")
        #else
        return 0
        #endif
    }()
    /// How many good moves the player has to find.
    static let moves = short > 0 ? short : 8
    /// Winning chance a move must give away to stop the game. Nothing stops the short ones, so that they always end.
    static let threshold = short > 0 ? 200.0 : 8.0
    /// A move that gives away this much is playable, but doesn't count as good.
    static let tolerance = 3.0
    /// The game ends after this many moves, good or not.
    static let limit = 2 * moves

    /// Picks the opponent's move: usually one that real opponents have played here, otherwise a good one from the
    /// engine. `chance` is a random number from 0 to 1.
    static func reply(played: [GameTree.Branch], engine: [(move: Move, score: Int)], chance: Double) -> Move? {
        let common = played.filter { $0.tally.total >= 2 }
        if !common.isEmpty { return pick(common.map { ($0.move, Double($0.tally.total)) }, chance) }
        guard let best = engine.map(\.score).max() else { return nil }
        // Any move that is about as good will do, so that it isn't the same game every time.
        let good = engine.filter { Verdict.winChance(best) - Verdict.winChance($0.score) < 4 }
        return pick(good.map { move, score in (move, 5 - (Verdict.winChance(best) - Verdict.winChance(score))) }, chance)
    }

    private static func pick(_ options: [(move: Move, weight: Double)], _ chance: Double) -> Move? {
        var left = chance * options.reduce(0) { $0 + $1.weight }
        for option in options {
            left -= option.weight
            if left < 0 { return option.move }
        }
        return options.last?.move
    }
}

extension GameTree {
    /// Where the player's games stop being familiar: the longest starts that at least two games share.
    /// For playing on without a repertoire. Latest games first.
    func familiarLines(limit: Int = 40) -> [[Move]] {
        var result: [[Move]] = []
        var seen = Set<UInt64>()
        for game in games.reversed() {
            if result.count == limit { break }
            var position = Position.start
            var familiar = 0
            var last = position.key
            for (ply, move) in game.moves.prefix(Mistake.plies).enumerated() {
                position = position.after(move)
                guard let node = self[position.key], node.tally.total >= 2 else { break }
                familiar = ply + 1
                last = position.key
            }
            if familiar >= 6, seen.insert(last).inserted { result.append(Array(game.moves.prefix(familiar))) }
        }
        return result
    }
}

/// Reads the UCI notation of Lichess, which writes castling as the king taking its own rook.
extension Position {
    func move(lichess uci: String) -> Move? {
        guard var move = Move(uci: uci) else { return nil }
        let king = board[move.from]
        if king.kind == .king, board[move.to].belongs(to: king.side), board[move.to].kind == .rook {
            move = Move(move.from, move.from + (move.to > move.from ? 2 : -2))
        }
        return isLegal(move) ? move : nil
    }
}

/// An evaluation from the Lichess cloud.
struct CloudEvaluation: Decodable {
    struct Line: Decodable {
        let moves: String
        let cp: Int?
        let mate: Int?
    }
    let depth: Int
    let pvs: [Line]

    /// The best moves with scores for the player who moves, best first. Lichess scores are from White's side.
    func moves(in position: Position) -> [(move: Move, score: Int, line: [Move])] {
        pvs.compactMap { item in
            var next = position
            var line: [Move] = []
            for uci in item.moves.split(separator: " ") {
                guard let move = next.move(lichess: String(uci)) else { break }
                line.append(move)
                next = next.after(move)
            }
            guard let first = line.first, let white = item.cp ?? item.mate.map(CloudEvaluation.score) else { return nil }
            return (first, position.turn == .white ? white : -white, line)
        }
    }

    /// Mates count like in the app's engine: 10,000 less the number of plies.
    private static func score(mate: Int) -> Int { mate > 0 ? 10_000 - (2 * mate - 1) : -10_000 - 2 * mate }
}
