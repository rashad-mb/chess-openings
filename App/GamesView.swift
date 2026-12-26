import SwiftUI

/// The latest games and how their openings went.
struct GamesView: View {
    private enum Filter: String, CaseIterable { case all = "All", mistakes = "Mistakes", clean = "Clean" }

    @Environment(AppModel.self) private var model
    @State private var filter = Filter.all
    @State private var showsStrictness = false

    var body: some View {
        NavigationStack {
            Group {
                if model.gameCount == 0 { NoGamesView() } else { list }
            }
            .navigationTitle("Games")
            .navigationBarTitleDisplayMode(.inline)
            .mainToolbar()
            .navigationDestination(for: GameReview.self) { ReviewView(review: $0) }
        }
    }

    private var list: some View {
        let shown = model.reviews.filter { filter == .all || ($0.slip == nil) == (filter == .clean) }
        return List {
            if let error = model.syncError {
                Label(error, systemImage: "wifi.exclamationmark").foregroundStyle(.secondary)
            }
            Section {
                ForEach(shown) { review in
                    NavigationLink(value: review) { ReviewRow(review: review, repeats: model.repeats(review)) }
                }
            } header: {
                if model.unreviewed > 0 {
                    HStack(spacing: 8) {
                        ProgressView()
                        Text("Checking \(counted(model.unreviewed, "more game"))")
                    }
                } else {
                    Text("Your latest games")
                }
            }
        }
        .safeAreaBar(edge: .top) {
            HStack(spacing: 10) {
                Picker("Show", selection: $filter) {
                    ForEach(Filter.allCases, id: \.self) { Text($0.rawValue) }
                }
                .pickerStyle(.segmented)
                Button("Strictness", systemImage: "slider.horizontal.3") { showsStrictness = true }
                    .labelStyle(.iconOnly)
                    .buttonStyle(.glass)
            }
            .padding(.horizontal)
            .padding(.bottom, 8)
        }
        .sheet(isPresented: $showsStrictness) { StrictnessView() }
        .overlay {
            if shown.isEmpty, model.unreviewed == 0 {
                ContentUnavailableView(
                    filter == .clean ? "No clean openings lately" : "No mistakes in your latest openings",
                    systemImage: filter == .clean ? "tray" : "checkmark.circle")
            }
        }
    }
}

/// Sets what counts as a clean opening. The list behind it follows at once.
private struct StrictnessView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let level = Binding { Double(model.strictness.rawValue) } set: { value in
            // The slider also reports values that haven't changed.
            if let new = Strictness(rawValue: Int(value.rounded())), new != model.strictness { model.strictness = new }
        }
        let clean = model.reviews.filter { $0.slip == nil }.count
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text("Strictness").font(.title2.bold())
                Spacer()
                Text(model.strictness.name).font(.headline).foregroundStyle(Color.brand)
            }
            Slider(value: level, in: 0...Double(Strictness.allCases.count - 1), step: 1) { Text("Strictness") }
                .accessibilityValue(model.strictness.name)
            Text(model.strictness.explanation).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            if !model.reviews.isEmpty {
                Text("\(clean) of your latest \(counted(model.reviews.count, "opening")) \(clean == 1 ? "is" : "are") clean.").font(.headline)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(24)
        .presentationDetents([.height(270)])
        .presentationDragIndicator(.visible)
    }
}

/// Who stands better: White's share is light. The player's color is at the bottom, like on the board.
private struct EvaluationBar: View {
    /// White's winning chance in percent.
    let chance: Double
    let side: Side

    var body: some View {
        let own = side == .white ? chance : 100 - chance
        GeometryReader { space in
            VStack(spacing: 0) {
                color(side.other)
                color(side).frame(height: space.size.height * min(max(own / 100, 0.02), 0.98))
            }
        }
        .clipShape(.rect(cornerRadius: 3))
        .animation(.snappy, value: chance)
        .accessibilityElement()
        .accessibilityLabel("White has a \(Int(chance.rounded()))% winning chance")
    }

    private func color(_ side: Side) -> Color { side == .white ? Color(white: 0.95) : Color(white: 0.35) }
}

private extension View {
    /// Puts an evaluation bar to the left of a board, as high as the board.
    func evaluated(_ chance: Double, side: Side, width: CGFloat) -> some View {
        overlay(alignment: .leading) { EvaluationBar(chance: chance, side: side).frame(width: width).offset(x: -width - 5) }
            .padding(.leading, width + 5)
    }
}

/// Marks a mistake that wasn't the first of its kind.
private struct RepeatMark: View {
    let count: Int

    var body: some View {
        Label("Played \(count) times", systemImage: "arrow.counterclockwise")
            .labelStyle(.titleAndIcon)
            .font(.caption.weight(.medium))
            .foregroundStyle(Color(red: 1, green: 0.70, blue: 0.68))
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background(Color(red: 0.29, green: 0.14, blue: 0.13), in: .capsule)
    }
}

private struct ReviewRow: View {
    let review: GameReview
    let repeats: Int

    var body: some View {
        HStack(spacing: 14) {
            BoardView(
                position: review.slip?.position ?? review.end.position, side: review.side,
                arrows: review.slip.map { [Arrow(move: $0.move, color: .loss)] } ?? [])
                .frame(width: 84)
                .evaluated(review.whiteChance, side: review.side, width: 7)
            VStack(alignment: .leading, spacing: 4) {
                if let slip = review.slip {
                    Text(slip.position.san(slip.move)).font(.headline).foregroundStyle(Color.loss)
                } else {
                    Text("Clean opening").font(.headline).foregroundStyle(Color.win)
                }
                Text(review.opening).font(.subheadline).lineLimit(1)
                Text("\(result) against \(review.opponent)").font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                if repeats > 1 { RepeatMark(count: repeats) }
            }
        }
        .padding(.vertical, 4)
    }

    private var result: String { review.outcome == .win ? "Won" : review.outcome == .loss ? "Lost" : "Drew" }
}

/// The opening of one game, move by move, with the move that cost the most.
struct ReviewView: View {
    @Environment(AppModel.self) private var model
    let review: GameReview
    /// How many moves are on the board. It starts after the mistake.
    @State private var ply: Int
    @State private var chance: Double
    @State private var reasons: Explanation?
    @State private var session: PuzzleSession?

    init(review: GameReview) {
        self.review = review
        _ply = State(initialValue: review.slip.map { $0.path.count + 1 } ?? review.end.count)
        _chance = State(initialValue: review.whiteChance)
    }

    var body: some View {
        let path = Array(review.end.prefix(ply)), repeats = model.repeats(review)
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(review.title).font(.title2.bold())
                if repeats > 1 { RepeatMark(count: repeats) }
                BoardView(position: path.position, side: review.side, lastMove: path.last, arrows: arrows)
                    .evaluated(chance, side: review.side, width: 10)
                controls(path)
                if let slip = review.slip { explanation(slip) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            if let slip = review.slip {
                PractiseButton(title: "Fix it") {
                    session = PuzzleSession(model: model, side: review.side, puzzles: [
                        Puzzle(side: review.side, path: slip.path, best: slip.verdict.best, mistake: slip.move, games: repeats),
                    ])
                }
            }
        }
        .navigationTitle(review.opening)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .fullScreenCover(item: $session) { PuzzleView(session: $0) }
        .task(id: ply) {
            // Skip positions that are only passed through.
            try? await Task.sleep(for: .milliseconds(150))
            if Task.isCancelled { return }
            if let found = await model.whiteChance(after: path), !Task.isCancelled { chance = found }
        }
        .task {
            guard let slip = review.slip else { return }
            let better = await model.follow(slip.verdict.best, in: slip.position)
            let played = await model.follow(slip.move, in: slip.position)
            reasons = Explanation(played: played, better: better)
        }
    }

    private var arrows: [Arrow] {
        guard let slip = review.slip, ply == slip.path.count else { return [] }
        return [Arrow(move: slip.move, color: .loss), Arrow(move: slip.verdict.best, color: .win)]
    }

    private func controls(_ path: [Move]) -> some View {
        HStack {
            GlassEffectContainer {
                HStack(spacing: 4) {
                    Button("Back one move", systemImage: "chevron.left") { ply -= 1 }.disabled(ply == 0)
                    Button("Forward one move", systemImage: "chevron.right") { ply += 1 }.disabled(ply == review.end.count)
                }
                .labelStyle(.iconOnly)
                .buttonStyle(.glass)
            }
            Text(path.isEmpty ? "Start" : LineRow.lastMove(path)).font(.headline).padding(.leading, 6)
            Spacer()
            if let url = URL(string: review.url) { Link("chess.com", destination: url).frame(minHeight: 44) }
        }
    }

    @ViewBuilder
    private func explanation(_ slip: GameReview.Slip) -> some View {
        if let reasons {
            let note = model.playableNote(slip.move, better: slip.verdict.best, in: slip.position)
            VStack(alignment: .leading, spacing: 10) {
                ReasonRow(icon: "xmark.circle.fill", color: .loss, text: note ?? reasons.problem)
                ReasonRow(icon: "checkmark.circle.fill", color: .win, text: reasons.solution)
            }
        } else {
            HStack(spacing: 10) {
                ProgressView()
                Text("Working out the next moves").foregroundStyle(.secondary)
            }
        }
    }
}
