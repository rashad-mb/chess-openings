import SwiftUI

struct TrainView: View {
    @Environment(AppModel.self) private var model
    @State private var session: TrainingSession?

    var body: some View {
        let due = model.dueCount
        let total = Side.allCases.reduce(0) { $0 + model.repertoire($1).count }
        NavigationStack {
            Group {
                if total == 0 {
                    ContentUnavailableView {
                        Label("Nothing to train yet", systemImage: "target")
                    } description: {
                        Text("Add moves to your repertoire first.")
                    } actions: {
                        Button("Go to Repertoire") { model.tab = .repertoire }.buttonStyle(.glassProminent)
                    }
                } else {
                    VStack(spacing: 12) {
                        Spacer()
                        Text("\(due)").font(.system(size: 88, weight: .bold, design: .rounded)).foregroundStyle(due > 0 ? Color.brand : Color.secondary)
                        Text(due == 1 ? "move to review" : "moves to review").font(.title3)
                        Text("\(total) in your repertoire").foregroundStyle(.secondary)
                        Spacer()
                        Button { session = TrainingSession(model: model, everything: due == 0) } label: {
                            Text(due == 0 ? "Practise everything" : "Start").frame(maxWidth: .infinity).padding(.vertical, 6)
                        }
                        .buttonStyle(.glassProminent)
                    }
                    .padding(28)
                }
            }
            .navigationTitle("Train")
            .navigationBarTitleDisplayMode(.inline)
            .fullScreenCover(item: $session) { TrainingView(session: $0) }
        }
    }
}

/// Plays through repertoire lines, asking for the moves that are due.
@MainActor @Observable
final class TrainingSession: Identifiable {
    enum Phase: Equatable {
        case playing
        case asking
        /// The answer was wrong; the right move is shown and has to be played.
        case correcting(Move)
        case finished
    }

    private(set) var side: Side
    private(set) var phase = Phase.playing
    private(set) var path: [Move] = []
    private(set) var note: String?
    private(set) var right = 0
    private(set) var wrong = 0

    private let model: AppModel
    private let everything: Bool
    /// Set to train only this line.
    private let focus: [Move]?
    private var line: [Move] = []
    private var done = Set<String>()
    @ObservationIgnored private var task: Task<Void, Never>?

    init(model: AppModel, everything: Bool) {
        self.model = model
        self.everything = everything
        focus = nil
        side = .white
    }

    init(model: AppModel, side: Side, line: [Move]) {
        self.model = model
        everything = true
        focus = line
        self.side = side
    }

    var position: Position { path.position }

    func start() {
        guard line.isEmpty, phase != .finished else { return }
        nextLine()
    }

    func stop() { task?.cancel() }

    /// Long sessions stop between lines; the rest stays due.
    private static let length = 20

    private func nextLine() {
        if let focus {
            // Repeat the line until every move in it has been right.
            let isOpen = focus.indices.contains { i in item(Array(focus.prefix(i)).position, focus[i]).map(isDue) ?? false }
            if isOpen { begin(focus) } else { phase = .finished }
            return
        }
        if right >= TrainingSession.length {
            phase = .finished
            return
        }
        for candidate in [side, side.other] {
            if let line = model.repertoire(candidate).trainingLine(now: .now, everything: everything, done: done) {
                side = candidate
                begin(line)
                return
            }
        }
        phase = .finished
    }

    private func begin(_ line: [Move]) {
        self.line = line
        path = []
        advance()
    }

    private func item(_ position: Position, _ move: Move) -> RepertoireMove? {
        model.repertoire(side).answers(at: position.key).first { $0.move == move }
    }
    private func isDue(_ item: RepertoireMove) -> Bool {
        model.repertoire(side).isDue(item, now: .now, everything: everything, done: done)
    }

    /// Plays moves by itself up to the next question.
    private func advance() {
        phase = .playing
        task?.cancel()
        task = Task {
            while path.count < line.count {
                let next = line[path.count]
                if let item = item(position, next), isDue(item) {
                    phase = .asking
                    return
                }
                try? await Task.sleep(for: .milliseconds(450))
                if Task.isCancelled { return }
                path.append(next)
                note = nil
            }
            try? await Task.sleep(for: .milliseconds(900))
            if !Task.isCancelled { nextLine() }
        }
    }

    func answer(_ move: Move) {
        let position = position
        let expected = line[path.count]
        switch phase {
        case .correcting(let correction):
            guard move == correction else { return }
            note = nil
        case .asking:
            guard let item = item(position, move) else {
                model.review(expected, at: position, side: side, correct: false)
                wrong += 1
                note = "\(position.san(move)) isn't your move here. Play \(position.san(expected))."
                phase = .correcting(expected)
                return
            }
            // Reviewing early in "practise everything" must not push the next review further away.
            if item.card!.due <= .now { model.review(move, at: position, side: side, correct: true) }
            done.insert(item.id)
            right += 1
            if move != expected {
                note = "\(position.san(move)) is in your repertoire too. Now play your other move."
                return
            }
            note = nil
        case .playing, .finished:
            return
        }
        path.append(move)
        advance()
    }
}

struct TrainingView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(AppModel.self) private var model
    @State var session: TrainingSession

    var body: some View {
        NavigationStack {
            Group {
                if session.phase == .finished { summary } else { board }
            }
            .navigationTitle(session.phase == .finished ? "" : session.side.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Close", systemImage: "xmark") { dismiss() }
                }
            }
        }
        .tint(.brand)
        .onAppear { session.start() }
        .onDisappear { session.stop() }
        .sensoryFeedback(.success, trigger: session.right)
        .sensoryFeedback(.error, trigger: session.wrong)
    }

    private var board: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 2) {
                Text(model.book.name(of: session.path)?.name ?? "Starting position").font(.headline)
                Text(session.path.isEmpty ? " " : session.path.notation).font(.subheadline).foregroundStyle(.secondary).truncationMode(.head)
            }
            .lineLimit(1)
            .padding(.horizontal)
            BoardView(position: session.position, side: session.side, lastMove: session.path.last, arrows: arrows, onMove: canMove ? { session.answer($0) } : nil)
                .padding(.horizontal, 8)
            Text(prompt).font(.title3.weight(.medium)).foregroundStyle(isCorrecting ? Color.loss : Color.primary).padding(.horizontal)
            Spacer()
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

    private var summary: some View {
        VStack(spacing: 12) {
            Spacer()
            Image(systemName: "checkmark.circle.fill").font(.system(size: 64)).foregroundStyle(.tint)
            Text("Done").font(.largeTitle.bold())
            Text(session.wrong == 0 ? "All \(session.right) right first time." : "\(session.right) right, \(session.wrong) missed. The missed ones come back sooner.")
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            if model.dueCount > 0 { Text("\(counted(model.dueCount, "move")) still to review").foregroundStyle(.secondary) }
            Spacer()
            Button { dismiss() } label: { Text("Finish").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .buttonStyle(.glassProminent)
        }
        .padding(28)
    }
}
