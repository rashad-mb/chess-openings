import SwiftUI

/// Lists that Mistakes links to.
enum Finding: Hashable { case chances, hesitations, weakOpenings }

struct FindingRow: View {
    let title: String
    let icon: String
    let count: Int

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: icon).foregroundStyle(.tint).frame(width: 24)
            Text(title)
            Spacer()
            Text("\(count)").foregroundStyle(.secondary).monospacedDigit()
        }
        .frame(minHeight: 32)
    }
}

// MARK: Latest games

struct ReviewRow: View {
    let review: GameReview

    var body: some View {
        HStack(spacing: 14) {
            BoardView(
                position: review.slip?.position ?? review.end.position, side: review.side,
                arrows: review.slip.map { [Arrow(move: $0.move, color: .loss)] } ?? [])
                .frame(width: 84)
            VStack(alignment: .leading, spacing: 4) {
                if let slip = review.slip {
                    HStack(spacing: 6) {
                        Text(slip.position.san(slip.move)).foregroundStyle(Color.loss)
                        Image(systemName: "arrow.right").font(.caption).foregroundStyle(.secondary)
                        Text(slip.position.san(slip.verdict.best)).foregroundStyle(Color.win)
                    }
                    .font(.headline)
                } else {
                    Label("Clean opening", systemImage: "checkmark").font(.headline).foregroundStyle(Color.win)
                }
                Text(review.opening).font(.subheadline).lineLimit(1)
                Text("\(result) against \(review.opponent)").font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
            }
        }
        .padding(.vertical, 4)
    }

    private var result: String { review.outcome == .win ? "Won" : review.outcome == .loss ? "Lost" : "Drew" }
}

struct ReviewView: View {
    @Environment(AppModel.self) private var model
    let review: GameReview
    @State private var session: PuzzleSession?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if let slip = review.slip {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Play \(slip.position.san(slip.verdict.best)), not \(slip.position.san(slip.move))").font(.title2.bold())
                        Text("Move \(slip.path.count / 2 + 1), it cost you \(Int(slip.verdict.cost.rounded()))% winning chance").foregroundStyle(.secondary)
                    }
                    CompareView(
                        position: slip.position, path: slip.path, played: slip.move, better: slip.verdict.best,
                        note: model.playableNote(slip.move, better: slip.verdict.best, in: slip.position))
                } else {
                    Text("No serious mistake in the opening").font(.title2.bold())
                    BoardView(position: review.end.position, side: review.side, lastMove: review.end.last)
                }
                if let url = URL(string: review.url) { Link("Game on chess.com", destination: url).frame(minHeight: 44) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            if let slip = review.slip {
                PractiseButton(title: "Practise this position") {
                    session = PuzzleSession(model: model, side: review.side, puzzles: [
                        Puzzle(side: review.side, path: slip.path, best: slip.verdict.best, mistake: slip.move, games: 1),
                    ])
                }
            }
        }
        .navigationTitle(review.opening)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .fullScreenCover(item: $session) { PuzzleView(session: $0) }
    }
}

struct PractiseButton: View {
    let title: String
    let action: () -> Void

    var body: some View {
        Button(action: action) { Text(title).frame(maxWidth: .infinity).padding(.vertical, 6) }
            .prominent()
            .padding(.horizontal)
            .padding(.bottom, 8)
    }
}

// MARK: Missed chances

struct ChancesView: View {
    @Environment(AppModel.self) private var model
    @State private var side = Side.white
    @State private var session: PuzzleSession?

    var body: some View {
        let all = model.chances.filter { $0.side == side }
        let open = all.filter { !$0.isLearned(model.puzzleRecords) }
        List {
            Section {
                ForEach(open) { chance in NavigationLink(value: chance) { row(chance) } }
            } header: {
                if !open.isEmpty { Text("Your opponent went wrong, and you let them off") }
            }
            if open.count < all.count {
                Section("Practised, and not missed since") {
                    ForEach(all.filter { !open.contains($0) }) { chance in NavigationLink(value: chance) { row(chance) } }
                }
            }
        }
        .overlay {
            if all.isEmpty { ContentUnavailableView("No missed chances", systemImage: "checkmark.circle", description: Text("None found with \(side.name).")) }
        }
        .safeAreaInset(edge: .bottom) {
            if !open.isEmpty {
                PractiseButton(title: "Practise") {
                    session = PuzzleSession(model: model, side: side, puzzles: open.prefix(10).map(Puzzle.init))
                }
            }
        }
        .navigationTitle("Missed chances")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
        .onAppear { if all.isEmpty { side = side.other } }
        .fullScreenCover(item: $session) { PuzzleView(session: $0) }
    }

    private func row(_ chance: MissedChance) -> some View {
        HStack(spacing: 14) {
            BoardView(position: chance.position, side: chance.side, lastMove: chance.path.last, arrows: [Arrow(move: chance.verdict.best, color: .win)])
                .frame(width: 84)
            VStack(alignment: .leading, spacing: 4) {
                Text("\(LineRow.lastMove(chance.path))? \(chance.position.san(chance.verdict.best))!").font(.headline)
                Text(model.book.name(of: chance.path)?.family ?? "Opening").font(.subheadline).lineLimit(1)
                Text("You played \(chance.position.san(chance.move))\(chance.games.count > 1 ? ", \(chance.games.count) times" : "")")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
    }
}

struct ChanceView: View {
    @Environment(AppModel.self) private var model
    let chance: MissedChance
    @State private var session: PuzzleSession?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Punish \(chance.path.dropLast().map { $0 }.position.san(chance.path.last!)) with \(chance.position.san(chance.verdict.best))").font(.title2.bold())
                    Text("You had a \(Int(Verdict.winChance(chance.verdict.bestScore).rounded()))% winning chance").foregroundStyle(.secondary)
                }
                CompareView(position: chance.position, path: chance.path, played: chance.move, better: chance.verdict.best)
                if let url = URL(string: chance.games[0]) { Link("Latest game on chess.com", destination: url).frame(minHeight: 44) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            PractiseButton(title: "Practise this position") { session = PuzzleSession(model: model, side: chance.side, puzzles: [Puzzle(chance)]) }
        }
        .navigationTitle(model.book.name(of: chance.path)?.family ?? "Opening")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .fullScreenCover(item: $session) { PuzzleView(session: $0) }
    }
}

// MARK: Hesitations

private func duration(_ seconds: Double) -> String {
    seconds < 90 ? "\(Int(seconds.rounded())) s" : String(format: "%.1f min", seconds / 60)
}

struct HesitationsView: View {
    @Environment(AppModel.self) private var model
    @State private var side = Side.white

    var body: some View {
        let shown = model.hesitations.filter { $0.side == side }
        List {
            Section {
                ForEach(shown) { item in
                    NavigationLink(value: item) {
                        HStack(spacing: 14) {
                            BoardView(position: item.position, side: item.side, lastMove: item.path.last).frame(width: 84)
                            VStack(alignment: .leading, spacing: 4) {
                                Text("\(duration(item.seconds)) for move \(item.path.count / 2 + 1)").font(.headline)
                                Text(model.book.name(of: item.path)?.family ?? "Opening").font(.subheadline).lineLimit(1)
                                Text("\(counted(item.games, "game")), \(item.choices == 1 ? "always \(item.position.san(item.usual))" : "\(item.choices) different moves")").font(.subheadline).foregroundStyle(.secondary)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
            } header: {
                if !shown.isEmpty { Text("Most time spent first") }
            }
        }
        .overlay {
            if shown.isEmpty { ContentUnavailableView("No hesitation", systemImage: "checkmark.circle", description: Text("You play your \(side.name) openings quickly.")) }
        }
        .navigationTitle("Where you hesitate")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
        .onAppear { if shown.isEmpty { side = side.other } }
    }
}

struct HesitationView: View {
    @Environment(AppModel.self) private var model
    let hesitation: Hesitation
    @State private var best: Move?
    @State private var verdict: Verdict?
    @State private var playOn: PlayOnSession?

    /// The repertoire's answer, or the engine's favourite.
    private var answer: Move? { model.repertoire(hesitation.side).answers(at: hesitation.position.key).first?.move ?? best }

    var body: some View {
        let position = hesitation.position
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if let answer {
                    let isKnown = model.repertoire(hesitation.side).contains(answer, at: position.key)
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Play \(position.san(answer))").font(.title2.bold())
                        Text("You usually think \(duration(hesitation.seconds)) here").foregroundStyle(.secondary)
                    }
                    CompareView(position: position, path: hesitation.path, played: nil, better: answer)
                    if hesitation.usual == answer {
                        Text("It's also what you play most often, so you can trust it.").foregroundStyle(.secondary)
                    } else if let verdict, verdict.cost < Puzzle.tolerance {
                        Text("Your usual \(position.san(hesitation.usual)) is fine too. Pick one and stick to it.").foregroundStyle(.secondary)
                    }
                    if !isKnown {
                        Button("Add \(position.san(answer)) to repertoire", systemImage: "bookmark") { model.add(hesitation.path + [answer], to: hesitation.side) }
                            .buttonStyle(.glass)
                    }
                } else {
                    BoardView(position: position, side: hesitation.side, lastMove: hesitation.path.last)
                    HStack(spacing: 10) {
                        ProgressView()
                        Text("Looking for the best move").foregroundStyle(.secondary)
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            PractiseButton(title: "Play on from here") {
                playOn = PlayOnSession(model: model, side: hesitation.side, starts: ["": [hesitation.path]])
            }
        }
        .navigationTitle(model.book.name(of: hesitation.path)?.family ?? "Opening")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .task {
            best = await model.suggest(for: hesitation.position).first?.move
            verdict = await model.verdict(on: hesitation.usual, in: hesitation.position)
        }
        .fullScreenCover(item: $playOn) { PlayOnView(session: $0) }
    }
}
