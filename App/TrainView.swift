import SwiftUI

struct TrainView: View {
    @Environment(AppModel.self) private var model
    @State private var side = Side.white
    @State private var session: TrainingSession?
    @State private var puzzles: PuzzleSession?
    @State private var playOn: PlayOnSession?

    var body: some View {
        NavigationStack {
            List {
                playOnSection
                puzzleSection
                openingSection
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
            .fullScreenCover(item: $session) { TrainingView(session: $0) }
            .fullScreenCover(item: $puzzles) { PuzzleView(session: $0) }
            .fullScreenCover(item: $playOn) { PlayOnView(session: $0) }
        }
    }

    private var playOnSection: some View {
        let starts = model.playOnStarts(side)
        let first = starts.max { ($0.value.count, $1.key) < ($1.value.count, $0.key) }?.value.first
        return Section {
            Button { playOn = PlayOnSession(model: model, side: side, starts: starts) } label: {
                HStack(spacing: 14) {
                    if let first { BoardView(position: first.position, side: side).frame(width: 84) }
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Play on").font(.headline).foregroundStyle(Color.primary)
                        Text(starts.isEmpty ? "Needs a few games or a repertoire" : "Find \(PlayOn.moves) good moves from where your lines end")
                            .font(.subheadline).foregroundStyle(starts.isEmpty ? Color.secondary : Color.primary)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "play.fill")
                }
                .padding(.vertical, 4)
            }
            .disabled(starts.isEmpty)
        }
    }

    private var puzzleSection: some View {
        let all = model.puzzles(side)
        let solved = all.filter { (model.puzzleRecords[$0.id]?.streak ?? 0) > 0 }.count
        return Section {
            Button { puzzles = PuzzleSession(model: model, side: side) } label: {
                HStack(spacing: 14) {
                    if let first = all.first {
                        BoardView(position: first.position, side: side).frame(width: 84)
                    }
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Puzzles").font(.headline).foregroundStyle(Color.primary)
                        Text("Find the best move in positions from your games").font(.subheadline).foregroundStyle(Color.primary)
                        Text(all.isEmpty ? "Looking for positions" : "\(solved) of \(all.count) solved").font(.subheadline).foregroundStyle(Color.secondary)
                    }
                    Spacer(minLength: 0)
                    Image(systemName: "play.fill")
                }
                .padding(.vertical, 4)
            }
            .disabled(all.isEmpty)
        }
    }

    @ViewBuilder
    private var openingSection: some View {
        let openings = model.openings(side)
        if openings.isEmpty {
            Section("Openings") {
                Button("Add moves to your \(side.name) repertoire first") { model.tab = .repertoire }
            }
        } else {
            ExtendSection(side: side)
            Section("Openings") {
                row("All \(side.name) openings", openings.flatMap(\.lines))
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
                    Text("\(progress.known) of \(counted(progress.total, "move")) known, \(counted(lines.count, "line"))")
                        .font(.subheadline)
                        .foregroundStyle(Color.secondary)
                }
                Image(systemName: "play.fill")
            }
            .padding(.vertical, 4)
        }
    }
}

/// Offers to carry short lines on to move 12, and shows how far that is.
struct ExtendSection: View {
    @Environment(AppModel.self) private var model
    let side: Side

    var body: some View {
        if let extending = model.extending {
            Section {
                VStack(alignment: .leading, spacing: 8) {
                    Text("Extending your \(extending.side.name) lines to move 12")
                    ProgressView(value: Double(extending.done), total: Double(max(1, extending.total)))
                }
                .padding(.vertical, 4)
            }
        } else {
            let short = model.repertoire(side).shortLines().count
            if short > 0 {
                Section {
                    Button("Extend \(counted(short, "line")) to move 12", systemImage: "arrow.right.to.line") { model.extendLines(side) }
                } footer: {
                    Text("Also adds the other move orders your opponents use.")
                }
            }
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
    @State private var playOn: PlayOnSession?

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

    private var summary: some View {
        VStack(spacing: 12) {
            Spacer()
            Image(systemName: "checkmark.circle.fill").font(.system(size: 64)).foregroundStyle(.tint)
            Text("Done").font(.largeTitle.bold())
            Text(session.wrong == 0 ? "You played \(counted(session.lines.count, "line")) without a mistake." : "\(counted(session.lines.count, "line")) finished, \(counted(session.wrong, "move")) missed on the way.")
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Spacer()
            Button { dismiss() } label: { Text("Finish").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .prominent()
            Button {
                playOn = PlayOnSession(model: model, side: session.side, starts: ["": session.lines])
            } label: { Text("Play on from here").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .buttonStyle(.glass)
        }
        .padding(28)
        .fullScreenCover(item: $playOn) { PlayOnView(session: $0) }
    }
}
