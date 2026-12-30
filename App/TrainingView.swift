import SwiftUI

/// Plays the lines of an opening from move 1, in the order given, until each was played to its end without a miss.
/// On the way it stops where the player's games went wrong and where they have no answer yet. A line ends with its plan.
@MainActor @Observable
final class TrainingSession: Identifiable {
    enum Phase: Equatable {
        case playing
        case asking
        /// Looking for the answer to a move that has none.
        case searching
        /// Played where the repertoire has nothing, so the engine has a look at it.
        case checking(Move)
        /// The answer was wrong; the right move is shown and has to be played.
        case correcting(Move)
        /// Something the player's games got wrong is answered, and explained.
        case learned(Puzzle, answer: Move, isKept: Bool)
        /// A line was played to its end.
        case ending
        case planning(own: Strategy, theirs: Strategy?)
        case finished
    }

    let side: Side
    let lines: [OpeningLine]
    /// How many lines are done.
    private(set) var finished = 0
    private(set) var phase = Phase.playing
    private(set) var path: [Move] = []
    private(set) var note: String?
    /// What went wrong in the player's games in the position that is asked.
    private(set) var puzzle: Puzzle?
    /// Why the last answer was wrong, once the engine knows.
    private(set) var reason: String?
    /// The square of the piece to move, once the player asked for help.
    private(set) var hint: Square?
    private(set) var right = 0
    private(set) var wrong = 0

    private let model: AppModel
    private var queue: [OpeningLine]
    private var line: OpeningLine?
    private var isClean = true
    /// Right answers per move in this session. Moves that many lines share are played automatically after two.
    private var answered: [String: Int] = [:]
    /// Positions with a problem that were answered right.
    private var solved = Set<UInt64>()
    private static let repeats = 2
    /// How many lines come before one that went wrong is played again.
    private static let pause = 2
    @ObservationIgnored private var task: Task<Void, Never>?

    init(model: AppModel, side: Side, lines: [OpeningLine]) {
        self.model = model
        self.side = side
        self.lines = lines
        queue = lines
    }

    var position: Position { path.position }
    var isLast: Bool { queue.isEmpty }
    /// Whether the line goes on from here, rather than ending with a question.
    private var isInLine: Bool { path.count < line?.path.count ?? 0 }
    /// The move to find.
    private var expected: Move? { isInLine ? line?.path[path.count] : puzzle?.best }

    func start() {
        if line == nil, phase == .playing { advance() }
    }

    func stop() {
        task?.cancel()
        model.updatePlans()
    }

    private func run(_ work: @escaping () async -> Void) {
        task?.cancel()
        task = Task { await work() }
    }

    private func answer(_ move: Move, at position: Position) -> RepertoireMove? {
        model.repertoire(side).answers(at: position.key).first { $0.move == move }
    }

    private func isAsked(_ item: RepertoireMove) -> Bool { answered[item.id, default: 0] < TrainingSession.repeats }

    /// Whether there is nothing left to ask in a line.
    private func isDone(_ line: OpeningLine) -> Bool {
        line.puzzles.keys.allSatisfy(solved.contains) && (!line.isOpen || solved.contains(line.path.position.key))
            && !model.repertoire(side).answers(in: line.path).contains(where: isAsked)
    }

    /// Plays moves by itself up to the next question, and starts the next line where there is none.
    private func advance() {
        phase = .playing
        puzzle = nil
        if line == nil {
            while let next = queue.first, isDone(next) {
                queue.removeFirst()
                finished += 1
            }
            guard !queue.isEmpty else {
                phase = .finished
                return
            }
            line = queue.removeFirst()
            path = []
            isClean = true
        }
        guard let line else { return }
        run { [self] in
            while true {
                let position = position
                let problem = solved.contains(position.key) ? nil : line.puzzles[position.key]
                guard path.count < line.path.count else {
                    puzzle = problem
                    if !line.isOpen { end() } else if problem != nil { phase = .asking } else { search() }
                    return
                }
                let next = line.path[path.count]
                if let item = answer(next, at: position), problem != nil || isAsked(item) {
                    puzzle = problem
                    phase = .asking
                    return
                }
                try? await Task.sleep(for: .milliseconds(450))
                if Task.isCancelled { return }
                path.append(next)
                note = nil
            }
        }
    }

    private func search() {
        phase = .searching
        let path = path, games = line?.games ?? 0
        run { [self] in
            let best = await model.suggest(for: path.position).first?.move
            if Task.isCancelled { return }
            guard let best else { return leave() }
            puzzle = Puzzle(side: side, path: path, best: best, mistake: nil, games: games)
            phase = .asking
        }
    }

    func showHint() {
        if phase == .asking { hint = expected?.from }
    }

    func play(_ move: Move) {
        let position = position
        switch phase {
        case .correcting(let correction):
            if move == correction { accept(move) }
        case .asking:
            guard let expected else { return }
            guard isInLine else {
                if move == expected { succeed(move, position) } else { check(move) }
                return
            }
            guard let item = answer(move, at: position) else {
                miss(move, expected, position)
                return
            }
            if move != expected {
                if hint == nil { model.review(move, at: position, side: side, correct: true) }
                note = "\(position.san(move)) is in your repertoire too. Now play your other move."
                return
            }
            answered[item.id, default: 0] += 1
            succeed(move, position)
        default:
            return
        }
    }

    /// Any good move is an answer where there is none yet.
    private func check(_ move: Move) {
        phase = .checking(move)
        let position = position, path = path
        run { [self] in
            // The player's usual mistake never is, even where the engine has little against it.
            var isGood = move != puzzle?.mistake
            if isGood { isGood = await model.check(move, after: path).slip == nil }
            if Task.isCancelled { return }
            if isGood { succeed(move, position) } else if let expected { miss(move, expected, position) }
        }
    }

    /// With a hint it doesn't count as known.
    private func succeed(_ move: Move, _ position: Position) {
        if hint == nil {
            if isInLine { model.review(move, at: position, side: side, correct: true) }
            if let puzzle { model.reviewPuzzle(puzzle, correct: true) }
            solved.insert(position.key)
            right += 1
        } else {
            isClean = false
        }
        accept(move)
    }

    private func accept(_ move: Move) {
        // What was missing goes into the repertoire, so that it is a line like the others from now on.
        let isKept = !isInLine && puzzle.map { model.keep(move, for: $0) } == true
        note = nil
        reason = nil
        hint = nil
        path.append(move)
        if let puzzle {
            task?.cancel()
            phase = .learned(puzzle, answer: move, isKept: isKept)
        } else {
            advance()
        }
    }

    private func miss(_ move: Move, _ expected: Move, _ position: Position) {
        let isInLine = isInLine
        if isInLine { model.review(expected, at: position, side: side, correct: false) }
        if let puzzle { model.reviewPuzzle(puzzle, correct: false) }
        wrong += 1
        isClean = false
        hint = nil
        let name = position.san(move), right = position.san(expected), moves = line?.path ?? []
        // The right move at the wrong time is a matter of move order.
        let comesLater = stride(from: path.count + 2, to: moves.count, by: 2).contains { moves[$0] == move }
        note = comesLater ? "\(name) comes later. First play \(right)."
            : isInLine ? "\(name) isn't your move here. Play \(right)." : "\(name) isn't it. Play \(right)."
        phase = .correcting(expected)
        run { [self] in
            if isInLine, await model.cost(of: move, in: position) < Puzzle.tolerance {
                if !Task.isCancelled { reason = "\(name) is playable, but it isn't the line you chose." }
                return
            }
            let better = await model.follow(expected, in: position)
            let played = await model.follow(move, in: position)
            if !Task.isCancelled { reason = Explanation(played: played, better: better).problem }
        }
    }

    private func end() {
        phase = .ending
        // The plan is the reward for a line without a miss. A line that joins another has no end of its own.
        let isEnd = isClean && model.repertoire(side).moves(at: position.key).isEmpty
        let position = position
        run { [self] in
            let own = isEnd ? await model.strategy(in: position, for: side) : nil
            if let own {
                let theirs = await model.strategy(in: position, for: side.other)
                if !Task.isCancelled { phase = .planning(own: own, theirs: theirs) }
            } else {
                try? await Task.sleep(for: .milliseconds(900))
                if !Task.isCancelled { leave() }
            }
        }
    }

    /// Goes on after something to read.
    func goOn() {
        switch phase {
        case .learned(_, _, let isKept):
            if path.count > line?.path.count ?? 0 {
                if isKept { model.extend(path, side) }
                leave()
            } else {
                advance()
            }
        case .planning: leave()
        default: return
        }
    }

    /// Goes to the next line. One with a miss comes back soon.
    private func leave() {
        guard let line else { return }
        if isClean { finished += 1 } else { queue.insert(line, at: min(TrainingSession.pause, queue.count)) }
        self.line = nil
        advance()
    }
}

struct TrainingView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(AppModel.self) private var model
    @State var session: TrainingSession
    @State private var showsTheirs = false

    var body: some View {
        let count = session.lines.count
        NavigationStack {
            Group {
                if session.phase != .finished {
                    drill
                } else if count > 1 {
                    let missed = session.wrong > 0 ? ", \(counted(session.wrong, "move")) missed" : " without a miss"
                    DoneView(text: "\(count) lines played\(missed).") { dismiss() }
                } else {
                    // After a single line there is nothing to sum up.
                    Color.clear.onAppear { dismiss() }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .night()
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if count > 1 {
                    ToolbarItem(placement: .principal) {
                        ProgressTrack(done: session.finished, total: count)
                            .frame(width: 170)
                            .accessibilityLabel("\(session.finished) of \(count) lines")
                    }
                }
                ToolbarItem(placement: .topBarLeading) { Button("Close", systemImage: "xmark") { dismiss() } }
            }
        }
        .tint(.brand)
        .onAppear { session.start() }
        .onDisappear { session.stop() }
        .onChange(of: session.finished) { showsTheirs = false }
        .sensoryFeedback(.success, trigger: session.right)
        .sensoryFeedback(.error, trigger: session.wrong)
    }

    private var drill: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                Text(model.book.name(of: session.path)?.name ?? "Starting position").font(.headline).lineLimit(1).padding(.horizontal)
                MoveStrip(moves: session.path, ply: session.path.count)
            }
            BoardView(
                position: session.position, side: session.side, lastMove: session.path.last, arrows: arrows, routes: routes, hint: session.hint,
                good: session.right, bad: session.wrong, onMove: canMove ? { session.play($0) } : nil)
                .padding(.horizontal, 8)
                .frame(maxWidth: .infinity)
                .layoutPriority(1)
            below
            Spacer(minLength: 0)
            switch session.phase {
            case .learned: PractiseButton(title: "Go on") { session.goOn() }
            case .planning:
                PractiseButton(title: !session.isLast ? "Next line" : session.lines.count == 1 ? "Done" : "Finish") { session.goOn() }
            default: EmptyView()
            }
        }
        .padding(.top, 8)
    }

    @ViewBuilder
    private var below: some View {
        switch session.phase {
        case .planning(let own, let theirs):
            StrategyPanel(own: own, theirs: theirs, position: session.position, showsTheirs: $showsTheirs)
        case .learned(let puzzle, let answer, let isKept):
            let name = puzzle.position.san(answer)
            Text(isKept ? "\(name) is now in your lines" : "\(name) is right").font(.title3.weight(.medium)).padding(.horizontal)
            ReasonsView(puzzle: puzzle, answer: answer).id(puzzle.id)
        case .checking(let move): waiting("Checking \(session.position.san(move))")
        case .searching: waiting("Looking for your answer")
        case .ending: Text("End of the line").font(.title3.weight(.medium)).padding(.horizontal)
        case .playing, .asking, .correcting, .finished:
            let prompt = prompt
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(prompt.title).font(.title3.weight(.medium)).foregroundStyle(isCorrecting ? Color.loss : Color.primary)
                    if let text = prompt.text { Text(text).foregroundStyle(.secondary) }
                }
                .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
                if session.phase == .asking {
                    Button("Hint", systemImage: "lightbulb") { session.showHint() }
                        .quiet()
                        .disabled(session.hint != nil)
                }
            }
            .frame(minHeight: 44)
            .padding(.horizontal)
            if let reason = session.reason {
                Text(reason).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true).padding(.horizontal)
            }
        }
    }

    private func waiting(_ text: String) -> some View {
        HStack(spacing: 10) {
            ProgressView()
            Text(text).foregroundStyle(.secondary)
        }
        .frame(minHeight: 44)
        .padding(.horizontal)
    }

    private var isCorrecting: Bool { if case .correcting = session.phase { true } else { false } }
    private var canMove: Bool { session.phase == .asking || isCorrecting }

    private var arrows: [Arrow] {
        if case .correcting(let move) = session.phase { return [Arrow(move: move, color: .better)] }
        guard session.phase == .asking, let puzzle = session.puzzle, !puzzle.isChance, let mistake = puzzle.mistake else { return [] }
        return [Arrow(move: mistake, color: .wrong)]
    }

    private var routes: [RouteArrow] {
        guard case .planning(let own, let theirs) = session.phase else { return [] }
        return (showsTheirs ? theirs ?? own : own).arrows(for: session.side)
    }

    private var prompt: (title: String, text: String?) {
        if let note = session.note { return (note, nil) }
        guard session.phase == .asking else { return (" ", nil) }
        guard let puzzle = session.puzzle else { return ("Your move", nil) }
        // What went wrong here in the player's games.
        let last = puzzle.path.last.map { Array(puzzle.path.dropLast()).position.san($0) } ?? ""
        if puzzle.isChance { return ("\(last) was a mistake", "You let it go before. How do you punish it?") }
        guard let mistake = puzzle.mistake else {
            return ("\(puzzle.side.other.name) played \(last)", "You have no answer yet. What do you play?")
        }
        let wrong = puzzle.position.san(mistake)
        if puzzle.games > 1 { return ("You usually play \(wrong) here", "It happened in \(puzzle.games) games. What is better?") }
        return ("You played \(wrong) here", "What is better?")
    }
}
