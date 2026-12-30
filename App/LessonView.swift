import SwiftUI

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
        .night()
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

/// An opponent's mistake that the player let go: how to punish it.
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
        .night()
        .navigationTitle(model.book.name(of: chance.path)?.family ?? "Opening")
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
