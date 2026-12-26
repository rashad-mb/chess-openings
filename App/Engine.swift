import Foundation

struct EngineMove: Hashable, Sendable {
    let move: Move
    /// Centipawns for the player who moves.
    let score: Int
    /// The moves expected from here, starting with `move`.
    let line: [Move]
}

/// Evaluations from the Lichess cloud where it has the position, otherwise from Stockfish on the phone, one search at a time.
final class Engine: Sendable {
    static let shared = Engine()
    private let queue = DispatchQueue(label: "engine", qos: .userInitiated)
    private static let quick: Int32 = 14
    private static let careful: Int32 = 17

    /// Set for work that nobody is waiting for. It runs slower but keeps the phone cool.
    @TaskLocal static var isBackground = false

    private func search(_ fen: String, only: Move? = nil, depth: Int32 = quick, count: Int = 1) async -> [EngineMove] {
        let isBackground = Engine.isBackground
        return await withCheckedContinuation { done in
            queue.async {
                engine_set_background(isBackground ? 1 : 0)
                var lines = [EngineLine](repeating: EngineLine(), count: count)
                let found = engine_analyse(fen, only?.uci, depth, Int32(count), &lines)
                done.resume(returning: lines.prefix(Int(found)).compactMap { line in
                    let text = withUnsafeBytes(of: line.line) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
                    let moves = text.split(separator: " ").compactMap { Move(uci: String($0)) }
                    return moves.first.map { EngineMove(move: $0, score: Int(line.centipawns), line: moves) }
                })
            }
        }
    }

    func best(in position: Position, count: Int, carefully: Bool = false) async -> [EngineMove] {
        if let found = await Lichess.shared.evaluate(position, count: count) { return found }
        return await search(position.fen, depth: carefully ? Engine.careful : Engine.quick, count: count)
    }

    /// The next few moves after `move`, with best play from both sides.
    func follow(_ move: Move, in position: Position) async -> Continuation {
        var moves = [move]
        if let reply = await Lichess.shared.evaluate(position.after(move), count: 1)?.first {
            moves += reply.line
        } else if let found = await search(position.fen, only: move, depth: Engine.careful).first {
            moves = found.line
        }
        var line = Continuation(start: position, moves: moves)
        // The engine sometimes cuts its line short, so ask again from where it stopped, until things have settled.
        while line.moves.count < 16, line.settled(minimum: 8).moves.count == line.moves.count {
            guard let more = await best(in: line.position(after: line.moves.count), count: 1).first else { break }
            line = Continuation(start: position, moves: line.moves + more.line)
        }
        return line.settled(minimum: 8)
    }

    /// The best moves in a position, and what follows a certain move. All of them are searched carefully and on the
    /// same scale, so their scores can be compared.
    func lines(_ move: Move, in position: Position, count: Int) async -> (best: [EngineMove], played: EngineMove)? {
        if let known = await Lichess.shared.evaluate(position, count: count) {
            if let played = known.first(where: { $0.move == move }) { return (known, played) }
            if let reply = await Lichess.shared.evaluate(position.after(move), count: 1)?.first {
                return (known, EngineMove(move: move, score: -reply.score, line: [move] + reply.line))
            }
        }
        let best = await search(position.fen, depth: Engine.careful, count: count)
        if let played = best.first(where: { $0.move == move }) { return (best, played) }
        guard let played = await search(position.fen, only: move, depth: Engine.careful).first else { return nil }
        return (best, played)
    }

    /// Compares a move with the best one. A quick search overrates space and center control, so moves that
    /// look bad are searched again more carefully before they count as mistakes. `doubt` is the cost from which
    /// that happens.
    func judge(_ move: Move, in position: Position, doubt: Double = Mistake.threshold) async -> Verdict? {
        if let verdict = await judgeInCloud(move, in: position) { return verdict }
        guard let verdict = await compare(move, in: position, depth: Engine.quick) else { return nil }
        guard verdict.cost >= doubt else { return verdict }
        return await compare(move, in: position, depth: Engine.careful)
    }

    /// Nil unless Lichess knows both the position and what the move leads to: its scores and those of the engine
    /// on the phone are on different scales, so one can't be compared with the other.
    private func judgeInCloud(_ move: Move, in position: Position) async -> Verdict? {
        guard let best = await Lichess.shared.evaluate(position, count: 1)?.first else { return nil }
        if best.move == move { return Verdict(best: move, bestScore: best.score, playedScore: best.score, isCareful: true) }
        guard let reply = await Lichess.shared.evaluate(position.after(move), count: 1)?.first else { return nil }
        return Verdict(best: best.move, bestScore: best.score, playedScore: -reply.score, isCareful: true)
    }

    private func compare(_ move: Move, in position: Position, depth: Int32) async -> Verdict? {
        let isCareful = depth == Engine.careful
        guard let best = await search(position.fen, depth: depth).first else { return nil }
        if best.move == move { return Verdict(best: move, bestScore: best.score, playedScore: best.score, isCareful: isCareful) }
        guard let played = await search(position.fen, only: move, depth: depth).first else { return nil }
        return Verdict(best: best.move, bestScore: best.score, playedScore: played.score, isCareful: isCareful)
    }
}
