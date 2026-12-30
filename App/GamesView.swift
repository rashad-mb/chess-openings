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
                if model.gameCount == 0 { NoGamesView().night() } else { list }
            }
            .navigationTitle("Games")
            .navigationBarTitleDisplayMode(.inline)
            .mainToolbar()
            .navigationDestination(for: GameReview.self) { ReviewView(review: $0) }
        }
    }

    private var list: some View {
        let shown = model.reviews.filter { filter == .all || ($0.slip == nil) == (filter == .clean) }
        return VStack(spacing: 12) {
            HStack(spacing: 10) {
                Picker("Show", selection: $filter) {
                    ForEach(Filter.allCases, id: \.self) { Text($0.rawValue) }
                }
                .pickerStyle(.segmented)
                Button("Strictness", systemImage: "slider.horizontal.3") { showsStrictness = true }
                    .labelStyle(.iconOnly)
                    .buttonStyle(.glass)
            }
            if let error = model.syncError {
                Label(error, systemImage: "wifi.exclamationmark").font(.subheadline).foregroundStyle(.secondary)
            } else if model.unreviewed > 0 {
                HStack(spacing: 8) {
                    ProgressView()
                    Text("Checking \(counted(model.unreviewed, "more game"))")
                }
                .font(.subheadline)
                .foregroundStyle(.secondary)
            }
            GamePages(games: shown).id(filter)
        }
        .padding(.horizontal)
        .padding(.bottom, 12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .night()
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

/// As many games as fit on the screen, and buttons to the others.
private struct GamePages: View {
    @Environment(AppModel.self) private var model
    let games: [GameReview]
    @State private var first = 0
    /// What a row needs.
    @ScaledMetric private var least: CGFloat = 108

    var body: some View {
        GeometryReader { space in
            let all = max(1, Int(space.size.height / least)), hasPages = games.count > all
            let count = hasPages ? max(1, Int((space.size.height - 66) / least)) : all
            let start = min(first, max(0, games.count - 1)) / count * count
            let shown = Array(games.dropFirst(start).prefix(count))
            // The rows keep their height on a last page with fewer games.
            let height = min(124, (space.size.height - (hasPages ? 66 : 0)) / CGFloat(count))
            VStack(spacing: 0) {
                VStack(spacing: 0) {
                    ForEach(shown) { review in
                        NavigationLink(value: review) { row(review).frame(height: height) }
                            .buttonStyle(.plain)
                            .accessibilityIdentifier("game")
                            .overlay(alignment: .bottom) { if review.id != shown.last?.id { Divider().padding(.leading) } }
                    }
                }
                .background(Color.card, in: .rect(cornerRadius: 24))
                Spacer(minLength: 0)
                if hasPages {
                    HStack(spacing: 12) {
                        Button { first = max(0, start - count) } label: { Text("Newer").frame(maxWidth: .infinity) }.disabled(start == 0)
                        Button { first = start + count } label: { Text("Older").frame(maxWidth: .infinity) }.disabled(start + count >= games.count)
                    }
                    .quiet()
                }
            }
        }
    }

    private func row(_ review: GameReview) -> some View {
        HStack {
            ReviewRow(review: review, repeats: model.repeats(review))
            Spacer(minLength: 0)
            Image(systemName: "chevron.right").font(.footnote.bold()).foregroundStyle(.tertiary)
        }
        .padding(.horizontal)
        .frame(maxHeight: .infinity)
        .contentShape(.rect)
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
        .presentationBackground(Color.card)
        .presentationDragIndicator(.visible)
    }
}

/// Marks a mistake that wasn't the first of its kind.
private struct RepeatMark: View {
    let count: Int

    var body: some View {
        Label("Played \(count)×", systemImage: "arrow.counterclockwise")
            .fixedSize()
            .labelStyle(.titleAndIcon)
            .font(.caption.weight(.medium))
            .foregroundStyle(Color(rgba: 0xFFB3_ADFF))
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background(Color(rgba: 0x5A2B_3AFF), in: .capsule)
    }
}

private struct ReviewRow: View {
    let review: GameReview
    let repeats: Int

    var body: some View {
        HStack(spacing: 14) {
            BoardView(
                position: review.slip?.position ?? review.end.position, side: review.side,
                arrows: review.slip.map { [Arrow(move: $0.move, color: .wrong)] } ?? [])
                .frame(width: 84)
                .evaluated(review.whiteChance, side: review.side, width: 7)
            VStack(alignment: .leading, spacing: 7) {
                SignView(signName(review.opening), size: 13)
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: review.slip == nil ? "checkmark.circle.fill" : "xmark.circle.fill")
                        Text(review.slip.map { $0.position.san($0.move) } ?? "Clean opening").fontWeight(.semibold)
                    }
                    .foregroundStyle(review.slip == nil ? Color.win : Color.loss)
                    if repeats > 1 { RepeatMark(count: repeats) }
                }
                .lineLimit(1)
                Text("\(result) against \(review.opponent)").font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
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
        .night()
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
        return [Arrow(move: slip.move, color: .wrong), Arrow(move: slip.verdict.best, color: .better)]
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
