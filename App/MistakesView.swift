import SwiftUI

struct MistakesView: View {
    private enum Page: String, CaseIterable { case moves = "Moves", games = "Games" }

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
            .navigationDestination(for: Lesson.self) { LessonView(lesson: $0) }
            .navigationDestination(for: Finding.self) { finding in
                switch finding {
                case .chances: ChancesView()
                case .hesitations: HesitationsView()
                case .weakOpenings: WeakOpeningsView()
                }
            }
            .navigationDestination(for: GameReview.self) { ReviewView(review: $0) }
            .navigationDestination(for: MissedChance.self) { ChanceView(chance: $0) }
            .navigationDestination(for: Hesitation.self) { HesitationView(hesitation: $0) }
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
                let learned = model.lessons.filter { $0.isLearned(model.puzzleRecords) }
                Section {
                    ForEach(model.lessons.filter { !learned.contains($0) }) { lesson in
                        NavigationLink(value: lesson) { LessonRow(lesson: lesson, isLearned: false) }
                    }
                } header: {
                    if model.unchecked > 0 {
                        HStack(spacing: 8) {
                            ProgressView()
                            Text("Checking \(counted(model.unchecked, "more move"))")
                        }
                    } else if learned.count < model.lessons.count {
                        Text("Costliest first, from \(counted(model.gameCount, "game"))")
                    }
                }
                if !learned.isEmpty {
                    Section("Practised, and not repeated since") {
                        ForEach(learned) { lesson in
                            NavigationLink(value: lesson) { LessonRow(lesson: lesson, isLearned: true) }
                        }
                    }
                }
                if !model.chances.isEmpty || !model.hesitations.isEmpty || !model.weakOpenings.isEmpty {
                    Section("Also in your games") {
                        if !model.chances.isEmpty {
                            NavigationLink(value: Finding.chances) { FindingRow(title: "Missed chances", icon: "scope", count: model.chances.count) }
                        }
                        if !model.hesitations.isEmpty {
                            NavigationLink(value: Finding.hesitations) { FindingRow(title: "Where you hesitate", icon: "hourglass", count: model.hesitations.count) }
                        }
                        if !model.weakOpenings.isEmpty {
                            NavigationLink(value: Finding.weakOpenings) { FindingRow(title: "Weak openings", icon: "chart.line.downtrend.xyaxis", count: model.weakOpenings.count) }
                        }
                    }
                }
            case .games:
                Section {
                    ForEach(model.reviews) { review in
                        NavigationLink(value: review) { ReviewRow(review: review) }
                    }
                } header: {
                    if model.unreviewed > 0 {
                        HStack(spacing: 8) {
                            ProgressView()
                            Text("Checking \(counted(model.unreviewed, "more game"))")
                        }
                    } else {
                        Text("The first move that really hurt")
                    }
                }
            }
        }
        .overlay {
            if page == .moves, model.lessons.isEmpty, model.unchecked == 0, model.chances.isEmpty, model.hesitations.isEmpty, model.weakOpenings.isEmpty {
                ContentUnavailableView("No repeated mistakes", systemImage: "checkmark.circle", description: Text("Nothing in these games stands out."))
            }
        }
    }
}

private struct WeakOpeningsView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        List {
            Section("Below 50%, most points lost first") {
                ForEach(model.weakOpenings) { opening in
                    NavigationLink(value: Spot(side: opening.side, line: opening.path)) { OpeningRow(opening: opening) }
                }
            }
        }
        .navigationTitle("Weak openings")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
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

private struct LessonRow: View {
    let lesson: Lesson
    let isLearned: Bool

    var body: some View {
        let habit = lesson.main.habit
        HStack(spacing: 14) {
            BoardView(position: habit.position, side: habit.side, arrows: [Arrow(move: habit.move, color: .loss)])
                .frame(width: 84)
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Text(habit.position.san(habit.move)).foregroundStyle(Color.loss)
                    Image(systemName: "arrow.right").font(.caption).foregroundStyle(.secondary)
                    Text(habit.position.san(lesson.main.better)).foregroundStyle(Color.win)
                    if isLearned { Image(systemName: "checkmark.seal.fill").foregroundStyle(.tint) }
                }
                .font(.headline)
                Text(lesson.opening).font(.subheadline).lineLimit(2)
                Text(detail).font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
    }

    private var detail: String {
        let tally = lesson.tally
        let times = tally.total == 1 ? "Once" : "\(tally.total) times"
        let places = lesson.mistakes.count == 1 ? "" : " in \(lesson.mistakes.count) positions"
        return "\(times)\(places), scoring \(tally.percent)"
    }
}

/// One repeated mistake: why it is wrong, and practice in every position where it happened.
struct LessonView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    let lesson: Lesson
    /// Which of the lesson's positions is shown.
    @State private var index = 0
    @State private var session: PuzzleSession?
    @State private var explored: Spot?

    var body: some View {
        let mistake = lesson.mistakes[index], habit = mistake.habit
        let playedName = habit.position.san(habit.move), betterName = habit.position.san(mistake.better)
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Play \(betterName), not \(playedName)").font(.title2.bold())
                    Text("\(counted(habit.tally.total, "game")), scoring \(habit.tally.percent)").foregroundStyle(.secondary)
                }
                if lesson.mistakes.count > 1 { pager }
                CompareView(position: habit.position, path: habit.path, played: habit.move, better: mistake.better, note: model.playableNote(habit.move, better: mistake.better, in: habit.position))
                    .id(mistake.id)
                games(habit)
            }
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            Button { session = PuzzleSession(model: model, lesson: lesson) } label: {
                Text(lesson.mistakes.count == 1 ? "Practise this position" : "Practise all \(lesson.mistakes.count) positions")
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
            }
            .prominent()
            .padding(.horizontal)
            .padding(.bottom, 8)
        }
        .navigationTitle(lesson.opening)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu("More", systemImage: "ellipsis") {
                    Button("Open in tree", systemImage: "arrow.triangle.branch") { explored = Spot(side: habit.side, line: habit.path) }
                    Button("Add \(betterName) to repertoire", systemImage: "bookmark") { model.add(habit.path + [mistake.better], to: habit.side) }
                    Button("Keep playing \(playedName)", systemImage: "hand.thumbsup") {
                        for item in lesson.mistakes { model.add(item.habit.path + [item.habit.move], to: item.habit.side) }
                        dismiss()
                    }
                }
            }
        }
        .navigationDestination(item: $explored) { ExplorerView(side: $0.side, line: $0.line) }
        .fullScreenCover(item: $session) { PuzzleView(session: $0) }
    }

    private var pager: some View {
        HStack {
            Button("Previous", systemImage: "chevron.left") { index -= 1 }.disabled(index == 0)
            Text("Position \(index + 1) of \(lesson.mistakes.count)").font(.subheadline).monospacedDigit()
            Button("Next", systemImage: "chevron.right") { index += 1 }.disabled(index == lesson.mistakes.count - 1)
        }
        .labelStyle(.iconOnly)
        .buttonStyle(.glass)
    }

    private func games(_ habit: Habit) -> some View {
        let all = model.tree(habit.side).games
        let recent = habit.games.suffix(10).reversed().filter(all.indices.contains)
        return DisclosureGroup("Your games") {
            VStack(spacing: 0) {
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
                                Text(game.date, format: .dateTime.day().month().year()).foregroundStyle(Color.secondary)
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
}
