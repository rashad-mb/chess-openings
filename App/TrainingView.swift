import SwiftUI

/// Drills repertoire lines from move 1 until each was played to its end without a miss. Lines with unknown moves come first.
@MainActor @Observable
final class TrainingSession: Identifiable {
    enum Phase: Equatable {
        case playing
        case asking
        /// The answer was wrong; the right move is shown and has to be played.
        case correcting(Move)
        case finished
    }

    let side: Side
    let lines: [[Move]]
    private(set) var finished = Set<[Move]>()
    private(set) var phase = Phase.playing
    private(set) var path: [Move] = []
    private(set) var note: String?
    /// Why the last answer was wrong, once the engine knows.
    private(set) var reason: String?
    /// The square of the piece to move, once the player asked for help.
    private(set) var hint: Square?
    private(set) var right = 0
    private(set) var wrong = 0

    private let model: AppModel
    private var line: [Move] = []
    private var isClean = true
    /// Right answers per move in this session. Moves that many lines share are played automatically after two.
    private var answered: [String: Int] = [:]
    private static let repeats = 2
    @ObservationIgnored private var task: Task<Void, Never>?
    @ObservationIgnored private var reasonTask: Task<Void, Never>?

    init(model: AppModel, side: Side, lines: [[Move]]) {
        self.model = model
        self.side = side
        self.lines = lines
    }

    var position: Position { path.position }

    func start() {
        guard line.isEmpty, phase != .finished else { return }
        nextLine()
    }

    func stop() {
        task?.cancel()
        reasonTask?.cancel()
    }

    private func nextLine() {
        let repertoire = model.repertoire(side)
        // Nothing left to ask in these.
        for line in lines where repertoire.answers(in: line).allSatisfy({ answered[$0.id, default: 0] >= TrainingSession.repeats }) {
            finished.insert(line)
        }
        guard let next = repertoire.nextLine(of: lines, finished: finished) else {
            phase = .finished
            return
        }
        line = next
        path = []
        isClean = true
        advance()
    }

    private func answer(_ move: Move, at position: Position) -> RepertoireMove? {
        model.repertoire(side).answers(at: position.key).first { $0.move == move }
    }

    /// Plays moves by itself up to the next question.
    private func advance() {
        phase = .playing
        hint = nil
        reason = nil
        reasonTask?.cancel()
        task?.cancel()
        task = Task {
            while path.count < line.count {
                let next = line[path.count]
                if let item = answer(next, at: position), answered[item.id, default: 0] < TrainingSession.repeats {
                    phase = .asking
                    return
                }
                try? await Task.sleep(for: .milliseconds(450))
                if Task.isCancelled { return }
                path.append(next)
                note = nil
            }
            if isClean { finished.insert(line) }
            try? await Task.sleep(for: .milliseconds(900))
            if !Task.isCancelled { nextLine() }
        }
    }

    func showHint() {
        if phase == .asking { hint = line[path.count].from }
    }

    func play(_ move: Move) {
        guard path.count < line.count else { return }
        let position = position
        let expected = line[path.count]
        switch phase {
        case .correcting(let correction):
            guard move == correction else { return }
            note = nil
        case .asking:
            guard let item = answer(move, at: position) else {
                miss(move, expected, position)
                return
            }
            if hint == nil {
                model.review(move, at: position, side: side, correct: true)
                right += 1
            } else {
                isClean = false
            }
            if move != expected {
                note = "\(position.san(move)) is in your repertoire too. Now play your other move."
                return
            }
            answered[item.id, default: 0] += 1
            note = nil
        case .playing, .finished:
            return
        }
        path.append(move)
        advance()
    }

    private func miss(_ move: Move, _ expected: Move, _ position: Position) {
        model.review(expected, at: position, side: side, correct: false)
        wrong += 1
        isClean = false
        let name = position.san(move), right = position.san(expected)
        // The right move at the wrong time is a matter of move order.
        let comesLater = stride(from: path.count + 2, to: line.count, by: 2).contains { line[$0] == move }
        note = comesLater ? "\(name) comes later. First play \(right)." : "\(name) isn't your move here. Play \(right)."
        phase = .correcting(expected)
        reasonTask = Task {
            let cost = await model.cost(of: move, in: position)
            guard cost >= Puzzle.tolerance else {
                if !Task.isCancelled { reason = "\(name) is playable, but it isn't the line you chose." }
                return
            }
            let better = await model.follow(expected, in: position)
            let played = await model.follow(move, in: position)
            if !Task.isCancelled { reason = Explanation(played: played, better: better).problem }
        }
    }
}

struct TrainingView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(AppModel.self) private var model
    @State var session: TrainingSession
    /// Called once every line was played.
    let onDone: () -> Void

    var body: some View {
        NavigationStack {
            board
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .principal) { StepBar(step: .lines) }
                    ToolbarItem(placement: .topBarLeading) {
                        Button("Close", systemImage: "xmark") { dismiss() }
                    }
                }
        }
        .tint(.brand)
        .onAppear { session.start() }
        .onDisappear { session.stop() }
        .onChange(of: session.phase) { if session.phase == .finished { onDone() } }
        .sensoryFeedback(.success, trigger: session.right)
        .sensoryFeedback(.error, trigger: session.wrong)
    }

    private var board: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                Text(model.book.name(of: session.path)?.name ?? "Starting position").font(.headline).lineLimit(1).padding(.horizontal)
                MoveStrip(moves: session.path, ply: session.path.count)
            }
            BoardView(
                position: session.position, side: session.side, lastMove: session.path.last, arrows: arrows, hint: session.hint,
                onMove: canMove ? { session.play($0) } : nil)
                .padding(.horizontal, 8)
            HStack {
                Text(prompt).font(.title3.weight(.medium)).foregroundStyle(isCorrecting ? Color.loss : Color.primary)
                Spacer()
                if session.phase == .asking {
                    Button("Hint", systemImage: "lightbulb") { session.showHint() }
                        .buttonStyle(.glass)
                        .disabled(session.hint != nil)
                }
            }
            .frame(minHeight: 44)
            .padding(.horizontal)
            if let reason = session.reason { Text(reason).foregroundStyle(.secondary).padding(.horizontal) }
            Spacer()
            VStack(alignment: .leading, spacing: 8) {
                ProgressView(value: Double(session.finished.count), total: Double(max(1, session.lines.count)))
                HStack {
                    Text("\(session.finished.count) of \(counted(session.lines.count, "line"))")
                    Spacer()
                    if session.wrong > 0 { Text("\(session.wrong) missed").foregroundStyle(Color.loss) }
                }
                .font(.subheadline)
                .foregroundStyle(.secondary)
            }
            .padding()
        }
        .padding(.top, 8)
    }

    private var isCorrecting: Bool { if case .correcting = session.phase { true } else { false } }
    private var canMove: Bool { session.phase == .asking || isCorrecting }
    private var arrows: [Arrow] {
        if case .correcting(let move) = session.phase { [Arrow(move: move, color: .win)] } else { [] }
    }
    private var prompt: String {
        session.note ?? (session.phase == .asking ? "Your move" : " ")
    }
}
