import SwiftUI

/// Asks for the best move in positions from the player's own games.
@MainActor @Observable
final class PuzzleSession: Identifiable {
    enum Phase: Equatable {
        case asking
        /// The engine is looking at a move that isn't the expected one.
        case checking(Move)
        case answered(Move, isRight: Bool)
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

    init(model: AppModel, side: Side) {
        self.model = model
        self.side = side
        next()
    }

    /// Practises every position of a lesson until each was right.
    init(model: AppModel, lesson: Lesson) {
        self.model = model
        side = lesson.side
        queue = lesson.mistakes.map(Puzzle.init)
        next()
    }

    /// Practises some positions until each was right.
    init(model: AppModel, side: Side, puzzles: [Puzzle]) {
        self.model = model
        self.side = side
        queue = puzzles
        next()
    }

    func next() {
        hint = nil
        if queue != nil {
            puzzle = queue!.isEmpty ? nil : queue!.removeFirst()
        } else {
            puzzle = model.puzzles(side).next(records: model.puzzleRecords, recent: recent)
        }
        if let puzzle { recent.append(puzzle.id) }
        phase = puzzle == nil ? .finished : .asking
    }

    func showHint() { hint = puzzle?.best.from }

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

    private func finish(_ puzzle: Puzzle, _ move: Move, isRight: Bool) {
        phase = .answered(move, isRight: isRight)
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

    var body: some View {
        NavigationStack {
            Group {
                if let puzzle = session.puzzle { page(puzzle).id(puzzle.id) } else { summary }
            }
            .navigationTitle(session.right + session.wrong == 0 ? "Puzzles" : "\(session.right) of \(session.right + session.wrong) right")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Close", systemImage: "xmark") { dismiss() } }
            }
        }
        .tint(.brand)
        .sensoryFeedback(.success, trigger: session.right)
        .sensoryFeedback(.error, trigger: session.wrong)
    }

    private func page(_ puzzle: Puzzle) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(model.book.name(of: puzzle.path)?.name ?? "Opening").font(.headline)
                    Text(origin(puzzle)).font(.subheadline).foregroundStyle(.secondary)
                }
                switch session.phase {
                case .answered(let move, let isRight): answer(puzzle, move, isRight)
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

    private func origin(_ puzzle: Puzzle) -> String {
        let move = "Move \(puzzle.path.count / 2 + 1)"
        if puzzle.isChance == true { return "\(move), your opponent has just made a mistake" }
        return puzzle.mistake == nil ? "\(move), a typical position from your games" : "\(move), you went wrong here before"
    }

    @ViewBuilder
    private func question(_ puzzle: Puzzle) -> some View {
        let position = puzzle.position
        if case .checking(let move) = session.phase {
            BoardView(position: position.after(move), side: puzzle.side, lastMove: move)
            HStack(spacing: 10) {
                ProgressView()
                Text("Checking \(position.san(move))").foregroundStyle(.secondary)
            }
            .frame(minHeight: 44)
        } else {
            BoardView(position: position, side: puzzle.side, lastMove: puzzle.path.last, hint: session.hint) { session.answer($0) }
            HStack {
                Text("Find the best move for \(puzzle.side.name)").font(.title3.weight(.medium))
                Spacer()
                Button("Hint", systemImage: "lightbulb") { session.showHint() }
                    .buttonStyle(.glass)
                    .disabled(session.hint != nil)
            }
            .frame(minHeight: 44)
        }
    }

    @ViewBuilder
    private func answer(_ puzzle: Puzzle, _ move: Move, _ isRight: Bool) -> some View {
        let position = puzzle.position
        let name = position.san(move), best = position.san(puzzle.best)
        Text(!isRight ? "\(name) isn't it. Play \(best)." : move == puzzle.best ? "\(best) is right" : "\(name) works too. \(best) is the first choice.")
            .font(.title3.bold())
            .foregroundStyle(isRight ? Color.win : Color.loss)
        // After a right answer, the comparison is with what went wrong in the player's games.
        let worse = isRight ? puzzle.mistake : move
        CompareView(
            position: position, path: puzzle.path, played: worse == puzzle.best ? nil : worse, better: puzzle.best,
            note: isRight ? worse.flatMap { model.playableNote($0, better: puzzle.best, in: position) } : nil)
    }

    private var summary: some View {
        VStack(spacing: 12) {
            Spacer()
            Image(systemName: "checkmark.circle.fill").font(.system(size: 64)).foregroundStyle(.tint)
            Text("Done").font(.largeTitle.bold())
            Text("If it goes wrong in a game again, it comes back to Mistakes.").foregroundStyle(.secondary).multilineTextAlignment(.center)
            Spacer()
            Button { dismiss() } label: { Text("Finish").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .prominent()
        }
        .padding(28)
    }
}
