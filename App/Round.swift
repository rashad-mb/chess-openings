import Foundation
import Observation

/// One position on the board. The usual mistake plays itself first, with what it allows and what that costs. Then the
/// player finds `goal` good moves, and a costly one is punished and taken back. The plan ends it.
///
/// Or a lesson: small games from the first move on, with a goal before each new move and later without help. Then the plan, and
/// the player can play on against the engine.
@MainActor @Observable
final class Round {
    enum Phase {
        /// The moves up to the position play themselves.
        case running
        /// The board shows something. A touch goes on.
        case showing
        /// The player is to move.
        case asking
        case thinking
        case ended
    }

    /// The line above the board. `isGood` gives it a color.
    struct Note: Hashable {
        var label = "", value = ""
        var isGood: Bool?

        init(_ label: String = "", _ value: String = "", isGood: Bool? = nil) {
            self.label = label
            self.value = value
            self.isGood = isGood
        }
        init(_ fact: Fact, isGood: Bool) { self.init(fact.label, fact.value, isGood: isGood) }
    }

    /// What the player's mistake allows, and the piece that would have prevented it.
    struct Aim {
        let answer: Move
        let san: String
        let guardian: Move?
        let isThreat: Bool
        let punishment: ScoredMove
        /// The mistake itself, where it takes something protected. Its answer isn't on the board before, so there is nothing to stop.
        let grab: (move: Move, san: String)?
    }

    /// The engine's best moves in the position after `path`. Old ones belong to the position before.
    struct Lines {
        let path: [Move]
        let moves: [ScoredMove]
        var isOld = false
    }

    /// So many good moves show that the player has understood it.
    static let goal = 3
    /// So many moves before the position play themselves.
    private static let runUp = 12
    /// So many engine lines fit above the board.
    static let shownLines = 2
    /// A lesson has no more games than this.
    private static let most = 6
    /// A move that costs so much winning chance is worth a comment.
    private static let slip = 12.0

    private(set) var spot: Spot?
    private(set) var phase = Phase.running
    var side: Side { lesson?.side ?? spot?.side ?? .white }
    /// What the player learns. Nil where the board shows a mistake.
    private(set) var lesson: Lesson?
    /// Any answer may come, instead of the one of a lesson.
    private(set) var isFull = false
    /// The games of the lesson. What is missed without help comes once more.
    private(set) var games: [LessonGame] = []
    private(set) var game = 0
    /// The lesson is over, and the engine is the opponent.
    private(set) var isFree = false
    /// What the player's move does, right after it.
    private(set) var arrows: [Move] = []
    /// Whether the player may go on from an earlier position as well.
    var canBranch: Bool { lesson != nil && (isFree || phase == .ended) }
    /// Whether the player can move in the position on the board.
    var canMove: Bool {
        canBranch ? (phase == .asking || phase == .ended) && shown.count % 2 == side.rawValue : phase == .asking && !isBack
    }
    /// The moves on the board. While something is shown there, or the player looks back, the game itself is in `path`.
    private(set) var shown: [Move] = []
    private(set) var path: [Move] = []
    private(set) var note = Note()
    /// White's winning chance in percent.
    private(set) var whiteChance = 50.0
    /// The answer that must not work, while it is pointed out.
    private(set) var warning: Aim?
    /// How many good moves the player has found, and how many costly ones.
    private(set) var good = 0
    private(set) var bad = 0
    /// First the piece, then the move.
    private(set) var hintStep = 0
    private(set) var hint: Move?
    private(set) var lines: Lines?
    /// Shown when the position is over.
    private(set) var plan: [Idea] = []
    /// Whether the position comes back soon.
    @ObservationIgnored private(set) var isMissed = false
    /// Whether the engine's lines were open while the player had to find the first move.
    @ObservationIgnored private(set) var isAided = false

    /// Whether the player looks at an earlier position.
    var isBack: Bool { (phase == .asking || phase == .ended) && shown.count < path.count }

    @ObservationIgnored private unowned let model: AppModel
    @ObservationIgnored private var aim: Aim?
    @ObservationIgnored private var tries = 0
    @ObservationIgnored private var threat: Threat?
    @ObservationIgnored private var isPlayingLine = false
    /// Set by a touch on the board while it shows something.
    @ObservationIgnored private var isHurried = false
    @ObservationIgnored private var job: Task<Void, Never>?
    @ObservationIgnored private var hintJob: Task<Void, Never>?
    @ObservationIgnored private var linesJob: Task<Void, Never>?

    /// The goal is shown although this game is without help, because the player went wrong.
    @ObservationIgnored private var isHelped = false
    /// The ideas of the plan that the player has carried out.
    @ObservationIgnored private var carriedOut: Set<Move> = []

    init(model: AppModel) { self.model = model }

    func clear() {
        stop()
        spot = nil
        lesson = nil
    }

    private func stop() {
        job?.cancel()
        linesJob?.cancel()
        forgetHint()
    }

    func start(_ spot: Spot) {
        reset()
        self.spot = spot
        run { try await self.play(spot) }
    }

    /// Starts a lesson with its games. `isFull`: a game in which any answer may come.
    func start(_ lesson: Lesson, _ games: [LessonGame], isFull: Bool = false) {
        reset()
        self.lesson = lesson
        self.games = games
        self.isFull = isFull
        run { try await self.begin() }
    }

    private func reset() {
        stop()
        spot = nil
        lesson = nil
        games = []
        game = 0
        isFree = false
        isFull = false
        isHelped = false
        arrows = []
        carriedOut = []
        phase = .running
        path = []
        note = Note()
        whiteChance = 50
        good = 0
        bad = 0
        lines = nil
        plan = []
        warning = nil
        aim = nil
        threat = nil
        isMissed = false
        isAided = false
        isPlayingLine = false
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

    private func rest(_ milliseconds: Int) async throws { try await Task.sleep(for: .milliseconds(milliseconds)) }

    /// Waits, unless the player touches the board.
    private func pause(_ milliseconds: Int) async throws {
        let end = ContinuousClock.now + .milliseconds(milliseconds)
        while ContinuousClock.now < end, !isHurried { try await Task.sleep(for: min(.milliseconds(30), end - .now)) }
    }

    private func play(_ spot: Spot) async throws {
        var line = spot.path
        // A game that ended in the opening is taken up before its end.
        while !line.isEmpty, line.position.legalMoves().isEmpty { line.removeLast(min(2, line.count)) }
        let from = max(0, line.count - Round.runUp)
        isHurried = false
        put(Array(line.prefix(from)))
        for i in from..<line.count {
            try await pause(i == line.count - 1 ? 260 : i == from ? 200 : 95)
            if isHurried { break }
            put(Array(line.prefix(i + 1)))
        }
        put(line)
        if path.position.turn != side {
            try await rest(300)
            guard let reply = try await wait({ await self.model.suggest(for: self.path.position) }).first else { return try await end() }
            put(path + [reply.move])
        }
        if let move = spot.move, path.position.isLegal(move) { try await demonstrate(move, spot) }
        note = task
        try await ask()
    }

    /// Goes on at once while the board shows something, and back to the game from an earlier position.
    func touch() {
        if phase == .running || phase == .showing { isHurried = true }
        if isBack, !canBranch { look(path.count) }
    }

    private func put(_ path: [Move]) {
        self.path = path
        display(path)
    }

    private func display(_ moves: [Move]) {
        shown = moves
        updateLines()
    }

    /// What the player has to do, always on the same line.
    private var task: Note {
        guard let aim else { return Note("Your move") }
        if let grab = aim.grab { return Note("Better than", grab.san) }
        return Note(aim.isThreat ? "Stop" : "Don’t allow", aim.san)
    }

    // MARK: The mistake

    private func aim(_ move: Move, in position: Position, answer: Move?) async -> Aim? {
        let after = position.after(move)
        let replies = await model.suggest(for: after)
        guard let hit = replies.first(where: { $0.move == answer }) ?? replies.first else { return nil }
        let isGrab = position.board[move.to].kind != nil && hit.move.to == move.to
        return Aim(
            answer: hit.move, san: after.san(hit.move), guardian: isGrab ? nil : Comments.lostGuard(position, move, hit.move.to),
            isThreat: await model.isThreat(hit.move, in: position), punishment: hit, grab: isGrab ? (move, position.san(move)) : nil)
    }

    /// What goes wrong, before the player moves: their usual move, what it allows, and what that costs.
    private func demonstrate(_ move: Move, _ spot: Spot) async throws {
        let base = path, position = base.position, san = position.san(move)
        note = spot.games > 1 ? Note("You played \(san) in", "\(spot.games) games") : Note("You played", san)
        phase = .showing
        isHurried = false
        let began = ContinuousClock.now
        // A touch doesn't skip this, because the task needs it.
        let found = try await wait { await self.aim(move, in: position, answer: spot.answer) }
        try await pause(900 - Int((ContinuousClock.now - began) / .milliseconds(1)))
        if let found, !isHurried {
            display(base + [move])
            try await pause(700)
            if !isHurried {
                warning = found
                show(found.punishment.score, in: position.after(move))
                note = found.guardian != nil
                    ? Note("\(position.board[move.from].kind!.name.capitalized) no longer guards", squareName(found.answer.to), isGood: false)
                    : Note("\(san) \(found.isThreat ? "doesn’t stop" : "allows")", found.san, isGood: false)
                try await pause(1700)
            }
            warning = nil
            if !isHurried { try await punish(base, move, found.punishment) }
        }
        aim = found
        warning = found
        display(base)
        if let best = try await wait({ await self.model.suggest(for: position) }).first { show(best.score, in: position) }
    }

    /// Plays the answer to a mistake until its price is on the board, and names it.
    private func punish(_ base: [Move], _ move: Move, _ answer: ScoredMove) async throws {
        let position = base.position
        let count = Comments.plies(position, move, answer.line)
        for i in stride(from: 1, through: count, by: 1) {
            display(base + [move] + answer.line.prefix(i))
            try await pause(i < count ? 700 : 350)
            if isHurried { return }
        }
        note = Note(Comments.wrong(position, move, reply: answer), isGood: false)
        try await pause(2200)
    }

    // MARK: The player's move

    private func ask() async throws {
        phase = .asking
        tries = 0
        forgetHint()
        try await prepare()
    }

    private func prepare() async throws {
        updateLines()
        let position = path.position
        // Asked for now, so that the answer to the player's move comes quickly.
        if let best = try await wait({ await self.model.suggest(for: position) }).first { show(best.score, in: position) }
        // It isn't pointed out before the player has moved, because seeing it is their job.
        threat = lesson == nil || isFree ? try await wait { await self.model.threat(in: position) } : nil
    }

    private func forgetHint() {
        hintJob?.cancel()
        hintJob = nil
        hintStep = 0
        hint = nil
    }

    /// `score` is for the side to move in `position`, which has to be on the board.
    private func show(_ score: Int, in position: Position) {
        if shown.position == position { whiteChance = Verdict.winChance(position.turn == .white ? score : -score) }
    }

    func play(_ move: Move) {
        guard canMove else { return }
        hintJob?.cancel()
        hintJob = nil
        // What came after an earlier position is dropped when the player goes on from there.
        let before = shown
        if isBack { threat = nil }
        if canBranch {
            isFree = true
            plan = []
        }
        phase = .thinking
        warning = nil
        note = Note()
        put(before + [move])
        run {
            if self.isFree {
                try await self.playOn(move, before)
            } else if self.lesson != nil {
                try await self.answer(move, before)
            } else {
                try await self.judge(move, before)
            }
        }
    }

    private func judge(_ move: Move, _ before: [Move]) async throws {
        let position = before.position, danger = threat
        let best = try await wait { await self.model.suggest(for: position) }
        let verdict = try await wait { await self.model.verdict(on: move, in: position) }
        guard let verdict, !best.isEmpty else {
            put(before)
            note = Note("Engine", "No answer, play again")
            phase = .asking
            return
        }
        if verdict.best != move, verdict.cost >= Verdict.costly { return try await reject(move, before, verdict) }
        let reply = try await wait { await self.model.suggest(for: position.after(move)) }.first
        let played = best.first { $0.move == move } ?? ScoredMove(move: move, score: verdict.playedScore, line: [move] + (reply?.line ?? []))
        try await accept(played, before, reply, danger)
    }

    private func accept(_ played: ScoredMove, _ before: [Move], _ reply: ScoredMove?, _ danger: Threat?) async throws {
        let isFirst = good == 0, after = path.position
        good += 1
        show(reply?.score ?? -played.score, in: after)
        if isFirst, let aim {
            note = aim.grab.map { Note("Better than", $0.san, isGood: true) } ?? Note("Avoids", aim.san, isGood: true)
        } else {
            let own = try await wait { await self.model.threat(in: after) }
            note = Note(Comments.right(before.position, played, previous: before.last, threat: danger, reply: reply, own: own), isGood: true)
        }
        guard let reply, good < Round.goal else { return try await end() }
        phase = .showing
        isHurried = false
        try await pause(1300)
        phase = .thinking
        put(path + [reply.move])
        if path.position.legalMoves().isEmpty { return try await end() }
        try await rest(320)
        note = Note("Your move")
        try await ask()
    }

    /// A costly move plays on until its price is on the board, and is taken back.
    private func reject(_ move: Move, _ before: [Move], _ verdict: Verdict) async throws {
        let position = before.position
        isMissed = true
        tries += 1
        bad += 1
        let found = try await wait { await self.aim(move, in: position, answer: self.good == 0 ? self.spot?.answer : nil) }
        phase = .showing
        isHurried = false
        if let found {
            show(found.punishment.score, in: position.after(move))
            try await pause(520)
            if !isHurried { try await punish(before, move, found.punishment) }
        } else {
            note = Note("Position", "A draw", isGood: false)
            try await pause(2200)
        }
        put(before)
        show(verdict.bestScore, in: position)
        if lesson != nil { return try await goalAgain(afterMistake: true) }
        if good == 0, let found {
            // What the first mistake allowed stays the task as long as it is the same.
            if aim?.san != found.san { aim = found }
            warning = aim
        }
        note = good == 0 ? task : Note("Your move")
        phase = .asking
        // After two tries the piece is marked, so that nobody gets stuck.
        if tries > 1, hintStep == 0 {
            hint = verdict.best
            hintStep = 1
        }
        try await prepare()
    }

    // MARK: Lessons

    private var current: LessonGame { games[game] }
    private var opponent: String { side.other.name }

    /// One of the games, from the first move on.
    private func begin() async throws {
        isMissed = false
        isHelped = false
        phase = .thinking
        put([])
        whiteChance = 50
        let isGuided = current.isGuided
        note = isGuided ? Note() : game > 0 && games[game - 1].isGuided ? Note("New game,", "now without help") : Note("New game,", "watch what \(opponent) plays")
        try await rest(isGuided ? 350 : 1250)
        try await goOn()
    }

    /// The opponent's next move of the line, and then the player's turn.
    private func goOn() async throws {
        phase = .thinking
        let line = current.lesson.line
        if path.count < line.count, path.position.turn != side {
            try await rest(current.isGuided ? 420 : 260)
            put(path + [line[path.count]])
            try await rest(300)
        }
        if path.count >= line.count { return try await finish() }
        note = goal
        try await ask()
    }

    /// The goal of the move to come. Without help, and for moves the player knows, it is only their turn.
    private var goal: Note {
        let way = path + [current.lesson.line[path.count]]
        guard isHelped || current.isGuided && !model.learning.knows(way) else { return Note("Your move") }
        return Note("", model.courses.step(way)?.goal ?? "")
    }

    private func answer(_ move: Move, _ before: [Move]) async throws {
        let way = before + [current.lesson.line[before.count]], step = model.courses.step(way)
        if move == way.last {
            let isAlone = hintStep == 0 && !isHelped && !model.showsLines
            let isNew = isHelped || hintStep > 0 || current.isGuided && !model.learning.knows(way)
            if isAlone { model.learn(way) } else if !current.isGuided { isMissed = true }
            isHelped = false
            forgetHint()
            good += 1
            phase = .showing
            isHurried = false
            // Words and arrows come only with what is new.
            if isNew, let step {
                note = Note("", step.reason, isGood: true)
                arrows = step.arrows
                try await pause(2300)
                arrows = []
            } else {
                note = Note("", "Right", isGood: true)
                try await pause(420)
            }
            return try await goOn()
        }
        let position = before.position
        guard let verdict = try await wait({ await self.model.verdict(on: move, in: position) }) else {
            put(before)
            note = Note("Engine", "No answer, play again")
            phase = .asking
            return
        }
        if verdict.best != move, verdict.cost >= Verdict.costly { return try await reject(move, before, verdict) }
        note = Note("", step?.other ?? "Fine too, but this line goes another way")
        phase = .showing
        isHurried = false
        try await pause(1900)
        put(before)
        try await goalAgain(afterMistake: false)
    }

    /// After a move that was taken back, the goal helps, also where the player should know it.
    private func goalAgain(afterMistake: Bool) async throws {
        isHelped = true
        note = goal
        phase = .asking
        if afterMistake, tries > 1, hintStep == 0 {
            hint = current.lesson.line[path.count]
            hintStep = 1
        }
        try await prepare()
    }

    /// The end of one game: the next one follows, or the plan.
    private func finish() async throws {
        guard let lesson else { return }
        let item = current, line = item.lesson.line
        if item.isGuided {
            model.reach(.learned, in: item.lesson)
            note = Note("You have an answer to", Array(line.prefix(item.lesson.ply)).position.pretty(line[item.lesson.ply]), isGood: true)
        } else if isMissed, games.count < Round.most {
            games.append(item)
            note = Note("Once more,", "then it sits")
        } else {
            if !isMissed { model.reach(.known, in: item.lesson) }
            note = Note("", isMissed ? "Well done" : "From memory", isGood: true)
        }
        phase = .showing
        isHurried = false
        try await pause(1400)
        if game < games.count - 1 {
            game += 1
            return try await begin()
        }
        if item.lesson != lesson { put(lesson.line) }
        phase = .ended
        forgetHint()
        updateLines()
        let position = path.position
        plan = lesson.plan.map { Idea(kind: position.board[$0.from].kind ?? .king, route: [$0.from, $0.to]) }
        note = Note("", lesson.planText)
        if let best = try await wait({ await self.model.suggest(for: position) }).first { show(best.score, in: position) }
    }

    /// From the plan on, the engine is the opponent.
    func playOn() {
        guard lesson != nil, phase == .ended, !path.position.legalMoves().isEmpty else { return }
        isFree = true
        plan = []
        note = Note()
        display(path)
        run { try await self.respond() }
    }

    /// A move of the opponent: one of the engine's best three, and seldom a worse one.
    private func respond() async throws {
        phase = .thinking
        let position = path.position
        if position.turn == side { return try await ask() }
        if position.legalMoves().isEmpty { return over() }
        try await rest(400)
        let found = try await wait { await self.model.suggest(for: position) }
        guard let best = found.first else { return over() }
        let weights = found.map { exp(Double($0.score - best.score) / 110) }
        var left = Double.random(in: 0..<1) * weights.reduce(0, +), reply = best
        for (item, weight) in zip(found, weights) {
            reply = item
            left -= weight
            if left <= 0 { break }
        }
        put(path + [reply.move])
        show(-reply.score, in: path.position)
        if path.position.legalMoves().isEmpty { return over() }
        try await rest(320)
        note = Note("Your move")
        // What the opponent leaves behind is named, but not how to take it.
        if Verdict.winChance(best.score) - Verdict.winChance(reply.score) >= Round.slip {
            let now = path.position
            if let take = try await wait({ await self.model.suggest(for: now) }).first, let loose = Comments.loose(now, take.move) {
                note = Note("\(opponent) left the", loose)
            }
        }
        try await ask()
    }

    /// The player's moves against the engine aren't taken back. Comments only name what is certain.
    private func playOn(_ move: Move, _ before: [Move]) async throws {
        let position = before.position, after = position.after(move), danger = threat
        if after.legalMoves().isEmpty { return over() }
        let best = try await wait { await self.model.suggest(for: position) }
        let verdict = try await wait { await self.model.verdict(on: move, in: position) }
        let reply = try await wait { await self.model.suggest(for: after) }.first
        if let verdict, let reply {
            show(reply.score, in: after)
            let isPlanned = lesson?.plan.contains(move) == true && carriedOut.insert(move).inserted
            if verdict.best != move, verdict.cost >= Round.slip {
                bad += 1
                let fact = Comments.wrong(position, move, reply: reply)
                note = Comments.loose(after, reply.move).map { Note("Nothing guards your", $0, isGood: false) }
                    ?? (fact.label == "Position" ? Note("", "There was something stronger", isGood: false) : Note(fact, isGood: false))
            } else {
                let played = best.first { $0.move == move } ?? ScoredMove(move: move, score: verdict.playedScore, line: [move] + reply.line)
                let own = try await wait { await self.model.threat(in: after) }
                let fact = Comments.right(position, played, previous: before.last, threat: danger, reply: reply, own: own)
                good += 1
                if isPlanned {
                    note = Note("As planned,", position.san(move), isGood: true)
                } else if fact.label != "Position", fact.label != "Good move" {
                    note = Note(fact, isGood: true)
                }
            }
            if note != Note() {
                phase = .showing
                isHurried = false
                try await pause(note.isGood == false ? 1700 : 1100)
            }
        }
        try await respond()
    }

    private func over() {
        phase = .ended
        let position = path.position
        note = !position.isCheck ? Note("The game is over,", "a draw")
            : position.turn == side ? Note("Checkmate,", "\(opponent) won", isGood: false) : Note("Checkmate,", "you won", isGood: true)
    }

    private func end() async throws {
        phase = .ended
        warning = nil
        forgetHint()
        if path.position.legalMoves().isEmpty { return }
        updateLines()
        try await rest(900)
        if let aim, good > 0, aim.grab == nil {
            note = Note(aim.san, "no longer works", isGood: true)
            try await rest(1700)
        }
        try await showPlan()
    }

    /// What to do next, by itself.
    private func showPlan() async throws {
        if lesson != nil { return }
        let ideas = plan.isEmpty ? try await wait { await self.model.plan(in: self.path.position, for: self.side) } : plan
        if ideas.isEmpty { return }
        plan = ideas
        note = Note("Your plan")
    }

    // MARK: Helpers

    var canHint: Bool { phase == .asking && hintStep < 2 && !isBack }

    func help() {
        guard canHint, hintJob == nil else { return }
        let position = path.position, taught = lesson != nil && !isFree ? current.lesson.line[path.count] : nil
        hintJob = Task {
            let move = if let taught { taught } else { await model.suggest(for: position).first?.move }
            if Task.isCancelled { return }
            hintJob = nil
            guard let move, phase == .asking else { return }
            hint = move
            hintStep += 1
            if hintStep == 2 { isMissed = true }
        }
    }

    var canGoBack: Bool { (phase == .asking || phase == .ended) && !shown.isEmpty }

    /// One move back or forward. The game waits. Where the player can go on from an earlier position, it is always their turn there.
    func step(_ by: Int) {
        var ply = shown.count + by
        if canBranch { while ply > 0, ply < path.count, ply % 2 != side.rawValue { ply += by } }
        look(ply)
    }

    private func look(_ ply: Int) {
        guard phase == .asking || phase == .ended, (0...path.count).contains(ply) else { return }
        display(Array(path.prefix(ply)))
        let position = shown.position
        Task { if let best = await model.suggest(for: position).first { show(best.score, in: position) } }
    }

    /// Keeps the engine's lines at the position on the board. Call it whenever that or the switch changes.
    func updateLines() {
        if isPlayingLine { return }
        linesJob?.cancel()
        let path = shown, position = path.position
        guard model.showsLines, phase != .running, !position.legalMoves().isEmpty else { return lines = nil }
        if phase == .asking, good == 0, !isBack { isAided = true }
        if lines?.path != path { lines?.isOld = true }
        linesJob = Task {
            @MainActor func put(_ moves: [ScoredMove]) {
                guard !Task.isCancelled, let first = moves.first else { return }
                lines = Lines(path: path, moves: Array(moves.prefix(Round.shownLines)))
                show(first.score, in: position)
            }
            put(await model.suggest(for: position))
            if !Task.isCancelled { await model.deepen(position, found: put) }
        }
    }

    /// Plays a line of the engine on the board, and then everything is back where it was.
    func preview(_ line: ScoredMove) {
        guard let from = lines, !from.isOld, phase == .asking || phase == .ended else { return }
        let back = phase, chance = whiteChance, here = shown
        linesJob?.cancel()
        isPlayingLine = true
        phase = .showing
        isHurried = false
        run {
            for i in 1...min(8, line.line.count) {
                try await self.pause(520)
                if self.isHurried { break }
                self.display(from.path + line.line.prefix(i))
            }
            try await self.pause(1100)
            self.isPlayingLine = false
            self.phase = back
            self.shown = here
            self.whiteChance = chance
            if back == .asking {
                try await self.prepare()
            } else {
                self.updateLines()
                try await self.showPlan()
            }
        }
    }
}
