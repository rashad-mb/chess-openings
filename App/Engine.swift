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
    private static let quick: Int32 = 14
    private static let careful: Int32 = 17

    private func search(_ fen: String, only: Move? = nil, depth: Int32 = quick, count: Int = 1) async -> [EngineMove] {
        await withCheckedContinuation { done in
            queue.async {
                var lines = [EngineLine](repeating: EngineLine(), count: count)
                let found = engine_analyse(fen, only?.uci, depth, Int32(count), &lines)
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

    /// Compares a move with the best one. A quick search overrates space and center control, so moves that
    /// look bad are searched again more carefully before they count as mistakes.
    func judge(_ move: Move, in position: Position) async -> Verdict? {
        guard let verdict = await compare(move, in: position, depth: Engine.quick) else { return nil }
        guard verdict.cost >= Mistake.threshold else { return verdict }
        return await compare(move, in: position, depth: Engine.careful)
    }

    private func compare(_ move: Move, in position: Position, depth: Int32) async -> Verdict? {
        guard let best = await search(position.fen, depth: depth).first else { return nil }
        if best.move == move { return Verdict(best: move, bestScore: best.score, playedScore: best.score) }
        guard let played = await search(position.fen, only: move, depth: depth).first else { return nil }
        return Verdict(best: best.move, bestScore: best.score, playedScore: played.score)
    }
}
