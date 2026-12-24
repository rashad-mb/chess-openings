import Foundation

struct EngineMove: Hashable, Sendable {
    let move: Move
    /// Centipawns for the player who moves.
    let score: Int
}

/// Stockfish, one search at a time.
final class Engine: Sendable {
    static let shared = Engine()
    private let queue = DispatchQueue(label: "engine", qos: .userInitiated)
    private static let depth: Int32 = 14

    private func search(_ fen: String, only: Move? = nil, count: Int = 1) async -> [EngineMove] {
        await withCheckedContinuation { done in
            queue.async {
                var lines = [EngineLine](repeating: EngineLine(), count: count)
                let found = engine_analyse(fen, only?.uci, Engine.depth, Int32(count), &lines)
                done.resume(returning: lines.prefix(Int(found)).compactMap { line in
                    let uci = withUnsafeBytes(of: line.move) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
                    return Move(uci: uci).map { EngineMove(move: $0, score: Int(line.centipawns)) }
                })
            }
        }
    }

    func best(in position: Position, count: Int) async -> [EngineMove] {
        await search(position.fen, count: count)
    }

    func judge(_ move: Move, in position: Position) async -> Verdict? {
        guard let best = await search(position.fen).first else { return nil }
        if best.move == move { return Verdict(best: move, bestScore: best.score, playedScore: best.score) }
        guard let played = await search(position.fen, only: move).first else { return nil }
        return Verdict(best: best.move, bestScore: best.score, playedScore: played.score)
    }
}
