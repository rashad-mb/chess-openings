import SwiftUI

/// Plays on against the engine from where a prepared line ends. A move that gives something away stops the game: the
/// engine shows its lines, and the move can be taken back.
@MainActor @Observable
final class PlayOnSession: Identifiable {
    enum Phase: Equatable {
        /// `planning` looks for what to do from here, before the player's first move; `briefing` shows it.
        case planning, briefing
        case replying, asking, checking
        case stopped(Slip)
        case finished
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
    /// The evaluation in centipawns for White.
    private(set) var score: Int?
    /// Set while the game is stopped.
    private(set) var player: LinePlayer?
    private(set) var good = 0
    private(set) var slips: [Slip] = []
    /// Moves that were playable, when there was something clearly better.
    private(set) var inaccuracies: [Slip] = []
    private(set) var hint: Square?
    /// What the player could do from where they took over. Nil when that isn't clear.
    private(set) var plan: Strategy?
    /// What the opponent could do from there.
    private(set) var theirPlan: Strategy?
    /// How long `path` was when the plan was made. Nil before that.
    private var planned: Int?
    /// The player's winning chance after their first and their latest move.
    private(set) var chances: (first: Double, last: Double)?
    private(set) var isGameOver = false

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

    /// Anything less was playable, so the game may go on.
    static func isMistake(_ slip: Slip) -> Bool { slip.cost >= PlayOn.threshold }

    /// What is left of a plan: ideas whose piece is still on its way.
    func rest(of plan: Strategy?) -> Strategy? {
        guard let plan, let planned else { return nil }
        let played = Array(path.dropFirst(planned))
        let ideas = plan.ideas.compactMap { $0.after(played).rest }
        return ideas.isEmpty ? nil : Strategy(side: plan.side, ideas: ideas)
    }

    /// The ideas of the player's plan, and whether they were carried out.
    var planResults: [PlanResult] {
        let played = Array(path.dropFirst(planned ?? path.count))
        return (plan?.ideas ?? []).map { PlanResult(idea: $0, isDone: $0.after(played).isDone) }
    }

    struct PlanResult: Hashable {
        let idea: Idea
        let isDone: Bool
    }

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
        score = nil
        good = 0
        slips = []
        inaccuracies = []
        chances = nil
        plan = nil
        theirPlan = nil
        planned = nil
        isGameOver = false
        advance()
    }

    private func advance() {
        hint = nil
        player = nil
        task?.cancel()
        let path = path, position = position
        if position.legalMoves().isEmpty {
            isGameOver = true
            phase = .finished
            return
        }
        if position.turn == side {
            if planned == nil, path.count >= StrategyBook.firstPly {
                makePlan()
                return
            }
            phase = good >= PlayOn.moves || good + inaccuracies.count >= PlayOn.limit ? .finished : .asking
            if phase == .asking {
                task = Task {
                    if let found = await model.whiteScore(after: path), !Task.isCancelled { score = found }
                }
            }
            return
        }
        phase = .replying
        task = Task {
            let move = await model.reply(after: path, side: side)
            try? await Task.sleep(for: .milliseconds(500))
            if Task.isCancelled { return }
            guard let move else {
                phase = .finished
                return
            }
            self.path.append(move)
            advance()
        }
    }

    private func makePlan() {
        phase = .planning
        let path = path, position = position
        task = Task {
            let found = await model.strategy(in: position, for: side)
            if Task.isCancelled { return }
            planned = path.count
            plan = found
            guard found != nil else {
                advance()
                return
            }
            phase = .briefing
            let theirs = await model.strategy(in: position, for: side.other)
            if Task.isCancelled { return }
            theirPlan = theirs
            if let found = await model.whiteScore(after: path), !Task.isCancelled { score = found }
        }
    }

    func showPlan() {
        guard phase == .asking, rest(of: plan) != nil else { return }
        phase = .briefing
    }

    /// Lets the player move. The search for the opponent's plan may still go on.
    func hidePlan() {
        guard phase == .briefing else { return }
        phase = .asking
    }

    func play(_ move: Move) {
        guard phase == .asking else { return }
        let before = path
        path.append(move)
        hint = nil
        phase = .checking
        task?.cancel()
        task = Task {
            let check = await model.check(move, after: before)
            if Task.isCancelled { return }
            if let own = check.score { score = side == .white ? own : -own }
            if let slip = check.slip {
                if PlayOnSession.isMistake(slip) { slips.append(slip) } else { inaccuracies.append(slip) }
                player = LinePlayer(slip)
                phase = .stopped(slip)
            } else {
                good += 1
                keepGoing()
            }
        }
    }

    /// Leaves the player's last move on the board.
    func keepGoing() {
        if let score {
            let chance = Verdict.winChance(side == .white ? score : -score)
            chances = (chances?.first ?? chance, chance)
        }
        advance()
    }

    /// Back to the position before the slip.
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
    @State private var showsTheirPlan = false

    var body: some View {
        NavigationStack {
            Group {
                if session.phase == .finished { summary } else { game }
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
        .onChange(of: session.phase) { showsTheirPlan = false }
        .onAppear { session.begin() }
        .onDisappear { session.stop() }
        .sensoryFeedback(.success, trigger: session.good) { $1 > $0 }
        .sensoryFeedback(.error, trigger: session.slips.count) { $1 > $0 }
    }

    private var game: some View {
        let player = session.player, score = player?.score ?? session.score
        let isBriefing = session.phase == .briefing
        let own = isBriefing ? session.rest(of: session.plan) : nil, theirs = isBriefing ? session.rest(of: session.theirPlan) : nil
        let shown = showsTheirPlan ? theirs : own
        return VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 12) {
                    Text(model.book.name(of: session.path)?.name ?? "Opening").lineLimit(1)
                    Spacer(minLength: 0)
                    if let score { Text(evaluation(score, mover: .white)).monospacedDigit().foregroundStyle(.secondary).fixedSize() }
                }
                .font(.headline)
                .padding(.horizontal)
                MoveStrip(moves: session.path, ply: session.path.count)
            }
            BoardView(
                position: player?.position ?? session.position, side: session.side, lastMove: player?.lastMove ?? session.path.last,
                routes: (shown?.ideas ?? []).enumerated().map { RouteArrow(route: $1.route, number: $0 + 1, color: showsTheirPlan ? .threat : .plan) },
                hint: session.hint, onMove: session.phase == .asking ? { session.play($0) } : nil)
                .filling(score: score, side: session.side)
            if let player {
                let isMistake = PlayOnSession.isMistake(player.slip)
                SlipPanel(
                    player: player, title: "\(player.slip.name) is \(isMistake ? "a mistake" : "playable, but not best")",
                    color: isMistake ? .loss : .primary, note: isMistake ? player.slip.problem : nil)
                Spacer(minLength: 0)
                HStack(spacing: 8) {
                    if !isMistake {
                        Button { session.keepGoing() } label: { Text("Keep going").frame(maxWidth: .infinity).padding(.vertical, 6) }
                            .buttonStyle(.glass)
                    }
                    Button { session.takeBack() } label: { Text("Try again").frame(maxWidth: .infinity).padding(.vertical, 6) }
                        .prominent()
                }
                .padding(.horizontal)
                .padding(.bottom, 8)
            } else if let shown {
                planText(shown, hasTheirs: theirs != nil)
                Spacer(minLength: 0)
                Button { session.hidePlan() } label: { Text("Play it").frame(maxWidth: .infinity).padding(.vertical, 6) }
                    .prominent()
                    .padding(.horizontal)
                    .padding(.bottom, 8)
            } else {
                status
                Spacer(minLength: 0)
                VStack(alignment: .leading, spacing: 8) {
                    ProgressView(value: Double(session.good), total: Double(PlayOn.moves))
                    Text("\(session.good) of \(PlayOn.moves) good moves").font(.subheadline).foregroundStyle(.secondary)
                }
                .padding()
            }
        }
        .padding(.top, 8)
    }

    /// Under the arrows: what they are for.
    private func planText(_ plan: Strategy, hasTheirs: Bool) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if hasTheirs {
                Picker("Plan", selection: $showsTheirPlan) {
                    Text("Your plan").tag(false)
                    Text("Their plan").tag(true)
                }
                .pickerStyle(.segmented)
            }
            Text(plan.title(opponent: session.position.king(plan.side.other) ?? 0)).font(.headline)
            Text(plan.text(in: session.position, reader: session.side)).foregroundStyle(.secondary)
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(.horizontal)
    }

    /// How much of the plan the player got in, in one row.
    private var planResults: some View {
        HStack(spacing: 14) {
            Text("Your plan").font(.headline)
            ForEach(session.planResults, id: \.idea) { result in
                Label(result.idea.name, systemImage: result.isDone ? "checkmark.circle.fill" : "circle")
                    .labelStyle(PlanResultStyle(color: result.isDone ? .win : .secondary))
                    .foregroundStyle(result.isDone ? .primary : .secondary)
                    .accessibilityValue(result.isDone ? "Done" : "Not yet")
            }
        }
        .lineLimit(1)
        .padding(.horizontal)
    }

    private var status: some View {
        HStack(spacing: 10) {
            switch session.phase {
            case .asking:
                Text(session.path.count > session.given + 1 ? "Your move" : session.isFrequent ? "You often get here. What now?" : "Your line ends here. What now?").font(.title3.weight(.medium))
                Spacer()
                if session.rest(of: session.plan) != nil { Button("Plan") { session.showPlan() }.buttonStyle(.glass) }
                Button("Hint", systemImage: "lightbulb") { session.showHint() }
                    .buttonStyle(.glass)
                    .disabled(session.hint != nil)
            case .planning:
                ProgressView()
                Text("Looking for a plan").foregroundStyle(.secondary)
            case .checking:
                ProgressView()
                Text("Checking your move").foregroundStyle(.secondary)
            default:
                Text("\(session.side.other.name) is thinking").foregroundStyle(.secondary)
            }
        }
        .frame(minHeight: 44)
        .padding(.horizontal)
    }

    private var summary: some View {
        VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.title2.bold())
                if let chances = session.chances {
                    Text("Your winning chance went from \(Int(chances.first.rounded()))% to \(Int(chances.last.rounded()))%.").foregroundStyle(.secondary)
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal)
            BoardView(position: session.position, side: session.side, lastMove: session.path.last)
                .filling(score: session.score, side: session.side)
            if session.plan != nil { planResults }
            let slips = session.slips + session.inaccuracies
            if !slips.isEmpty {
                Text("What was better").font(.headline).padding(.horizontal)
                ScrollView(.horizontal) {
                    HStack(spacing: 12) { ForEach(Array(slips.enumerated()), id: \.offset) { slip($0.element) } }
                        .padding(.horizontal)
                }
                .scrollIndicators(.hidden)
                .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 0)
            VStack(spacing: 8) {
                if let course {
                    Button { dismiss() } label: { Text("Finish \(course)").lineLimit(1).frame(maxWidth: .infinity).padding(.vertical, 6) }
                        .prominent()
                }
                HStack(spacing: 8) {
                    Button { session.replay() } label: { Text("Play again").frame(maxWidth: .infinity).padding(.vertical, 6) }
                        .buttonStyle(.glass)
                    let next = Button { session.newGame() } label: { Text("Next position").frame(maxWidth: .infinity).padding(.vertical, 6) }
                    if course == nil { next.prominent() } else { next.buttonStyle(.glass) }
                }
            }
            .padding(.horizontal)
            .padding(.bottom, 8)
        }
        .padding(.top, 8)
    }

    private var title: String {
        if session.isGameOver { return session.position.isCheck ? "Checkmate" : "Stalemate" }
        if !session.slips.isEmpty { return "Done, with \(counted(session.slips.count, "mistake")) on the way" }
        return session.inaccuracies.isEmpty ? "\(counted(session.good, "good move")) in a row" : "\(session.good) of \(counted(session.good + session.inaccuracies.count, "move")) were good"
    }

    private func slip(_ slip: Slip) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            BoardView(position: slip.position, side: session.side, arrows: [Arrow(move: slip.move, color: .loss), Arrow(move: slip.better, color: .win)])
            Text("\(slip.position.san(slip.better)), not \(slip.name)").font(.caption.weight(.medium)).lineLimit(1)
        }
        .frame(width: 92)
    }
}

/// A small colored mark close to its text.
private struct PlanResultStyle: LabelStyle {
    let color: Color

    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 4) {
            configuration.icon.font(.subheadline).foregroundStyle(color)
            configuration.title
        }
    }
}
