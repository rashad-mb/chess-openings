import SwiftUI

struct TrainView: View {
    @Environment(AppModel.self) private var model
    @State private var side = Side.white
    @State private var session: TrainingSession?

    var body: some View {
        NavigationStack {
            Group {
                if model.repertoire(side).isEmpty {
                    ContentUnavailableView {
                        Label("No \(side.name) repertoire yet", systemImage: "target")
                    } description: {
                        Text("Add moves to your \(side.name) repertoire first.")
                    } actions: {
                        Button("Go to Repertoire") { model.tab = .repertoire }.prominent()
                    }
                } else {
                    list
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
            .fullScreenCover(item: $session) { TrainingView(session: $0) }
        }
    }

    private var list: some View {
        let openings = model.openings(side)
        return List {
            Section {
                row("All \(side.name) openings", openings.flatMap(\.lines))
            }
            Section("Openings") {
                ForEach(openings) { row($0.name, $0.lines) }
            }
        }
    }

    private func row(_ name: String, _ lines: [[Move]]) -> some View {
        let progress = model.progress(side, lines)
        return Button { session = TrainingSession(model: model, side: side, lines: lines) } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(name).font(.headline).foregroundStyle(Color.primary)
                    ProgressView(value: Double(progress.known), total: Double(max(1, progress.total)))
                    Text("\(progress.known) of \(counted(progress.total, "move")) known").font(.subheadline).foregroundStyle(Color.secondary)
                }
                Image(systemName: "play.fill")
            }
            .padding(.vertical, 4)
        }
    }
}

extension AppModel {
    /// The player's own moves in some lines, and how many of them they got right last time.
    func progress(_ side: Side, _ lines: [[Move]]) -> (known: Int, total: Int) {
        let repertoire = repertoire(side)
        let items = Set(lines.flatMap { repertoire.answers(in: $0) })
        return (items.filter { $0.card!.isKnown }.count, items.count)
    }
}

/// Drills some repertoire lines until every move in them has been right once. Unknown moves come first.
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
    /// How many different moves the lines ask for.
    let total: Int
    private(set) var phase = Phase.playing
    private(set) var path: [Move] = []
    private(set) var note: String?
    /// The square of the piece to move, once the player asked for help.
    private(set) var hint: Square?
    private(set) var right = 0
    private(set) var wrong = 0
    private(set) var done = Set<String>()

    private let model: AppModel
    private let lines: [[Move]]
    private var line: [Move] = []
    @ObservationIgnored private var task: Task<Void, Never>?

    init(model: AppModel, side: Side, lines: [[Move]]) {
        self.model = model
        self.side = side
        self.lines = lines
        total = model.progress(side, lines).total
    }

    var position: Position { path.position }

    func start() {
        guard line.isEmpty, phase != .finished else { return }
        nextLine()
    }

    func stop() { task?.cancel() }

    private func nextLine() {
        guard let next = model.repertoire(side).nextLine(of: lines, done: done) else {
            phase = .finished
            return
        }
        line = next
        path = []
        advance()
    }

    private func answer(_ move: Move, at position: Position) -> RepertoireMove? {
        model.repertoire(side).answers(at: position.key).first { $0.move == move }
    }

    /// Plays moves by itself up to the next question.
    private func advance() {
        phase = .playing
        hint = nil
        task?.cancel()
        task = Task {
            while path.count < line.count {
                let next = line[path.count]
                if let item = answer(next, at: position), !done.contains(item.id) {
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

    func showHint() {
        if phase == .asking { hint = line[path.count].from }
    }

    func play(_ move: Move) {
        let position = position
        let expected = line[path.count]
        switch phase {
        case .correcting(let correction):
            guard move == correction else { return }
            note = nil
        case .asking:
            guard let item = answer(move, at: position) else {
                model.review(expected, at: position, side: side, correct: false)
                wrong += 1
                note = "\(position.san(move)) isn't your move here. Play \(position.san(expected))."
                phase = .correcting(expected)
                return
            }
            // With a hint the move is done for now, but it doesn't count as known.
            if hint == nil {
                model.review(move, at: position, side: side, correct: true)
                right += 1
            }
            done.insert(item.id)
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
            Spacer()
            VStack(alignment: .leading, spacing: 8) {
                ProgressView(value: Double(session.done.count), total: Double(max(1, session.total)))
                HStack {
                    Text("\(session.done.count) of \(counted(session.total, "move"))")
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

    private var summary: some View {
        VStack(spacing: 12) {
            Spacer()
            Image(systemName: "checkmark.circle.fill").font(.system(size: 64)).foregroundStyle(.tint)
            Text("Done").font(.largeTitle.bold())
            Text(session.wrong == 0 ? "You played all \(counted(session.total, "move"))." : "\(counted(session.total, "move")) played, \(session.wrong) missed on the way.")
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Spacer()
            Button { dismiss() } label: { Text("Finish").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .prominent()
        }
        .padding(28)
    }
}
