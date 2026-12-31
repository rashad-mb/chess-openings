import Foundation
import Synchronization

/// Evaluations from the Lichess cloud where it has the position, otherwise from Stockfish on the phone, one search at a time.
final class Engine: Sendable {
    static let shared = Engine()
    private let queue = DispatchQueue(label: "engine", qos: .userInitiated)
    private static let first: Int32 = 9
    private static let quick: Int32 = 14
    private static let careful: Int32 = 17

    /// Set for work that nobody is waiting for. It runs slower but keeps the phone cool.
    @TaskLocal static var isBackground = false

    /// A long search gives way to all others.
    private struct Turns {
        var waiting = 0
        /// The running search is a long one.
        var isLong = false
        var isStopped = false
    }
    private let turns = Mutex(Turns())

    /// Nil when a long search had to give way.
    private func search(_ fen: String, only: Move? = nil, depth: Int32 = quick, count: Int = 1, isLong: Bool) async -> [ScoredMove]? {
        let isBackground = Engine.isBackground
        turns.withLock {
            if !isLong { $0.waiting += 1 }
            if $0.isLong {
                $0.isStopped = true
                engine_set_stop(1)
            }
        }
        return await withCheckedContinuation { done in
            queue.async { [self] in
                let isNext = turns.withLock { turns in
                    if !isLong { turns.waiting -= 1 } else if turns.waiting > 0 { return false }
                    turns.isLong = isLong
                    turns.isStopped = false
                    engine_set_stop(0)
                    return true
                }
                guard isNext else { return done.resume(returning: nil) }
                engine_set_background(isBackground ? 1 : 0)
                var lines = [EngineLine](repeating: EngineLine(), count: count)
                let found = engine_analyse(fen, only?.uci, depth, Int32(count), &lines)
                let isCut = turns.withLock { turns in
                    defer { turns.isLong = false }
                    return isLong && turns.isStopped
                }
                if isCut { return done.resume(returning: nil) }
                done.resume(returning: lines.prefix(Int(found)).compactMap { line in
                    let text = withUnsafeBytes(of: line.line) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
                    let moves = text.split(separator: " ").compactMap { Move(uci: String($0)) }
                    return moves.first.map { ScoredMove(move: $0, score: Int(line.centipawns), line: moves) }
                })
            }
        }
    }

    private func search(_ fen: String, only: Move? = nil, depth: Int32 = quick, count: Int = 1) async -> [ScoredMove] {
        await search(fen, only: only, depth: depth, count: count, isLong: false) ?? []
    }

    /// Looks deeper and deeper into a position for as long as the task runs, up to a limit that keeps the phone cool, and
    /// tells what it `found` each time. Every other search comes first. Lichess has looked deeper than a phone can.
    func deepen(_ position: Position, count: Int, found: ([ScoredMove]) async -> Void) async {
        if await Lichess.shared.evaluate(position, count: count) != nil { return }
        for depth in stride(from: Engine.quick + 2, through: 22, by: 2) {
            let start = ContinuousClock.now
            var moves: [ScoredMove]?
            while moves == nil {
                if Task.isCancelled { return }
                moves = await search(position.fen, depth: depth, count: count, isLong: true)
                if moves == nil { try? await Task.sleep(for: .milliseconds(50)) }
            }
            guard let moves, !moves.isEmpty, !Task.isCancelled else { return }
            await found(moves)
            if ContinuousClock.now - start > .seconds(2) { return }
        }
    }

    /// A first impression of a position, to find the moves worth a longer look. Nil where the game is over.
    func glance(_ position: Position) async -> Glance? {
        await search(position.fen, depth: Engine.first).first.map { Glance(score: $0.score, best: $0.move) }
    }

    /// Whether a move is a mistake, and what it allows. Nil where the game is over.
    func look(at move: Move, in position: Position) async -> Look? {
        if let look = await lookInCloud(move, position) { return look }
        guard let best = await search(position.fen, depth: Engine.careful).first?.move else { return nil }
        func score(_ found: [ScoredMove], _ after: Position) -> Int { found.first.map { -$0.score } ?? (after.isCheck ? 10_000 : 0) }
        let after = position.after(move)
        let wrong = await search(after.fen, depth: Engine.careful, count: 3)
        let played = score(wrong, after)
        var right = played
        if best != move {
            let better = position.after(best)
            right = score(await search(better.fen, depth: Engine.careful, count: 3), better)
        }
        return Look(best: best, bestScore: right, playedScore: played, answers: wrong.map { Look.Answer(move: $0.move, score: $0.score) })
    }

    /// Nil unless Lichess knows everything, because its scores can't be compared with those of the engine on the phone.
    private func lookInCloud(_ move: Move, _ position: Position) async -> Look? {
        guard let best = await Lichess.shared.evaluate(position, count: 1)?.first?.move,
              let wrong = await Lichess.shared.evaluate(position.after(move), count: 3) else { return nil }
        var right = wrong
        if best != move {
            guard let better = await Lichess.shared.evaluate(position.after(best), count: 1) else { return nil }
            right = better
        }
        return Look(best: best, bestScore: -right[0].score, playedScore: -wrong[0].score, answers: wrong.map { Look.Answer(move: $0.move, score: $0.score) })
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
