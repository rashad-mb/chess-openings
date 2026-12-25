import SwiftUI

/// Asks for the best move in positions from the player's own games: given ones until each was right, or answers to
/// frequent moves for as long as the player likes.
@MainActor @Observable
final class PuzzleSession: Identifiable {
    enum Phase: Equatable {
        case asking
        /// The engine is looking at a move that isn't the expected one.
        case checking(Move)
        /// The move is nil when the player asked for the answer. `isKept` when it is now in the repertoire.
        case answered(Move?, isRight: Bool, isKept: Bool)
        case finished
    }

    private(set) var puzzle: Puzzle?
    private(set) var phase = Phase.asking
    private(set) var hint: Square?
    private(set) var right = 0
    private(set) var wrong = 0

    private let model: AppModel
    /// Nil when puzzles go on for as long as the player likes.
    private var queue: [Puzzle]?
    private let side: Side
    private var recent: [String] = []
    /// Whether these are the player's own mistakes, rather than any frequent position.
    let isFixing: Bool
    /// Whether this is a step of a course.
    let isCourse: Bool

    init(model: AppModel, side: Side) {
        self.model = model
        self.side = side
        isFixing = false
        isCourse = false
        next()
    }

    /// Practises every position of a lesson until each was right.
    init(model: AppModel, lesson: Lesson) {
        self.model = model
        side = lesson.side
        isFixing = true
        isCourse = false
        queue = lesson.mistakes.map(Puzzle.init)
        next()
    }

    /// Practises some positions until each was right.
    init(model: AppModel, side: Side, puzzles: [Puzzle], isCourse: Bool = false) {
        self.model = model
        self.side = side
        self.isCourse = isCourse
        isFixing = true
        queue = puzzles
        next()
    }

    func next() {
        hint = nil
        if queue != nil {
            puzzle = queue!.isEmpty ? nil : queue!.removeFirst()
        } else {
            puzzle = (model.puzzles[side] ?? []).next(records: model.puzzleRecords, recent: recent)
        }
        if let puzzle { recent.append(puzzle.id) }
        phase = puzzle == nil ? .finished : .asking
    }

    func showHint() { hint = puzzle?.best.from }

    func showAnswer() {
        if let puzzle, phase == .asking { finish(puzzle, nil, isRight: false) }
    }

    func answer(_ move: Move) {
        guard let puzzle, phase == .asking else { return }
        let position = puzzle.position
        if move == puzzle.best || model.repertoire(side).contains(move, at: position.key) {
            finish(puzzle, move, isRight: true)
            return
        }
        phase = .checking(move)
        Task {
            let cost = await model.cost(of: move, in: position)
            finish(puzzle, move, isRight: move != puzzle.mistake && cost < Puzzle.tolerance)
        }
    }

    private func finish(_ puzzle: Puzzle, _ move: Move?, isRight: Bool) {
        let isKept = isFixing && isRight && move.map { model.keep($0, for: puzzle) } == true
        phase = .answered(move, isRight: isRight, isKept: isKept)
        if isRight { right += 1 } else { wrong += 1 }
        // Solved with a hint, it comes back like a missed one.
        model.reviewPuzzle(puzzle, correct: isRight && hint == nil)
        if !isRight || hint != nil { queue?.append(puzzle) }
    }
}

struct PuzzleView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State var session: PuzzleSession
    /// Called at the end instead of showing a summary.
    var onDone: (() -> Void)?

    var body: some View {
        NavigationStack {
            Group {
                if let puzzle = session.puzzle { page(puzzle).id(puzzle.id) } else if session.isCourse { Color.clear } else { summary }
            }
            .navigationTitle(session.right + session.wrong == 0 ? "Puzzles" : "\(session.right) of \(session.right + session.wrong) right")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if session.isCourse { ToolbarItem(placement: .principal) { StepBar(step: .fix) } }
                ToolbarItem(placement: .topBarLeading) { Button("Close", systemImage: "xmark") { dismiss() } }
            }
        }
        .tint(.brand)
        .onChange(of: session.phase) { if session.phase == .finished { onDone?() } }
        .sensoryFeedback(.success, trigger: session.right)
        .sensoryFeedback(.error, trigger: session.wrong)
    }

    private func page(_ puzzle: Puzzle) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                switch session.phase {
                case .answered(let move, let isRight, let isKept): answer(puzzle, move, isRight, isKept)
                default: question(puzzle)
                }
            }
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            if case .answered = session.phase {
                Button { session.next() } label: { Text("Next").frame(maxWidth: .infinity).padding(.vertical, 6) }
                    .prominent()
                    .padding(.horizontal)
                    .padding(.bottom, 8)
            }
        }
    }

    /// What is asked, above the board.
    private func prompt(_ puzzle: Puzzle) -> (title: String, text: String) {
        guard let last = puzzle.path.last else { return ("Your first move", "What do you play?") }
        let name = Array(puzzle.path.dropLast()).position.san(last)
        if puzzle.isChance { return ("\(name) was a mistake", "How do you punish it?") }
        if session.isFixing, let mistake = puzzle.mistake {
            let wrong = puzzle.position.san(mistake)
            return (puzzle.games > 1 ? "You usually play \(wrong) here" : "You played \(wrong) here", "What is better?")
        }
        let title = "\(puzzle.side.other.name) played \(name)"
        if session.isFixing { return (title, "You have no answer to this yet. What is best?") }
        let games = "\(counted(puzzle.games, "game")) of yours"
        return (title, model.book.name(of: puzzle.path).map { "\($0.name), \(games)" } ?? games)
    }

    @ViewBuilder
    private func question(_ puzzle: Puzzle) -> some View {
        let position = puzzle.position
        let prompt = prompt(puzzle)
        VStack(alignment: .leading, spacing: 4) {
            Text(prompt.title).font(.title2.bold())
            Text(prompt.text).foregroundStyle(.secondary)
        }
        if case .checking(let move) = session.phase {
            BoardView(position: position.after(move), side: puzzle.side, lastMove: move)
            HStack(spacing: 10) {
                ProgressView()
                Text("Checking \(position.san(move))").foregroundStyle(.secondary)
            }
            .frame(minHeight: 44)
        } else {
            let wrong = session.isFixing && !puzzle.isChance ? puzzle.mistake : nil
            BoardView(
                position: position, side: puzzle.side, lastMove: puzzle.path.last,
                arrows: wrong.map { [Arrow(move: $0, color: .loss)] } ?? [], hint: session.hint) { session.answer($0) }
            HStack {
                Text("Your move").font(.title3.weight(.medium))
                Spacer()
                if session.hint == nil {
                    Button("Hint", systemImage: "lightbulb") { session.showHint() }.buttonStyle(.glass)
                } else {
                    Button("Show me", systemImage: "eye") { session.showAnswer() }.buttonStyle(.glass)
                }
            }
            .frame(minHeight: 44)
        }
    }

    @ViewBuilder
    private func answer(_ puzzle: Puzzle, _ move: Move?, _ isRight: Bool, _ isKept: Bool) -> some View {
        let position = puzzle.position
        let best = position.san(puzzle.best)
        VStack(alignment: .leading, spacing: 4) {
            Group {
                if let move {
                    let name = position.san(move)
                    Text(!isRight ? "\(name) isn't it. Play \(best)." : move == puzzle.best ? "\(best) is right" : "\(name) works too. \(best) is the first choice.")
                        .foregroundStyle(isRight ? Color.win : Color.loss)
                } else {
                    Text("Play \(best)")
                }
            }
            .font(.title2.bold())
            if isKept { Text("Now it is in your line.").foregroundStyle(.secondary) }
        }
        // After a right answer, the comparison is with what went wrong in the player's games.
        let isFromGames = isRight || move == nil
        let worse = isFromGames ? puzzle.mistake : move
        CompareView(
            position: position, path: puzzle.path, played: worse == puzzle.best ? nil : worse, better: puzzle.best,
            note: isFromGames ? worse.flatMap { model.playableNote($0, better: puzzle.best, in: position) } : nil)
    }

    private var summary: some View {
        VStack(spacing: 12) {
            Spacer()
            Image(systemName: "checkmark.circle.fill").font(.system(size: 64)).foregroundStyle(.tint)
            Text("Done").font(.largeTitle.bold())
            Text("If it goes wrong in a game again, it comes back to its opening.").foregroundStyle(.secondary).multilineTextAlignment(.center)
            Spacer()
            Button { dismiss() } label: { Text("Finish").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .prominent()
        }
        .padding(28)
    }
}
