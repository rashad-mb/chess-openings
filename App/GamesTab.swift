import SwiftUI

/// The latest games and how their openings went. A tap takes the game to the board.
struct GamesTab: View {
    /// Leads back to the tree.
    let onBack: () -> Void
    private enum Filter: String, CaseIterable { case all = "All", mistakes = "Went wrong", clean = "Clean" }

    @Environment(AppModel.self) private var model
    @State private var filter = Filter.all
    @State private var showsStrictness = false

    var body: some View {
        VStack(spacing: 0) {
            TopRow(back: onBack) {
                Segments(options: Filter.allCases.map { ($0, $0.rawValue) }, selection: $filter)
                Button("Strictness", systemImage: "slider.horizontal.3") { showsStrictness = true }
                    .labelStyle(.iconOnly)
                    .font(.system(size: 19, weight: .medium))
                    .foregroundStyle(Palette.theme.accent)
                    .frame(width: 40, height: 44)
                    .contentShape(.rect)
                    .buttonStyle(PressStyle())
            }
            if model.gameCount == 0 { NoGamesView() } else { list }
        }
        .sheet(isPresented: $showsStrictness) { StrictnessView() }
    }

    private var list: some View {
        let shown = model.reviews.filter { filter == .all || $0.isChecked && ($0.slip == nil) == (filter == .clean) }
        return ScrollView {
            LazyVStack(spacing: 0) {
                ForEach(shown) { review in
                    Button { model.visit(review) } label: { GameRow(review: review, repeats: model.repeats(review)) }
                        .buttonStyle(PressStyle())
                        .allowsHitTesting(review.isChecked)
                        .accessibilityIdentifier("game")
                    if review.id != shown.last?.id { Palette.theme.divider.frame(height: 1) }
                }
            }
            .background(Palette.theme.panel, in: .rect(cornerRadius: 20))
            status(isEmpty: shown.isEmpty)
        }
        .contentMargins(.horizontal, 14, for: .scrollContent)
        .contentMargins(.vertical, 6, for: .scrollContent)
        .refreshable {
            model.sync()
            while model.isSyncing, !Task.isCancelled { try? await Task.sleep(for: .milliseconds(200)) }
        }
    }

    @ViewBuilder
    private func status(isEmpty: Bool) -> some View {
        // In the list of all games, every game says so itself.
        let isChecking = model.syncError == nil && model.unreviewed > 0 && filter != .all
        if isChecking || isEmpty || model.syncError != nil {
            HStack(spacing: 10) {
                if isChecking { ProgressView().controlSize(.small) }
                Text(model.syncError ?? (isChecking ? "Checking the openings" : filter == .clean ? "No clean openings lately" : "No mistakes in your latest openings"))
            }
            .font(.system(size: 15, weight: .semibold))
            .foregroundStyle(Palette.theme.dim)
            .padding(20)
            .frame(maxWidth: .infinity)
        }
    }
}

private struct GameRow: View {
    let review: GameReview
    let repeats: Int

    var body: some View {
        let theme = Palette.theme, slip = review.slip, position = review.path.position
        HStack(spacing: 14) {
            HStack(spacing: 5) {
                EvaluationBar(whiteChance: review.whiteChance, side: review.side, width: 7)
                BoardView(position: position, side: review.side, arrows: slip.map { [Arrow(move: $0.move, color: theme.bad)] } ?? [])
                    .frame(width: 84)
                    .allowsHitTesting(false)
            }
            .frame(height: 84)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 9) {
                    Text(!review.isChecked ? "Not checked yet" : slip.map { position.pretty($0.move) } ?? "Clean opening")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(!review.isChecked ? theme.dim : slip == nil ? theme.good : theme.bad)
                    if repeats > 1 {
                        Text("Same mistake \(repeats)×")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(theme.bad)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 2)
                            .background(theme.mark, in: .rect(cornerRadius: 10))
                    }
                }
                Text(review.opening)
                Text("\(result), \(day(review.date))").foregroundStyle(theme.dim)
            }
            .font(.system(size: 15))
            .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 13)
        .contentShape(.rect)
    }

    private var result: String { review.outcome == .win ? "Won" : review.outcome == .loss ? "Lost" : "Drew" }
}

/// "30 December", with the year when it's another one.
private func day(_ date: Date) -> String {
    let isThisYear = Calendar.current.isDate(date, equalTo: .now, toGranularity: .year)
    let style = Date.FormatStyle(locale: Locale(identifier: "en_GB")).day().month(.wide)
    return date.formatted(isThisYear ? style : style.year())
}

/// "Today, 20:13", or the day.
func moment(_ date: Date) -> String {
    if !Calendar.current.isDateInToday(date) { return day(date) }
    return "Today, " + date.formatted(Date.FormatStyle(locale: Locale(identifier: "en_GB")).hour(.twoDigits(amPM: .omitted)).minute())
}

/// Sets what counts as a mistake. The list behind it follows at once.
private struct StrictnessView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let level = Binding { Double(model.strictness.rawValue) } set: { value in
            // The slider also reports values that haven't changed.
            if let new = Strictness(rawValue: Int(value.rounded())), new != model.strictness { model.strictness = new }
        }
        VStack(alignment: .leading, spacing: 14) {
            Text("Strictness").font(.title2.bold())
            Slider(value: level, in: 0...Double(Strictness.allCases.count - 1), step: 1) { Text("Strictness") }
                .accessibilityValue(model.strictness.name)
            HStack {
                ForEach([Strictness.allCases.first!, Strictness.allCases.last!], id: \.self) { end in
                    if end != Strictness.allCases.first { Spacer() }
                    Text(end.name).foregroundStyle(end == model.strictness ? Palette.theme.accent : Palette.theme.text)
                }
            }
            .font(.system(size: 15, weight: .semibold))
            .accessibilityHidden(true)
            Text(model.strictness.explanation).foregroundStyle(Palette.theme.dim).fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(24)
        .foregroundStyle(Palette.theme.text)
        .tint(Palette.theme.accent)
        .presentationDetents([.height(250)])
        .presentationBackground(Palette.theme.panel)
        .presentationDragIndicator(.visible)
    }
}
