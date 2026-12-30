import SwiftUI

/// Asks for the best move in positions from the player's own games, and then for the next ones, against an opponent
/// who answers. Goes through given positions until each was right, or through frequent ones for as long as the player likes.
@MainActor @Observable
final class PuzzleSession: Identifiable {
    enum Phase: Equatable {
        case asking
        case checking(Move)
        case wrong(Slip)
        /// The opponent is about to move.
        case replying
        case solved
        case finished
    }

    private(set) var puzzle: Puzzle?
    private(set) var phase = Phase.asking
    private(set) var path: [Move] = []
    /// The evaluation in centipawns for White.
    private(set) var score: Int?
    /// Set while a wrong move is on the board.
    private(set) var player: LinePlayer?
    /// Good moves found in this puzzle.
    private(set) var found = 0
    /// The first good move.
    private(set) var answer: Move?
    /// Whether the answer went into the repertoire.
    private(set) var isKept = false
    /// The move to play, once the player asked for help.
    private(set) var hint: Move?
    private(set) var right = 0
    private(set) var wrong = 0

    private let model: AppModel
    /// Nil when puzzles go on for as long as the player likes.
    private var queue: [Puzzle]?
    private let side: Side
    private var recent: [String] = []
    /// Only the first try at the first move counts.
    private var isCounted = false
    @ObservationIgnored private var task: Task<Void, Never>?
    /// Whether these are the player's own mistakes, rather than any frequent position.
    let isFixing: Bool

    init(model: AppModel, side: Side) {
        self.model = model
        self.side = side
        isFixing = false
        next()
    }

    /// Practises every position of a lesson until each was right.
    init(model: AppModel, lesson: Lesson) {
        self.model = model
        side = lesson.side
        isFixing = true
        queue = lesson.mistakes.map(Puzzle.init)
        next()
    }

    /// Practises some positions until each was right.
    init(model: AppModel, side: Side, puzzles: [Puzzle]) {
        self.model = model
        self.side = side
        isFixing = true
        queue = puzzles
        next()
    }

    var position: Position { path.position }

    func next() {
        if queue != nil {
            puzzle = queue!.isEmpty ? nil : queue!.removeFirst()
        } else {
            puzzle = (model.puzzles[side] ?? []).next(records: model.puzzleRecords, recent: recent)
        }
        path = puzzle?.path ?? []
        score = nil
        found = 0
        answer = nil
        isKept = false
        isCounted = false
        if let puzzle { recent.append(puzzle.id) }
        if puzzle == nil { phase = .finished } else { ask() }
    }

    func stop() { task?.cancel() }

    private func ask() {
        hint = nil
        player = nil
        phase = .asking
        evaluate()
    }

    private func evaluate() {
        let path = path
        task?.cancel()
        task = Task {
            if let found = await model.whiteScore(after: path), !Task.isCancelled { score = found }
        }
    }

    func showHint() {
        if found == 0 {
            hint = puzzle?.best
            return
        }
        let asked = path
        Task {
            let best = await model.suggest(for: asked.position).first?.move
            if path == asked, phase == .asking { hint = best }
        }
    }

    /// Plays the move for the player.
    func showAnswer() {
        guard let hint, phase == .asking else { return }
        count(isRight: false)
        path.append(hint)
        accept(hint)
    }

    func play(_ move: Move) {
        guard let puzzle, phase == .asking else { return }
        let before = path
        path.append(move)
        if (found == 0 && move == puzzle.best) || model.repertoire(side).contains(move, at: before.position.key) {
            count(isRight: true, move)
            accept(move)
            return
        }
        phase = .checking(move)
        task?.cancel()
        task = Task {
            let check = await model.check(move, after: before)
            if Task.isCancelled { return }
            if let own = check.score { score = side == .white ? own : -own }
            var slip = check.slip
            // The player's usual mistake is never the answer, even where the engine has little against it.
            if slip == nil, found == 0, move == puzzle.mistake { slip = await model.slip(move, after: before) }
            if Task.isCancelled { return }
            if let slip {
                count(isRight: false)
                hint = nil
                player = LinePlayer(slip)
                phase = .wrong(slip)
            } else {
                count(isRight: true, move)
                accept(move)
            }
        }
    }

    private func accept(_ move: Move) {
        if found == 0 { answer = move }
        found += 1
        hint = nil
        if found >= Puzzle.moves || position.legalMoves().isEmpty { solve() } else { reply() }
    }

    private func reply() {
        phase = .replying
        let path = path
        task?.cancel()
        task = Task {
            let move = await model.reply(after: path, side: side)
            try? await Task.sleep(for: .milliseconds(500))
            if Task.isCancelled { return }
            if let move { self.path.append(move) }
            if move == nil || position.legalMoves().isEmpty { solve() } else { ask() }
        }
    }

    private func solve() {
        phase = .solved
        evaluate()
    }

    /// Back to the position before the wrong move.
    func tryAgain() {
        guard case .wrong(let slip) = phase else { return }
        path = slip.path
        ask()
    }

    private func count(isRight: Bool, _ move: Move? = nil) {
        guard let puzzle, !isCounted else { return }
        isCounted = true
        if isRight { right += 1 } else { wrong += 1 }
        // Solved with a hint, it comes back like a missed one.
        let isSolved = isRight && hint == nil
        isKept = isFixing && move.map { model.keep($0, for: puzzle) } == true
        model.reviewPuzzle(puzzle, correct: isSolved)
        if !isSolved { queue?.append(puzzle) }
    }
}

struct PuzzleView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State var session: PuzzleSession

    var body: some View {
        NavigationStack {
            Group {
                if let puzzle = session.puzzle { page(puzzle) } else { summary }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .night()
            .navigationTitle(session.right + session.wrong == 0 ? "Puzzles" : "\(session.right) of \(session.right + session.wrong) right")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Close", systemImage: "xmark") { dismiss() } }
            }
        }
        .tint(.brand)
        .onDisappear { session.stop() }
        .sensoryFeedback(.success, trigger: session.found) { $1 > $0 }
        .sensoryFeedback(.error, trigger: session.player == nil) { $0 && !$1 }
    }

    private func page(_ puzzle: Puzzle) -> some View {
        let player = session.player, prompt = prompt(puzzle)
        let isFirst = session.path.count == puzzle.path.count
        let wrong = session.isFixing && !puzzle.isChance && isFirst ? puzzle.mistake : nil
        return VStack(alignment: .leading, spacing: 12) {
            // Always two lines, so that the board stays where it is.
            VStack(alignment: .leading, spacing: 4) {
                Text(prompt.title).font(.title2.bold())
                Text(prompt.text).foregroundStyle(.secondary)
            }
            .lineLimit(1)
            .padding(.horizontal)
            BoardView(
                position: player?.position ?? session.position, side: puzzle.side, lastMove: player?.lastMove ?? session.path.last,
                arrows: wrong.map { [Arrow(move: $0, color: .wrong)] } ?? [], hint: session.hint?.from,
                good: session.found, bad: player == nil ? 0 : 1, onMove: session.phase == .asking ? { session.play($0) } : nil)
                .filling(score: player?.score ?? session.score, side: puzzle.side)
            if let player {
                SlipPanel(player: player, title: "\(player.slip.name) isn't it", color: .loss, note: note(puzzle, player.slip))
                Spacer(minLength: 0)
                bottomButton("Try again") { session.tryAgain() }
            } else if session.phase == .solved, let answer = session.answer {
                ReasonsView(puzzle: puzzle, answer: answer).id(puzzle.id)
                Spacer(minLength: 0)
                bottomButton("Next") { session.next() }
            } else {
                status
                Spacer(minLength: 0)
            }
        }
        .padding(.top, 8)
    }

    private func bottomButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) { Text(title).frame(maxWidth: .infinity).padding(.vertical, 6) }
            .prominent()
            .padding(.horizontal)
            .padding(.bottom, 8)
    }

    /// Said about a wrong move. The repertoire's answer comes first, because the engine may prefer another.
    private func note(_ puzzle: Puzzle, _ slip: Slip) -> String? {
        guard session.found == 0, model.repertoire(puzzle.side).contains(puzzle.best, at: slip.position.key) else { return slip.problem }
        return model.playableNote(slip.move, better: puzzle.best, in: slip.position)
            ?? "Your repertoire has \(slip.position.san(puzzle.best)) here."
    }

    /// What is asked, above the board.
    private func prompt(_ puzzle: Puzzle) -> (title: String, text: String) {
        let opponent = puzzle.side.other.name
        func name(_ path: [Move]) -> String { path.last.map { Array(path.dropLast()).position.san($0) } ?? "" }
        if session.phase == .solved {
            let best = puzzle.position.san(puzzle.best), own = session.answer.map { puzzle.position.san($0) } ?? best
            if session.isKept { return ("Solved", "\(own) is now in your line.") }
            return ("Solved", own == best ? "\(counted(session.found, "good move")) played" : "\(own) works too. \(best) is the first choice.")
        }
        // The opponent's last move stays there while the player's is looked at.
        let asked = session.position.turn == puzzle.side ? session.path : Array(session.path.dropLast())
        if session.found > 0 {
            if session.phase == .replying { return ("\(name(session.path)) is right", "\(opponent) is thinking") }
            return ("\(opponent) played \(name(asked))", "Find the next good move, \(session.found + 1) of \(Puzzle.moves)")
        }
        if asked.isEmpty { return ("Your first move", "What do you play?") }
        if puzzle.isChance { return ("\(name(asked)) was a mistake", "How do you punish it?") }
        if session.isFixing, let mistake = puzzle.mistake {
            let wrong = puzzle.position.san(mistake)
            return (puzzle.games > 1 ? "You usually play \(wrong) here" : "You played \(wrong) here", "What is better?")
        }
        let title = "\(opponent) played \(name(asked))"
        if session.isFixing { return (title, "You have no answer to this yet") }
        let games = "\(counted(puzzle.games, "game")) of yours"
        return (title, model.book.name(of: puzzle.path).map { "\($0.name), \(games)" } ?? games)
    }

    private var status: some View {
        HStack(spacing: 10) {
            switch session.phase {
            case .asking:
                Text("Your move").font(.title3.weight(.medium))
                Spacer()
                if session.hint == nil {
                    Button("Hint", systemImage: "lightbulb") { session.showHint() }.quiet()
                } else {
                    Button("Show me", systemImage: "eye") { session.showAnswer() }.quiet()
                }
            case .checking(let move):
                ProgressView()
                Text("Checking \(Array(session.path.dropLast()).position.san(move))").foregroundStyle(.secondary)
            default:
                Spacer()
            }
        }
        .frame(minHeight: 44)
        .padding(.horizontal)
    }

    private var summary: some View {
        DoneView(text: "If it goes wrong in a game again, it comes back to its opening.") { dismiss() }
    }
}

/// The end of a training or puzzle session.
struct DoneView: View {
    let text: String
    let onClose: () -> Void
    @State private var isShown = false

    var body: some View {
        VStack(spacing: 12) {
            Spacer()
            Image(systemName: "checkmark.circle.fill").font(.system(size: 64)).foregroundStyle(.tint)
                .scaleEffect(isShown ? 1 : 0.3)
                .overlay { Burst(trigger: isShown ? 1 : 0, size: 80) }
            Text("Done").font(.largeTitle.bold())
            Text(text).foregroundStyle(.secondary).multilineTextAlignment(.center)
            Spacer()
            Button(action: onClose) { Text("Finish").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .prominent()
        }
        .padding(28)
        .onAppear { withAnimation(.spring(response: 0.45, dampingFraction: 0.5)) { isShown = true } }
    }
}

/// Why the answer is good, and what is wrong with what the player did in their games.
struct ReasonsView: View {
    @Environment(AppModel.self) private var model
    let puzzle: Puzzle
    let answer: Move
    @State private var text: Explanation?

    private var worse: Move? { puzzle.mistake == answer || puzzle.mistake == puzzle.best ? nil : puzzle.mistake }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let text {
                ReasonRow(icon: "checkmark.circle.fill", color: .win, text: text.solution)
                if let worse {
                    if let note = model.playableNote(worse, better: puzzle.best, in: puzzle.position) {
                        ReasonRow(icon: "info.circle.fill", color: .secondary, text: note)
                    } else {
                        ReasonRow(icon: "xmark.circle.fill", color: .loss, text: text.problem)
                    }
                }
            } else {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("Working out why").foregroundStyle(.secondary)
                }
            }
        }
        .padding(.horizontal)
        .task {
            let better = await model.follow(answer, in: puzzle.position)
            // Without a worse move there is only something good to say.
            var played = better
            if let worse { played = await model.follow(worse, in: puzzle.position) }
            text = Explanation(played: played, better: better)
        }
    }
}
