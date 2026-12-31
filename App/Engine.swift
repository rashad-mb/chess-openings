import Foundation

/// Evaluations from the Lichess cloud where it has the position, otherwise from Stockfish on the phone, one search at a time.
final class Engine: Sendable {
    static let shared = Engine()
    private let queue = DispatchQueue(label: "engine", qos: .userInitiated)
    private static let quick: Int32 = 14
    private static let careful: Int32 = 17

    /// Set for work that nobody is waiting for. It runs slower but keeps the phone cool.
    @TaskLocal static var isBackground = false

    private func search(_ fen: String, only: Move? = nil, depth: Int32 = quick, count: Int = 1) async -> [ScoredMove] {
        let isBackground = Engine.isBackground
        return await withCheckedContinuation { done in
            queue.async {
                engine_set_background(isBackground ? 1 : 0)
                var lines = [EngineLine](repeating: EngineLine(), count: count)
                let found = engine_analyse(fen, only?.uci, depth, Int32(count), &lines)
                done.resume(returning: lines.prefix(Int(found)).compactMap { line in
                    let text = withUnsafeBytes(of: line.line) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
                    let moves = text.split(separator: " ").compactMap { Move(uci: String($0)) }
                    return moves.first.map { ScoredMove(move: $0, score: Int(line.centipawns), line: moves) }
                })
            }
        }
    }

    func best(in position: Position, count: Int) async -> [ScoredMove] {
        if let found = await Lichess.shared.evaluate(position, count: count) { return found }
        return await search(position.fen, count: count)
    }

    /// Compares a move with the best one. A quick search overrates space and center control, so moves that
    /// look bad are searched again more carefully before they count as mistakes.
    func judge(_ move: Move, in position: Position) async -> Verdict? {
        if let verdict = await judgeInCloud(move, in: position) { return verdict }
        guard let verdict = await compare(move, in: position, depth: Engine.quick) else { return nil }
        guard verdict.cost >= Verdict.doubt else { return verdict }
        return await compare(move, in: position, depth: Engine.careful)
    }

    /// Nil unless Lichess knows both the position and what the move leads to: its scores and those of the engine
    /// on the phone are on different scales, so one can't be compared with the other.
    private func judgeInCloud(_ move: Move, in position: Position) async -> Verdict? {
        guard let best = await Lichess.shared.evaluate(position, count: 1)?.first else { return nil }
        if best.move == move { return Verdict(best: move, bestScore: best.score, playedScore: best.score) }
        guard let reply = await Lichess.shared.evaluate(position.after(move), count: 1)?.first else { return nil }
        return Verdict(best: best.move, bestScore: best.score, playedScore: -reply.score)
    }

    private func compare(_ move: Move, in position: Position, depth: Int32) async -> Verdict? {
        guard let best = await search(position.fen, depth: depth).first else { return nil }
        if best.move == move { return Verdict(best: move, bestScore: best.score, playedScore: best.score) }
        guard let played = await search(position.fen, only: move, depth: depth).first else { return nil }
        return Verdict(best: best.move, bestScore: best.score, playedScore: played.score)
    }
}
