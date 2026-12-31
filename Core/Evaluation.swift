import Foundation

/// A move with its score in centipawns for the player who moves, and the moves expected from here, starting with it.
struct ScoredMove: Hashable, Sendable {
    let move: Move
    let score: Int
    var line: [Move] = []
}

/// What the engine says about one move in one position. Scores are centipawns for the player who moves.
struct Verdict: Codable, Hashable, Sendable {
    let best: Move
    let bestScore: Int
    let playedScore: Int

    /// A move that costs this much in a quick search, which is off by up to 4 points, is searched again carefully.
    static let doubt = 6.0
    /// A move that costs this much, about a pawn, is taken back in training.
    static let costly = 10.0

    static func winChance(_ centipawns: Int) -> Double { 100 / (1 + exp(-0.00368208 * Double(centipawns))) }

    /// The key under which the verdict on a move is saved.
    static func id(_ move: Move, in position: Position) -> String { "\(position.epd)|\(move.uci)" }

    /// Percentage points of winning chance given away.
    var cost: Double { max(0, Verdict.winChance(bestScore) - Verdict.winChance(playedScore)) }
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
    let pvs: [Line]

    /// The best moves with scores for the player who moves, best first. Lichess scores are from White's side.
    func moves(in position: Position) -> [ScoredMove] {
        pvs.compactMap { item in
            var next = position
            var line: [Move] = []
            for uci in item.moves.split(separator: " ") {
                guard let move = next.move(lichess: String(uci)) else { break }
                line.append(move)
                next = next.after(move)
            }
            guard let first = line.first, let white = item.cp ?? item.mate.map(CloudEvaluation.score) else { return nil }
            return ScoredMove(move: first, score: position.turn == .white ? white : -white, line: line)
        }
    }

    /// Mates count like in the app's engine: 10,000 less the number of plies.
    private static func score(mate: Int) -> Int { mate > 0 ? 10_000 - (2 * mate - 1) : -10_000 - 2 * mate }
}

/// Picks the opponent's move: usually one that the player's opponents have played here, otherwise a good one from the
/// engine. `chance` is a random number from 0 to 1.
func reply(played: [GameTree.Branch], engine: [ScoredMove], chance: Double) -> Move? {
    func pick(_ options: [(move: Move, weight: Double)]) -> Move? {
        var left = chance * options.reduce(0) { $0 + $1.weight }
        for option in options {
            left -= option.weight
            if left < 0 { return option.move }
        }
        return options.last?.move
    }
    let common = played.filter { $0.tally.total >= 2 }
    if !common.isEmpty { return pick(common.map { ($0.move, Double($0.tally.total)) }) }
    guard let best = engine.map(\.score).max().map(Verdict.winChance) else { return nil }
    // Any move that is about as good will do, so that it isn't the same game every time.
    return pick(engine.map { ($0.move, 5 - (best - Verdict.winChance($0.score))) }.filter { $0.1 > 1 })
}
