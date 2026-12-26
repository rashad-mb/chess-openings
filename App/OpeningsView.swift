import SwiftUI

/// What to do in an opening, in this order.
enum Step: Int, CaseIterable { case fix, lines, playOn }

/// How far a course is: one bar for each step.
struct StepBar: View {
    let step: Step

    var body: some View {
        HStack(spacing: 6) {
            ForEach(Step.allCases, id: \.self) { item in
                Capsule().fill(item.rawValue <= step.rawValue ? Color.brand : Color.gray.opacity(0.35)).frame(height: 5)
            }
        }
        .frame(width: 150)
        .accessibilityElement()
        .accessibilityLabel("Step \(step.rawValue + 1) of 3")
    }
}

// MARK: Course

/// Goes through the steps of one opening. What there is to fix is taken from when it started.
@MainActor @Observable
final class Course: Identifiable {
    enum Stage {
        case fix(PuzzleSession), lines(TrainingSession), playOn(PlayOnSession)
    }

    let plan: OpeningPlan
    private(set) var stage: Stage?

    private let model: AppModel
    /// The lines that were just played, to play on from.
    private var lines: [[Move]] = []

    /// Nil when neither the step nor a later one has anything in it.
    init?(model: AppModel, plan: OpeningPlan, from step: Step) {
        self.model = model
        self.plan = plan
        open(step)
        if stage == nil { return nil }
    }

    /// Opens a step, or the next one that has something in it.
    private func open(_ first: Step) {
        stage = nil
        for step in Step.allCases where step.rawValue >= first.rawValue && stage == nil {
            switch step {
            case .fix:
                if !plan.fixes.isEmpty {
                    stage = .fix(PuzzleSession(model: model, side: plan.side, puzzles: plan.fixes.flatMap(\.puzzles), isCourse: true))
                }
            case .lines:
                if model.repertoire(plan.side).isEmpty, model.unchecked == 0 { model.buildRepertoire(plan.side) }
                lines = model.linesToPlay(plan.side, plan.name, through: Set(plan.fixes.flatMap(\.puzzles).map(\.position.key)))
                if !lines.isEmpty { stage = .lines(TrainingSession(model: model, side: plan.side, lines: lines)) }
            case .playOn:
                let ends = lines.filter { $0.count >= 6 && !$0.position.legalMoves().isEmpty }
                let starts = ends.isEmpty ? model.starts(plan) : ends
                if !starts.isEmpty { stage = .playOn(PlayOnSession(model: model, side: plan.side, starts: [plan.name: starts])) }
            }
        }
    }

    /// Goes on to the next step. Returns false when there is none.
    func goOn() -> Bool {
        switch stage {
        case .fix: open(.lines)
        case .lines: open(.playOn)
        case .playOn, nil: stage = nil
        }
        return stage != nil
    }
}

private extension AppModel {
    /// Where to play on in an opening.
    func starts(_ plan: OpeningPlan) -> [[Move]] { playOnStarts(plan.side)[plan.name] ?? frequentStarts(plan.side)[plan.name] ?? [] }
}

struct CourseView: View {
    @Environment(\.dismiss) private var dismiss
    @State var course: Course

    var body: some View {
        switch course.stage {
        case .fix(let session): PuzzleView(session: session, onDone: goOn)
        case .lines(let session): TrainingView(session: session, onDone: goOn)
        case .playOn(let session): PlayOnView(session: session, course: course.plan.name)
        case nil: Color.clear
        }
    }

    private func goOn() { if !course.goOn() { dismiss() } }
}

// MARK: Openings

/// Links to an opening.
struct PlanLink: Hashable {
    let side: Side
    let name: String
}

/// Links to the saved lines of an opening.
struct LinesLink: Hashable {
    let side: Side
    let name: String
}

/// The opening to work on next, and the ones after it.
struct OpeningsView: View {
    @Environment(AppModel.self) private var model
    @State private var side = Side.white
    @State private var showsAll = false
    @State private var path = NavigationPath()

    var body: some View {
        NavigationStack(path: $path) {
            Group {
                if model.gameCount == 0 {
                    NoGamesView()
                } else if let plans = model.plans[side], let first = plans.first {
                    list(first, Array(plans.dropFirst()))
                } else {
                    ContentUnavailableView("No games with \(side.name)", systemImage: "book", description: Text("Try a longer period."))
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .mainToolbar()
            .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
            .navigationDestination(for: PlanLink.self) { PlanView(side: $0.side, name: $0.name, path: $path) }
            .navigationDestination(for: LinesLink.self) { LinesView(side: $0.side, name: $0.name) }
            .navigationDestination(for: Lesson.self) { LessonView(lesson: $0) }
            .navigationDestination(for: MissedChance.self) { ChanceView(chance: $0) }
            .navigationDestination(for: Spot.self) { ExplorerView(side: $0.side, line: $0.line) }
        }
    }

    private func list(_ first: OpeningPlan, _ rest: [OpeningPlan]) -> some View {
        let common = rest.filter { !$0.fixes.isEmpty || $0.tally.total >= model.commonGames(side) }
        let shown = showsAll ? rest : Array(common.prefix(4))
        return List {
            if let error = model.syncError {
                Label(error, systemImage: "wifi.exclamationmark").foregroundStyle(.secondary)
            }
            Section {
                nextUp(first)
            } header: {
                VStack(alignment: .leading, spacing: 8) {
                    if model.unchecked > 0 {
                        HStack(spacing: 8) {
                            ProgressView()
                            Text("Checking \(counted(model.unchecked, "more move"))").font(.subheadline)
                        }
                    }
                    Text(first.fixes.isEmpty ? "Keep it fresh" : "Work on this next").font(.title2.bold()).foregroundStyle(Color.primary)
                }
                .textCase(nil)
            }
            if !shown.isEmpty {
                Section("Then these") {
                    ForEach(shown, id: \.name) { plan in
                        NavigationLink(value: PlanLink(side: side, name: plan.name)) { row(plan) }
                    }
                }
            }
            if showsAll || rest.count > shown.count {
                Section {
                    Button(showsAll ? "Show fewer" : "All \(side.name) openings") { withAnimation { showsAll.toggle() } }
                }
            }
        }
    }

    private func nextUp(_ plan: OpeningPlan) -> some View {
        Button { path.append(PlanLink(side: side, name: plan.name)) } label: {
            VStack(spacing: 16) {
                HStack(spacing: 16) {
                    Group {
                        if let fix = plan.fixes.first { FixBoard(fix: fix) } else { BoardView(position: plan.path.position, side: side) }
                    }
                    .frame(width: 132)
                    VStack(alignment: .leading, spacing: 6) {
                        Text(plan.name).font(.title3.bold()).foregroundStyle(Color.primary)
                        Text(summary(plan)).foregroundStyle(Color.secondary)
                    }
                    .multilineTextAlignment(.leading)
                    Spacer(minLength: 0)
                }
                Text("Start")
                    .font(.headline)
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 13)
                    .background(Color.button, in: .capsule)
            }
            .padding(.vertical, 8)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    private func summary(_ plan: OpeningPlan) -> String {
        switch plan.fixes.count {
        case 0: "Nothing goes wrong here repeatedly."
        case 1: "One mistake costs you the most points here."
        case 2: "Two mistakes cost you the most points here."
        default: "Three mistakes cost you the most points here."
        }
    }

    private func row(_ plan: OpeningPlan) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(plan.name).font(.headline)
                Text(plan.fixes.isEmpty ? "Nothing repeated lately" : "\(counted(plan.fixes.count, "mistake")) to fix")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            Spacer()
            if plan.fixes.isEmpty { Image(systemName: "checkmark").foregroundStyle(.tint) }
        }
        .padding(.vertical, 4)
    }
}

/// The position with what goes wrong in it.
private struct FixBoard: View {
    let fix: Fix

    var body: some View {
        let puzzle = fix.puzzle
        BoardView(position: puzzle.position, side: puzzle.side, arrows: arrow(puzzle).map { [$0] } ?? [])
    }

    private func arrow(_ puzzle: Puzzle) -> Arrow? {
        if let mistake = puzzle.mistake { return Arrow(move: mistake, color: .loss) }
        return puzzle.path.last.map { Arrow(move: $0, color: .orange) }
    }
}

// MARK: One opening

/// One opening: its three steps, from top to bottom.
struct PlanView: View {
    @Environment(AppModel.self) private var model
    let side: Side
    let name: String
    /// Every screen from here on has to go through the path. A screen pushed in any other way can't open links itself:
    /// the stack puts itself back to what the path says.
    @Binding var path: NavigationPath
    @State private var course: Course?

    var body: some View {
        Group {
            // A mistake can move to another opening when more games come in.
            if let plan = model.plan(side, name) {
                steps(plan)
            } else {
                ContentUnavailableView("Nothing here any more", systemImage: "checkmark.circle")
            }
        }
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .fullScreenCover(item: $course) { CourseView(course: $0) }
    }

    private func start(_ plan: OpeningPlan, _ step: Step) { course = Course(model: model, plan: plan, from: step) }

    private func steps(_ plan: OpeningPlan) -> some View {
        let fixes = plan.fixes
        let lines = model.linesToPlay(side, name)
        let canBuild = model.repertoire(side).isEmpty && model.unchecked == 0
        let starts = model.starts(plan)
        return ScrollView {
            VStack(spacing: 16) {
                VStack(alignment: .leading, spacing: 14) {
                    header(1, "Fix your mistakes", fixText(fixes.count), isDone: fixes.isEmpty, action: fixes.isEmpty ? nil : { start(plan, .fix) })
                    if !fixes.isEmpty {
                        HStack(alignment: .top, spacing: 14) {
                            ForEach(fixes, id: \.puzzle.id) { cell($0) }
                            // Boards keep their size when there are fewer.
                            ForEach(fixes.count..<OpeningPlan.fixes, id: \.self) { _ in Color.clear.frame(maxWidth: .infinity, maxHeight: 1) }
                        }
                    }
                }
                .card()
                header(
                    2, lines.count > 1 ? "Play your lines" : "Play your line", lineText(!lines.isEmpty, !fixes.isEmpty),
                    action: lines.isEmpty && !canBuild ? nil : { start(plan, .lines) })
                    .card()
                header(
                    3, "Play on", starts.isEmpty ? "Needs a few more games" : "The line ends. Find \(PlayOn.moves) good moves on your own.",
                    action: starts.isEmpty ? nil : { start(plan, .playOn) })
                    .card()
            }
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            PractiseButton(title: "Start") { start(plan, .fix) }
                .disabled(fixes.isEmpty && lines.isEmpty && starts.isEmpty)
        }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu("More", systemImage: "ellipsis") {
                    Button("Edit lines", systemImage: "list.bullet") { path.append(LinesLink(side: side, name: name)) }
                    Button("Open in tree", systemImage: "arrow.triangle.branch") { path.append(Spot(side: side, line: plan.path)) }
                }
            }
        }
    }

    private func fixText(_ count: Int) -> String {
        switch count {
        case 0: "Nothing goes wrong here repeatedly"
        case 1: "The one that costs you the most"
        case 2: "The two that cost you the most"
        default: "The three that cost you the most"
        }
    }

    private func lineText(_ hasLines: Bool, _ hasFixes: Bool) -> String {
        if hasLines { return hasFixes ? "Up to move 12, starting with those your mistakes happen in" : "The ones you get most, up to move 12" }
        if !model.repertoire(side).isEmpty { return "No lines saved here yet. Add them under Edit lines." }
        return model.unchecked > 0 ? "Ready when your moves are checked" : "Made from the moves you already play"
    }

    private func header(_ number: Int, _ title: String, _ text: String, isDone: Bool = false, action: (() -> Void)?) -> some View {
        Button { action?() } label: {
            HStack(spacing: 12) {
                ZStack {
                    Circle().fill(number == 1 && !isDone ? Color.brand : Color.gray.opacity(0.3))
                    if isDone {
                        Image(systemName: "checkmark").foregroundStyle(Color.brand)
                    } else {
                        Text("\(number)").foregroundStyle(number == 1 ? Color.black : Color.white)
                    }
                }
                .font(.subheadline.bold())
                .frame(width: 32, height: 32)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.headline).foregroundStyle(Color.primary)
                    Text(text).font(.subheadline).foregroundStyle(Color.secondary)
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                if action != nil { Image(systemName: "chevron.right").font(.footnote.bold()).foregroundStyle(.tertiary) }
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .allowsHitTesting(action != nil)
    }

    @ViewBuilder
    private func cell(_ fix: Fix) -> some View {
        switch fix.source {
        case .repeated(let lesson): NavigationLink(value: lesson) { label(fix) }.buttonStyle(.plain)
        case .missed(let chance): NavigationLink(value: chance) { label(fix) }.buttonStyle(.plain)
        case .unanswered: NavigationLink(value: Spot(side: side, line: fix.puzzle.path)) { label(fix) }.buttonStyle(.plain)
        }
    }

    private func label(_ fix: Fix) -> some View {
        let words = words(fix)
        return VStack(alignment: .leading, spacing: 4) {
            FixBoard(fix: fix)
            Text(words.title).font(.subheadline.bold())
            Text(words.detail).font(.caption).foregroundStyle(.secondary)
        }
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(.rect)
    }

    private func words(_ fix: Fix) -> (title: String, detail: String) {
        let puzzle = fix.puzzle
        let last = puzzle.path.last.map { Array(puzzle.path.dropLast()).position.san($0) } ?? ""
        switch fix.source {
        case .repeated: return (puzzle.mistake.map(puzzle.position.san) ?? "", times(fix.count))
        case .missed: return ("After \(last)", "Chance missed \(times(fix.count).lowercased())")
        case .unanswered(let gap): return ("Against \(last)", "\(counted(fix.count, "game")), \(gap.tally.percent) score")
        }
    }

    private func times(_ n: Int) -> String { n == 1 ? "Once" : "\(n) times" }
}

extension View {
    /// Looks like a section of a list.
    func card() -> some View {
        frame(maxWidth: .infinity, alignment: .leading)
            .padding()
            .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 24))
    }
}

// MARK: Lines

/// The saved lines of one opening, to look at and change.
struct LinesView: View {
    @Environment(AppModel.self) private var model
    let side: Side
    let name: String

    var body: some View {
        let repertoire = model.repertoire(side)
        let lines = model.openings(side).first { $0.name == name }?.lines ?? []
        let gaps = repertoire.gaps(in: model.tree(side), minimum: model.commonGames(side)).filter { model.book.name(of: $0.path)?.family == name }
        List {
            Section {
                NavigationLink("Browse and add moves", value: Spot(side: side, line: model.plan(side, name)?.path ?? []))
                if repertoire.isEmpty, model.unchecked == 0 {
                    Button("Build \(side.name) lines from my games") { model.buildRepertoire(side) }
                }
            }
            ExtendSection(side: side)
            if !gaps.isEmpty {
                Section("Replies you have no answer to") {
                    ForEach(gaps.prefix(8)) { gap in
                        NavigationLink(value: Spot(side: side, line: gap.path)) {
                            LineRow(
                                line: gap.path, side: side, title: LineRow.lastMove(gap.path),
                                subtitle: model.book.name(of: gap.path)?.name ?? "Opening",
                                detail: "\(counted(gap.tally.total, "game")), scoring \(gap.tally.percent)")
                        }
                    }
                }
            }
            if !lines.isEmpty {
                Section("Your lines") {
                    ForEach(lines, id: \.self) { line in
                        NavigationLink(value: Spot(side: side, line: line)) {
                            LineRow(
                                line: line, side: side, title: variation(line), subtitle: "Up to \(LineRow.lastMove(line))",
                                detail: line.count < Repertoire.depth - 1 && !repertoire.answers(at: line.position.key).isEmpty
                                    ? "Then joins another line" : counted(repertoire.answers(in: line).count, "move"))
                        }
                    }
                }
            }
        }
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
    }

    private func variation(_ line: [Move]) -> String {
        guard let full = model.book.name(of: line)?.name, full != name else { return "Main line" }
        return full.dropFirst(name.count).trimmingCharacters(in: .init(charactersIn: ": "))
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
                    Button("Extend \(counted(short, "\(side.name) line")) to move 12", systemImage: "arrow.right.to.line") { model.extendLines(side) }
                } footer: {
                    Text("Also adds the other move orders your opponents use.")
                }
            }
        }
    }
}
