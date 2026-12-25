import SwiftUI

/// Plays on against the engine from where a prepared line ends. A serious mistake stops the game, is explained,
/// and can be taken back.
@MainActor @Observable
final class PlayOnSession: Identifiable {
    enum Phase: Equatable {
        case replying, asking, checking
        case stopped(Slip)
        case finished
    }
    struct Slip: Hashable {
        let path: [Move]
        let position: Position
        let move: Move
        let better: Move
    }

    let side: Side
    /// Lines to start from, by opening.
    let starts: [String: [[Move]]]
    /// Whether these are positions from games rather than the ends of lines.
    let isFrequent: Bool
    /// Nil for all of them.
    var opening: String? { didSet { if opening != oldValue { upcoming = []; newGame() } } }

    private(set) var phase = Phase.replying
    private(set) var path: [Move] = []
    private(set) var good = 0
    private(set) var slips: [Slip] = []
    /// Moves that were playable, when there was something clearly better.
    private(set) var inaccuracies: [Slip] = []
    private(set) var hint: Square?
    /// The player's winning chance after their first and their latest move.
    private(set) var chances: (first: Double, last: Double)?
    private(set) var isGameOver = false

    /// Said about the player's last move.
    var note: String? {
        guard lastWasInaccurate, let last = inaccuracies.last else { return nil }
        return "\(last.position.san(last.move)) is playable, but \(last.position.san(last.better)) was better."
    }
    private var lastWasInaccurate = false

    private let model: AppModel
    private var start: [Move] = []
    private var upcoming: [[Move]] = []
    @ObservationIgnored private var task: Task<Void, Never>?

    init(model: AppModel, side: Side, starts: [String: [[Move]]], isFrequent: Bool = false) {
        self.model = model
        self.side = side
        self.starts = starts
        self.isFrequent = isFrequent
    }

    var position: Position { path.position }
    /// How many moves of `path` were given.
    var given: Int { start.count }

    func begin() { if start.isEmpty { newGame() } }
    func stop() { task?.cancel() }

    func newGame() {
        if upcoming.isEmpty { upcoming = (opening.map { starts[$0] ?? [] } ?? starts.values.flatMap { $0 }).shuffled() }
        guard let next = upcoming.popLast() else { return }
        start = next
        replay()
    }

    /// The same position from the beginning.
    func replay() {
        path = start
        good = 0
        slips = []
        inaccuracies = []
        chances = nil
        isGameOver = false
        lastWasInaccurate = false
        advance()
    }

    private func advance() {
        hint = nil
        task?.cancel()
        let position = position
        if position.legalMoves().isEmpty {
            isGameOver = true
            phase = .finished
            return
        }
        if position.turn == side {
            phase = good >= PlayOn.moves || good + inaccuracies.count >= PlayOn.limit ? .finished : .asking
            return
        }
        phase = .replying
        task = Task {
            let played = model.tree(side)[position.key]?.branches ?? []
            // The engine is only needed where the player's opponents haven't shown what they play.
            let engine = played.contains { $0.tally.total >= 2 } ? [] : await model.suggest(for: position)
            try? await Task.sleep(for: .milliseconds(500))
            if Task.isCancelled { return }
            guard let move = PlayOn.reply(played: played, engine: engine.map { ($0.move, $0.score) }, chance: .random(in: 0..<1)) else {
                phase = .finished
                return
            }
            path.append(move)
            advance()
        }
    }

    func play(_ move: Move) {
        guard phase == .asking else { return }
        let before = path, position = position
        path.append(move)
        phase = .checking
        task = Task {
            let verdict = await model.verdict(on: move, in: position, doubt: PlayOn.tolerance)
            if Task.isCancelled { return }
            if let verdict, verdict.best != move, verdict.cost >= PlayOn.threshold {
                let slip = Slip(path: before, position: position, move: move, better: verdict.best)
                slips.append(slip)
                phase = .stopped(slip)
                return
            }
            if let verdict {
                let chance = Verdict.winChance(verdict.playedScore)
                chances = (chances?.first ?? chance, chance)
            }
            if let verdict, verdict.best != move, verdict.cost >= PlayOn.tolerance {
                inaccuracies.append(Slip(path: before, position: position, move: move, better: verdict.best))
                lastWasInaccurate = true
            } else {
                good += 1
                lastWasInaccurate = false
            }
            advance()
        }
    }

    /// Back to the position before the mistake.
    func takeBack() {
        guard case .stopped(let slip) = phase else { return }
        path = slip.path
        advance()
    }

    func showHint() {
        let position = position
        Task {
            let best = await model.suggest(for: position).first?.move
            if self.position == position, phase == .asking { hint = best?.from }
        }
    }
}

struct PlayOnView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State var session: PlayOnSession
    /// The opening whose last step this is.
    var course: String?

    var body: some View {
        NavigationStack {
            Group {
                switch session.phase {
                case .stopped(let slip): stopped(slip).id(slip)
                case .finished: summary
                default: board
                }
            }
            .navigationTitle("Play on")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if course != nil { ToolbarItem(placement: .principal) { StepBar(step: .playOn) } }
                ToolbarItem(placement: .topBarLeading) { Button("Close", systemImage: "xmark") { dismiss() } }
                if session.starts.count > 1 {
                    ToolbarItem(placement: .topBarTrailing) {
                        Menu("Opening", systemImage: "line.3.horizontal.decrease") {
                            Picker("Opening", selection: $session.opening) {
                                Text("All \(session.side.name) openings").tag(String?.none)
                                ForEach(session.starts.keys.sorted(), id: \.self) { Text($0).tag(String?.some($0)) }
                            }
                        }
                    }
                }
            }
        }
        .tint(.brand)
        .onAppear { session.begin() }
        .onDisappear { session.stop() }
        .sensoryFeedback(.success, trigger: session.good) { $1 > $0 }
        .sensoryFeedback(.error, trigger: session.slips.count) { $1 > $0 }
    }

    private var board: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 4) {
                Text(model.book.name(of: session.path)?.name ?? "Opening").font(.headline).lineLimit(1).padding(.horizontal)
                MoveStrip(moves: session.path, ply: session.path.count)
            }
            BoardView(
                position: session.position, side: session.side, lastMove: session.path.last, hint: session.hint,
                onMove: session.phase == .asking ? { session.play($0) } : nil)
                .padding(.horizontal, 8)
            HStack(spacing: 10) {
                switch session.phase {
                case .asking:
                    Text(session.path.count > session.given + 1 ? "Your move" : session.isFrequent ? "You often get here. What now?" : "Your line ends here. What now?").font(.title3.weight(.medium))
                    Spacer()
                    Button("Hint", systemImage: "lightbulb") { session.showHint() }
                        .buttonStyle(.glass)
                        .disabled(session.hint != nil)
                case .checking:
                    ProgressView()
                    Text("Checking your move").foregroundStyle(.secondary)
                default:
                    Text("\(session.side.other.name) is thinking").foregroundStyle(.secondary)
                }
            }
            .frame(minHeight: 44)
            .padding(.horizontal)
            if let note = session.note { Text(note).foregroundStyle(.secondary).padding(.horizontal) }
            Spacer()
            VStack(alignment: .leading, spacing: 8) {
                ProgressView(value: Double(session.good), total: Double(PlayOn.moves))
                Text("\(session.good) of \(PlayOn.moves) good moves").font(.subheadline).foregroundStyle(.secondary)
            }
            .padding()
        }
        .padding(.top, 8)
    }

    private func stopped(_ slip: PlayOnSession.Slip) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("\(slip.position.san(slip.move)) is a mistake").font(.title3.bold()).foregroundStyle(Color.loss)
                CompareView(position: slip.position, path: slip.path, played: slip.move, better: slip.better)
            }
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            Button { session.takeBack() } label: { Text("Try again").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .prominent()
                .padding(.horizontal)
                .padding(.bottom, 8)
        }
    }

    private var summary: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(title).font(.title2.bold())
                if let chances = session.chances {
                    Text("Your winning chance went from \(Int(chances.first.rounded()))% to \(Int(chances.last.rounded()))%.").foregroundStyle(.secondary)
                }
                BoardView(position: session.position, side: session.side, lastMove: session.path.last)
                if !session.slips.isEmpty {
                    Text("What went wrong").font(.headline)
                    ForEach(Array(session.slips.enumerated()), id: \.offset) { slip($0.element) }
                }
                if !session.inaccuracies.isEmpty {
                    Text("What was playable, but not best").font(.headline)
                    ForEach(Array(session.inaccuracies.enumerated()), id: \.offset) { slip($0.element) }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 8) {
                if let course {
                    Button { dismiss() } label: { Text("Finish \(course)").lineLimit(1).frame(maxWidth: .infinity).padding(.vertical, 6) }
                        .prominent()
                    Button { session.newGame() } label: { Text("Next position").frame(maxWidth: .infinity).padding(.vertical, 6) }
                        .buttonStyle(.glass)
                } else {
                    Button { session.newGame() } label: { Text("Next position").frame(maxWidth: .infinity).padding(.vertical, 6) }
                        .prominent()
                }
                Button { session.replay() } label: { Text("Play this one again").frame(maxWidth: .infinity).padding(.vertical, 6) }
                    .buttonStyle(.glass)
            }
            .padding(.horizontal)
            .padding(.bottom, 8)
        }
    }

    private var title: String {
        if session.isGameOver { return session.position.isCheck ? "Checkmate" : "Stalemate" }
        if !session.slips.isEmpty { return "Done, with \(counted(session.slips.count, "mistake")) on the way" }
        return session.inaccuracies.isEmpty ? "\(counted(session.good, "good move")) in a row" : "\(session.good) of \(counted(session.good + session.inaccuracies.count, "move")) were good"
    }

    private func slip(_ slip: PlayOnSession.Slip) -> some View {
        HStack(spacing: 14) {
            BoardView(position: slip.position, side: session.side, arrows: [Arrow(move: slip.move, color: .loss), Arrow(move: slip.better, color: .win)])
                .frame(width: 92)
            Text("\(slip.position.san(slip.better)) instead of \(slip.position.san(slip.move))").font(.headline)
        }
    }
}
