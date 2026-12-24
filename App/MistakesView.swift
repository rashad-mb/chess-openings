import SwiftUI

struct MistakesView: View {
    private enum Page: String, CaseIterable { case moves = "Moves", openings = "Openings" }

    @Environment(AppModel.self) private var model
    @State private var page = Page.moves

    var body: some View {
        NavigationStack {
            Group {
                if model.gameCount == 0 { NoGamesView() } else { list }
            }
            .navigationBarTitleDisplayMode(.inline)
            .mainToolbar()
            .toolbar {
                ToolbarItem(placement: .principal) {
                    Picker("Show", selection: $page) {
                        ForEach(Page.allCases, id: \.self) { Text($0.rawValue) }
                    }
                    .pickerStyle(.segmented)
                    .frame(maxWidth: 200)
                }
            }
            .navigationDestination(for: Mistake.self) { MistakeView(mistake: $0) }
            .navigationDestination(for: Spot.self) { ExplorerView(side: $0.side, line: $0.line) }
        }
    }

    private var list: some View {
        List {
            if let error = model.syncError {
                Label(error, systemImage: "wifi.exclamationmark").foregroundStyle(.secondary)
            }
            switch page {
            case .moves:
                Section {
                    ForEach(model.mistakes) { mistake in
                        NavigationLink(value: mistake) { MistakeRow(mistake: mistake) }
                    }
                } header: {
                    if model.unchecked > 0 {
                        HStack(spacing: 8) {
                            ProgressView()
                            Text("Checking \(counted(model.unchecked, "more move"))")
                        }
                    } else if !model.mistakes.isEmpty {
                        Text("Costliest first, from \(counted(model.gameCount, "game"))")
                    }
                }
            case .openings:
                Section {
                    ForEach(model.weakOpenings) { opening in
                        NavigationLink(value: Spot(side: opening.side, line: opening.path)) { OpeningRow(opening: opening) }
                    }
                } header: {
                    if !model.weakOpenings.isEmpty { Text("Below 50%, most points lost first") }
                }
            }
        }
        .overlay {
            if page == .moves, model.mistakes.isEmpty, model.unchecked == 0 {
                ContentUnavailableView("No repeated mistakes", systemImage: "checkmark.circle", description: Text("Nothing in these games stands out."))
            } else if page == .openings, model.weakOpenings.isEmpty {
                ContentUnavailableView("No weak openings", systemImage: "checkmark.circle", description: Text("You score 50% or better in every opening you play often."))
            }
        }
    }
}

private struct OpeningRow: View {
    let opening: OpeningResult

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                SideDot(side: opening.side)
                Text(opening.name).font(.headline).lineLimit(1)
                Spacer()
                Text(opening.tally.percent).font(.headline).monospacedDigit()
            }
            ResultBar(tally: opening.tally)
            Text(counted(opening.tally.total, "game")).font(.subheadline).foregroundStyle(.secondary)
        }
        .padding(.vertical, 4)
    }
}

private struct MistakeRow: View {
    @Environment(AppModel.self) private var model
    let mistake: Mistake

    var body: some View {
        let habit = mistake.habit
        HStack(spacing: 14) {
            BoardView(position: habit.position, side: habit.side, arrows: [Arrow(move: habit.move, color: .loss)])
                .frame(width: 84)
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(habit.position.san(habit.move)).foregroundStyle(Color.loss)
                    Image(systemName: "arrow.right").font(.caption).foregroundStyle(.secondary)
                    Text(habit.position.san(mistake.better)).foregroundStyle(Color.win)
                }
                .font(.headline)
                Text(model.book.name(of: habit.path)?.name ?? "Opening").font(.subheadline).lineLimit(2)
                Text(detail).font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
    }

    private var detail: String {
        let tally = mistake.habit.tally
        let times = tally.total == 1 ? "Once" : "\(tally.total) times"
        switch mistake.reason {
        case .badMove: return "\(times), scoring \(tally.percent)"
        case .leftRepertoire: return "\(times), left your repertoire"
        }
    }
}

struct MistakeView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let mistake: Mistake
    @State private var isTraining = false

    var body: some View {
        let habit = mistake.habit
        let played = habit.position.san(habit.move), better = habit.position.san(mistake.better)
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                BoardView(
                    position: habit.position, side: habit.side, lastMove: habit.path.last,
                    arrows: [Arrow(move: habit.move, color: .loss), Arrow(move: mistake.better, color: .win)])
                VStack(alignment: .leading, spacing: 6) {
                    Text("Play \(better), not \(played)").font(.title2.bold())
                    Text(explanation(better)).foregroundStyle(.secondary)
                    if !habit.path.isEmpty { Text(habit.path.notation).font(.subheadline).foregroundStyle(.secondary) }
                }
                Button {
                    model.add(habit.path + [mistake.better], to: habit.side)
                    isTraining = true
                } label: {
                    Text("Practise \(better)").frame(maxWidth: .infinity).padding(.vertical, 6)
                }
                .buttonStyle(.glassProminent)
                HStack {
                    NavigationLink(value: Spot(side: habit.side, line: habit.path)) {
                        Text("Open in tree").frame(maxWidth: .infinity).padding(.vertical, 4)
                    }
                    Button {
                        model.add(habit.path + [habit.move], to: habit.side)
                        dismiss()
                    } label: {
                        Text("Keep \(played)").frame(maxWidth: .infinity).padding(.vertical, 4)
                    }
                }
                .buttonStyle(.glass)
                games
            }
            .padding()
        }
        .navigationTitle(model.book.name(of: habit.path)?.family ?? "Mistake")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .fullScreenCover(isPresented: $isTraining) {
            TrainingView(session: TrainingSession(model: model, side: habit.side, line: habit.path + [mistake.better]))
        }
    }

    private func explanation(_ better: String) -> String {
        let habit = mistake.habit
        let times = habit.tally.total == 1 ? "once" : "\(habit.tally.total) times"
        let result = "You played it \(times) and scored \(habit.tally.percent)."
        switch mistake.reason {
        case .badMove(let verdict):
            let side = habit.side
            return "\(result) The engine gives \(evaluation(verdict.playedScore, mover: side)), against \(evaluation(verdict.bestScore, mover: side)) after \(better)."
        case .leftRepertoire:
            return "\(result) Your repertoire has \(better) here."
        }
    }

    private var games: some View {
        let all = model.tree(mistake.habit.side).games
        let recent = mistake.habit.games.suffix(10).reversed().filter(all.indices.contains)
        return VStack(alignment: .leading, spacing: 0) {
            Text("Latest games").font(.headline).padding(.top, 8)
            ForEach(recent, id: \.self) { index in
                let game = all[index]
                if let url = URL(string: game.url) {
                    Link(destination: url) {
                        HStack {
                            Text(game.outcome == .win ? "Won" : game.outcome == .loss ? "Lost" : "Drew")
                                .foregroundStyle(game.outcome == .win ? Color.win : game.outcome == .loss ? Color.loss : Color.secondary)
                                .frame(width: 48, alignment: .leading)
                            Text(game.opponent).foregroundStyle(Color.primary).lineLimit(1)
                            Spacer()
                            Text(game.date, format: .dateTime.day().month().year()).foregroundStyle(.secondary)
                        }
                        .font(.subheadline)
                        .frame(minHeight: 44)
                    }
                    Divider()
                }
            }
        }
    }
}
