import Foundation
import Observation

/// What can be open under the board. The plan is about where the pieces belong, the engine about the move just played.
enum Helper: String, CaseIterable { case plan = "Plan", engine = "Engine" }

/// "6 times"
func times(_ n: Int) -> String { n == 1 ? "once" : n == 2 ? "twice" : "\(n) times" }

/// One game on the board. It runs to a position, the player moves, and the board answers: a good move gets a reply, a
/// costly one is punished and taken back. After `goal` good moves it is over.
@MainActor @Observable
final class Round {
    enum Phase {
        /// The moves up to the position play themselves.
        case running
        /// The player is to move.
        case asking
        case thinking
        /// What a costly move ran into is on the board.
        case punishing
        /// A line of the engine plays itself.
        case previewing
        case ended
    }

    /// Moves the engine compares, best first, and the one that was `played`.
    struct Comparison {
        let path: [Move]
        let moves: [ScoredMove]
        let played: Move?
        var isBad = false

        func isWrong(_ item: ScoredMove) -> Bool {
            isBad || Verdict.winChance(moves[0].score) - Verdict.winChance(item.score) >= Verdict.costly
        }
    }

    /// The game is over after this many good moves.
    static let goal = 8

    private(set) var moment: Moment?
    /// Set while only one branch is trained.
    private(set) var branch: Branch?
    /// Picked from the list of games.
    private(set) var isVisit = false
    private(set) var phase = Phase.running
    var side: Side { moment?.side ?? .white }
    /// The moves on the board. While something is shown there, the game itself is in `path`.
    private(set) var shown: [Move] = []
    private(set) var text = ""
    /// White's winning chance in percent.
    private(set) var whiteChance = 50.0
    /// How many good moves the player has found, and how many costly ones.
    private(set) var good = 0
    private(set) var bad = 0
    /// The second step of the hint shows the move.
    private(set) var hintStep = 0
    private(set) var hint: Move?
    private(set) var comparison: Comparison?
    /// Nil while it is being worked out.
    private(set) var plan: [Idea]?

    @ObservationIgnored private(set) var path: [Move] = []
    /// Whether the position it started from was missed.
    @ObservationIgnored private(set) var isMissed = false
    /// Later positions in which the player went wrong.
    @ObservationIgnored private(set) var slips: [Moment] = []
    var isTouched: Bool { isMissed || good > 0 }

    @ObservationIgnored private unowned let model: AppModel
    @ObservationIgnored private var startPly = 0
    @ObservationIgnored private var tries = 0
    @ObservationIgnored private var threat: Threat?
    @ObservationIgnored private var job: Task<Void, Never>?
    @ObservationIgnored private var helperJob: Task<Void, Never>?
    @ObservationIgnored private var hintJob: Task<Void, Never>?
    /// Set by a touch on the board while it shows something.
    @ObservationIgnored private var isHurried = false

    init(model: AppModel) { self.model = model }

    /// Empties the board, to go on with `branch` or with everything.
    func clear(_ branch: Branch?) {
        self.branch = branch
        moment = nil
        isVisit = false
    }

    func start(_ moment: Moment, isVisit: Bool = false) {
        helperJob?.cancel()
        forgetHint()
        self.moment = moment
        self.isVisit = isVisit
        phase = .running
        put([])
        text = ""
        whiteChance = 50
        good = 0
        bad = 0
        comparison = nil
        plan = nil
        isMissed = false
        slips = []
        threat = nil
        isHurried = false
        run { try await self.approach(moment) }
    }

    /// Everything on the board happens in one task, and a new one ends the one before.
    private func run(_ work: @escaping @MainActor () async throws -> Void) {
        job?.cancel()
        job = Task { try? await work() }
    }

    /// An answer that comes after its task has ended changes nothing.
    private func wait<Value: Sendable>(_ question: @MainActor () async -> Value) async throws -> Value {
        let answer = await question()
        try Task.checkCancellation()
        return answer
    }

    /// Waits, unless the player touches the board.
    private func pause(_ milliseconds: Int) async throws {
        let end = ContinuousClock.now + .milliseconds(milliseconds)
        while ContinuousClock.now < end, !isHurried {
            try await Task.sleep(for: min(.milliseconds(30), end - .now))
        }
    }

    /// Goes on at once while the board shows something.
    func touch() {
        if phase == .running || phase == .punishing || phase == .previewing { isHurried = true }
    }

    private func put(_ path: [Move]) {
        self.path = path
        shown = path
    }

    private func approach(_ moment: Moment) async throws {
        var line = moment.path
        // A game that ended in the opening is taken up before its end.
        while !line.isEmpty, line.position.legalMoves().isEmpty { line.removeLast(min(2, line.count)) }
        for (i, move) in line.enumerated() {
            try await pause(i == 0 ? 200 : i == line.count - 1 ? 260 : 95)
            put(path + [move])
        }
        if path.position.turn != side {
            try await pause(300)
            guard let reply = try await wait({ await self.model.reply(after: self.path, side: self.side) }) else { return try await end() }
            put(path + [reply])
        }
        startPly = path.count
        text = opening(moment)
        try await ask()
    }

    private static let day: DateFormatter = {
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_GB")
        format.dateFormat = "d MMMM"
        return format
    }()

    private func opening(_ moment: Moment) -> String {
        let position = path.position
        let last = path.last.map { "\(position.turn.other.name) plays \(Array(path.dropLast()).position.san($0)). " } ?? ""
        switch moment.reason {
        case .mistake:
            let played = moment.move.map(position.pretty) ?? ""
            if moment.games > 1 { return "You played \(played) here in \(moment.games) games. What’s better?" }
            let end = moment.outcome == .win ? "a win" : moment.outcome == .draw ? "a draw" : "a loss"
            return "\(Round.day.string(from: moment.date)), \(end). You played \(played) here. What’s better?"
        case .frequent: return "\(last)You’ve had this \(times(moment.games)) and won \(Int((moment.won * 100).rounded()))%."
        case .slip: return "You slipped here before. \(last)Your move."
        case .picked: return "\(last)Your move."
        }
    }

    // MARK: The player's move

    private func ask() async throws {
        phase = .asking
        tries = 0
        forgetHint()
        let position = path.position
        updateHelper()
        // Asked for now, so that the answer to the player's move comes quickly.
        if let best = try await wait({ await self.model.suggest(for: position) }).first { show(best.score, in: position) }
        // It isn't pointed out before the player has moved, because seeing it is their job.
        threat = try await wait { await self.model.threat(in: position) }
    }

    private func forgetHint() {
        hintJob?.cancel()
        hintJob = nil
        hintStep = 0
        hint = nil
    }

    /// `score` is for the side to move.
    private func show(_ score: Int, in position: Position) {
        whiteChance = Verdict.winChance(position.turn == .white ? score : -score)
    }

    func play(_ move: Move) {
        guard phase == .asking else { return }
        hintJob?.cancel()
        let before = path
        put(before + [move])
        phase = .thinking
        updateHelper()
        run { try await self.judge(move, before) }
    }

    private func judge(_ move: Move, _ before: [Move]) async throws {
        let position = before.position, danger = threat
        threat = nil
        let after = position.after(move)
        let best = try await wait { await self.model.suggest(for: position) }
        let verdict = try await wait { await self.model.verdict(on: move, in: position) }
        guard let verdict, !best.isEmpty else {
            put(before)
            text = "The engine didn’t answer. Play the move again."
            phase = .asking
            updateHelper()
            return
        }
        let reply = try await wait { await self.model.suggest(for: after) }.first
        let played = best.first { $0.move == move } ?? ScoredMove(move: move, score: verdict.playedScore, line: [move] + (reply?.line ?? []))
        if verdict.best == move || verdict.cost < Verdict.costly {
            try await accept(played, before, best, reply, danger)
        } else {
            try await punish(played, before, verdict, reply, danger)
        }
    }

    private func accept(_ played: ScoredMove, _ before: [Move], _ best: [ScoredMove], _ reply: ScoredMove?, _ danger: Threat?) async throws {
        let position = before.position, after = path.position
        good += 1
        var rows = Array(best.prefix(3))
        if !rows.contains(where: { $0.move == played.move }) {
            if rows.count == 3 { rows.removeLast() }
            rows.append(played)
        }
        comparison = Comparison(path: before, moves: rows, played: played.move)
        updateHelper()
        if let reply { show(reply.score, in: after) } else { show(-played.score, in: after) }
        var said = ""
        if before.count == startPly, let old = moment?.move, old != played.move, position.isLegal(old) {
            let worse = position.after(old)
            if let answer = try await wait({ await self.model.suggest(for: worse) }).first {
                said = "Better. \(position.pretty(old)) ran into \(worse.pretty(answer.move))."
            }
        }
        if said.isEmpty {
            let own = try await wait { await self.model.threat(in: after) }
            said = Comments.right(position, played, previous: before.last, threat: danger, reply: reply, own: own)
        }
        if !said.isEmpty { text = said }
        if reply == nil { return try await end() }
        try await Task.sleep(for: .milliseconds(said.isEmpty ? 450 : 900))
        guard let answer = try await wait({ await self.model.reply(after: self.path, side: self.side) }) else { return try await end() }
        let spoken = "\(after.turn.name) plays \(after.san(answer))."
        put(path + [answer])
        if good >= Round.goal || path.position.legalMoves().isEmpty { return try await end() }
        text = said.isEmpty ? spoken : "\(said) \(spoken)"
        try await ask()
    }

    private func punish(_ played: ScoredMove, _ before: [Move], _ verdict: Verdict, _ reply: ScoredMove?, _ danger: Threat?) async throws {
        let position = before.position
        miss(before)
        tries += 1
        comparison = Comparison(path: before, moves: [played], played: played.move, isBad: true)
        updateHelper()
        if let reply { show(reply.score, in: path.position) }
        let said = Comments.wrong(position, played.move, reply: reply, threat: danger)
        phase = .punishing
        isHurried = false
        if let reply {
            try await pause(560)
            shown = path + [reply.move]
        }
        text = said
        bad += 1
        isHurried = false
        try await pause(3400)
        put(before)
        show(verdict.bestScore, in: position)
        phase = .asking
        // After two tries the piece is marked, so that nobody gets stuck.
        if tries > 1, hintStep == 0 {
            hint = verdict.best
            hintStep = 1
        }
        updateHelper()
        threat = try await wait { await self.model.threat(in: position) }
    }

    /// A miss belongs to the position it happened in, not to the game it came from.
    private func miss(_ path: [Move]) {
        if path.count <= startPly {
            isMissed = true
            return
        }
        let slip = Moment(side: side, path: path, reason: .slip)
        if !slips.contains(where: { $0.id == slip.id }) { slips.append(slip) }
    }

    private func end() async throws {
        phase = .ended
        forgetHint()
        let position = path.position
        updateHelper()
        let isOver = position.legalMoves().isEmpty
        let score = try await wait { await self.model.suggest(for: position) }.first?.score
        if let score { show(score, in: position) }
        let own = (score ?? 0) * (position.turn == side ? 1 : -1)
        let result = if isOver, position.isCheck {
            position.turn == side ? "Checkmate. You lost this one." : "Checkmate. You won."
        } else if isOver {
            "A draw."
        } else if own > 250 {
            "You came out winning."
        } else if own > 70 {
            "You came out better."
        } else if own < -250 {
            "You came out losing."
        } else if own < -70 {
            "You came out a bit worse."
        } else {
            "You came out level."
        }
        text = isMissed || !slips.isEmpty ? "\(result) What you missed comes back later." : result
    }

    // MARK: Helpers

    var canHint: Bool { phase == .asking && hintStep < 2 }

    /// First the piece, then the move.
    func help() {
        guard canHint, hintJob == nil else { return }
        let position = path.position
        hintJob = Task {
            let move = await model.suggest(for: position).first?.move
            if Task.isCancelled { return }
            hintJob = nil
            guard let move, phase == .asking else { return }
            hint = move
            hintStep += 1
            if hintStep == 2 { miss(path) }
        }
    }

    func toggle(_ helper: Helper) {
        model.helper = model.helper == helper ? nil : helper
        updateHelper()
    }

    private func updateHelper() {
        helperJob?.cancel()
        guard phase == .asking || phase == .ended else { return }
        plan = nil
        let path = path, position = path.position, isAsking = phase == .asking
        switch model.helper {
        case .plan:
            helperJob = Task {
                // It must not give away the move that is being asked for.
                var hidden = Set<Move>()
                if isAsking {
                    if let best = await model.suggest(for: position).first { hidden.insert(best.move) }
                    if path.count == startPly, let old = moment?.move { hidden.insert(old) }
                }
                let found = path.count < StrategyBook.firstPly - 1 ? [] : await model.plan(in: position, for: side, hiding: hidden)
                if !Task.isCancelled { plan = found }
            }
        case .engine where !isAsking:
            helperJob = Task {
                let found = await model.suggest(for: position)
                if !Task.isCancelled, !found.isEmpty { comparison = Comparison(path: path, moves: found, played: nil) }
            }
        default: break
        }
    }

    /// What the open helper says when it has nothing to show.
    var note: String? {
        switch model.helper {
        case .plan: plan.map { $0.isEmpty ? "No clear plan yet in this position." : $0.sentence }
        case .engine: comparison == nil ? "Shows how your move compares, once you’ve played it." : nil
        case nil: nil
        }
    }

    /// Plays a line of the engine on the board, and then everything is back where it was.
    func preview(_ line: ScoredMove) {
        guard let from = comparison, phase == .asking || phase == .ended else { return }
        let back = phase, chance = whiteChance
        phase = .previewing
        isHurried = false
        run {
            self.shown = from.path
            self.show(line.score, in: from.path.position)
            for move in line.line.prefix(8) {
                try await self.pause(520)
                if self.isHurried { break }
                self.shown.append(move)
            }
            try await self.pause(1100)
            self.shown = self.path
            self.whiteChance = chance
            self.phase = back
            self.updateHelper()
            if back == .asking, self.threat == nil {
                let position = self.path.position
                self.threat = try await self.wait { await self.model.threat(in: position) }
            }
        }
    }
}
