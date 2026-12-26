import SwiftUI

// MARK: Status

private extension OpeningLine.Status {
    /// From what is learned to what is not.
    static let shown: [OpeningLine.Status] = [.known, .shaky, .new, .missing]

    var color: Color {
        switch self {
        case .known: .win
        case .shaky: .shaky
        case .missing: .loss
        case .new: .gray
        }
    }

    var label: String {
        switch self {
        case .known: "known"
        case .shaky: "shaky"
        case .missing: "missing"
        case .new: "new"
        }
    }

    var icon: some View {
        let name = switch self {
        case .known: "checkmark.circle.fill"
        case .shaky: "exclamationmark.circle.fill"
        case .missing: "questionmark.circle"
        case .new: "circle"
        }
        return Image(systemName: name).foregroundStyle(color).accessibilityLabel(label)
    }
}

/// How many of some lines have each status.
private struct StatusCount: Identifiable {
    let status: OpeningLine.Status
    let count: Int
    var id: OpeningLine.Status { status }

    static func of(_ lines: [OpeningLine]) -> [StatusCount] {
        OpeningLine.Status.shown.map { status in StatusCount(status: status, count: lines.filter { $0.status == status }.count) }
            .filter { $0.count > 0 }
    }
}

/// How many of the lines are known, shaky, new and missing. Lines without an answer are only an outline.
private struct StatusBar: View {
    let lines: [OpeningLine]

    var body: some View {
        let counts = StatusCount.of(lines)
        GeometryReader { space in
            let width = space.size.width - CGFloat(counts.count - 1) * 3
            HStack(spacing: 3) {
                ForEach(counts) { item in
                    Group {
                        switch item.status {
                        case .missing: Capsule().strokeBorder(item.status.color, style: StrokeStyle(lineWidth: 1.5, dash: [4, 3]))
                        case .new: Capsule().fill(Color.gray.opacity(0.35))
                        default: Capsule().fill(item.status.color)
                        }
                    }
                    .frame(width: max(0, width * CGFloat(item.count) / CGFloat(max(1, lines.count))))
                }
            }
        }
        .frame(height: 8)
        .accessibilityHidden(true)
    }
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

/// All openings of one color with how well the player knows them, those with the most to gain first.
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
                } else if let plans = model.plans[side], !plans.isEmpty {
                    // A mistake can belong to an opening that no game or line ends in.
                    list(plans.filter { $0.tally.total > 0 || !model.lines(side, $0.name).isEmpty })
                } else {
                    ContentUnavailableView("No games with \(side.name)", systemImage: "book", description: Text("Try a longer period."))
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .mainToolbar()
            .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
            .navigationDestination(for: PlanLink.self) { OpeningView(side: $0.side, name: $0.name, path: $path) }
            .navigationDestination(for: LinesLink.self) { LinesView(side: $0.side, name: $0.name) }
            .navigationDestination(for: Lesson.self) { LessonView(lesson: $0) }
            .navigationDestination(for: MissedChance.self) { ChanceView(chance: $0) }
            .navigationDestination(for: Spot.self) { ExplorerView(side: $0.side, line: $0.line) }
        }
    }

    private func list(_ plans: [OpeningPlan]) -> some View {
        let frequent = plans.filter { !$0.fixes.isEmpty || $0.tally.total >= model.commonGames(side) }
        let common = Array((frequent.isEmpty ? plans : frequent).prefix(6))
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 12) {
                if let error = model.syncError {
                    Label(error, systemImage: "wifi.exclamationmark").foregroundStyle(.secondary)
                }
                if model.unchecked > 0 { BusyRow(text: "Checking \(counted(model.unchecked, "more move"))") }
                ExtendingRow(side: side)
                Text("Your openings").font(.title2.bold()).padding(.top, 4)
                if model.repertoire(side).isEmpty { BuildCard(side: side) }
                ForEach(showsAll ? plans : common, id: \.name) { plan in
                    NavigationLink(value: PlanLink(side: side, name: plan.name)) { row(plan) }.buttonStyle(.plain)
                }
                if plans.count > common.count {
                    Button(showsAll ? "Show fewer" : "All \(side.name) openings") { withAnimation { showsAll.toggle() } }
                        .padding(.vertical, 8)
                }
            }
            .padding()
        }
    }

    private func row(_ plan: OpeningPlan) -> some View {
        let lines = model.lines(side, plan.name)
        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                Text(plan.name).font(.headline)
                Spacer(minLength: 0)
                Text(counted(plan.tally.total, "game")).font(.subheadline).foregroundStyle(.secondary)
            }
            if lines.isEmpty {
                Text("No lines yet").font(.subheadline).foregroundStyle(.secondary)
            } else {
                StatusBar(lines: lines)
                Text(StatusCount.of(lines).map { "\($0.count) \($0.status.label)" }.joined(separator: ", "))
                    .font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .multilineTextAlignment(.leading)
        .card()
        .contentShape(.rect)
    }
}

private struct BusyRow: View {
    let text: String

    var body: some View {
        HStack(spacing: 8) {
            ProgressView()
            Text(text).font(.subheadline).foregroundStyle(.secondary)
        }
    }
}

private struct ExtendingRow: View {
    @Environment(AppModel.self) private var model
    let side: Side

    var body: some View {
        if let extending = model.extending, extending.side == side {
            BusyRow(text: "Extending your lines to move 12, \(extending.done) of \(extending.total)")
        }
    }
}

/// Shown until there are lines.
private struct BuildCard: View {
    @Environment(AppModel.self) private var model
    let side: Side

    var body: some View {
        let isReady = model.unchecked == 0
        VStack(alignment: .leading, spacing: 12) {
            Text("You have no \(side.name) lines yet").font(.headline)
            Text(isReady ? "Made from the moves you already play, with better ones where yours cost you points." : "Ready when your moves are checked.")
                .foregroundStyle(.secondary)
            Button { model.buildRepertoire(side) } label: { Text("Build my lines").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .prominent()
                .disabled(!isReady)
        }
        .card()
    }
}

// MARK: One opening

/// One opening: its lines by the moves they begin with, and practice that starts with the weakest.
struct OpeningView: View {
    @Environment(AppModel.self) private var model
    let side: Side
    let name: String
    /// Every screen from here on has to go through the path. A screen pushed in any other way can't open links itself:
    /// the stack puts itself back to what the path says.
    @Binding var path: NavigationPath
    @State private var session: TrainingSession?
    /// Groups that were opened or closed, by the moves they begin with.
    @State private var toggled: [[Move]: Bool] = [:]

    var body: some View {
        Group {
            // The last line of an opening can be removed, or belong to another when more games come in.
            if let plan = model.plan(side, name) {
                page(plan)
            } else {
                ContentUnavailableView("Nothing here any more", systemImage: "checkmark.circle")
            }
        }
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .fullScreenCover(item: $session) { TrainingView(session: $0) }
    }

    private func practise(_ lines: [OpeningLine]) { session = TrainingSession(model: model, side: side, lines: lines) }

    private func page(_ plan: OpeningPlan) -> some View {
        let lines = model.lines(side, name)
        let groups = LineGroup.of(lines, tree: model.tree(side))
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 12) {
                ExtendingRow(side: side)
                if !lines.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("\(lines.filter { $0.status == .known }.count) of \(counted(lines.count, "line")) known").font(.title3.bold())
                        StatusBar(lines: lines)
                    }
                    .padding(.horizontal, 4)
                    .padding(.bottom, 4)
                }
                if model.repertoire(side).isEmpty {
                    BuildCard(side: side)
                } else if lines.isEmpty {
                    Text("No lines here yet. You can add some under Edit lines.").foregroundStyle(.secondary)
                }
                ForEach(groups, id: \.self) { group in
                    let isOpen = toggled[group.path] ?? (group == groups.first)
                    GroupCard(group: group, isOpen: isOpen, onToggle: { withAnimation { toggled[group.path] = !isOpen } }, onPlay: { practise([$0]) })
                }
            }
            .padding()
        }
        .safeAreaInset(edge: .bottom) {
            if !lines.isEmpty { PractiseButton(title: "Practice") { practise(lines) } }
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
}

/// Lines that begin alike. A single one needs no header.
private struct GroupCard: View {
    let group: LineGroup
    let isOpen: Bool
    let onToggle: () -> Void
    let onPlay: (OpeningLine) -> Void

    private var title: String {
        // Two moves are enough to tell the groups apart.
        let names = group.heads.suffix(2).map { LineRow.lastMove(Array(group.path.prefix($0))) }.filter { !$0.isEmpty }
        return names.isEmpty ? "All lines" : "After \(names.joined(separator: ", "))"
    }

    var body: some View {
        VStack(spacing: 0) {
            if group.rows.count == 1 {
                row(group.rows[0].line, title)
            } else {
                header
                if isOpen {
                    ForEach(group.rows, id: \.self) { item in
                        Divider().padding(.leading)
                        let names = item.forks.map { LineRow.lastMove(Array(item.line.path.prefix($0))) }
                        row(item.line, names.isEmpty ? "Main line" : names.joined(separator: ", "))
                    }
                }
            }
        }
        .background(Color(.secondarySystemGroupedBackground), in: .rect(cornerRadius: 24))
    }

    private var header: some View {
        Button(action: onToggle) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.headline)
                    if group.games > 0 { Text(counted(group.games, "game")).font(.subheadline).foregroundStyle(.secondary) }
                }
                Spacer(minLength: 0)
                if !isOpen {
                    ForEach(StatusCount.of(group.rows.map(\.line))) { item in
                        HStack(spacing: 3) {
                            item.status.icon
                            Text("\(item.count)").foregroundStyle(.secondary)
                        }
                        .font(.footnote)
                    }
                }
                Image(systemName: isOpen ? "chevron.up" : "chevron.down").font(.footnote.bold()).foregroundStyle(.secondary)
            }
            .padding(.horizontal)
            .padding(.vertical, 12)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityHint(isOpen ? "Closes the group" : "Opens the group")
    }

    private func row(_ line: OpeningLine, _ title: String) -> some View {
        Button { onPlay(line) } label: {
            HStack(spacing: 12) {
                line.status.icon.font(.title3)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                    if let problem = problem(line) { Text(problem).font(.subheadline).foregroundStyle(line.status.color) }
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                if line.games > 0 {
                    Text("\(line.games)").font(.subheadline).foregroundStyle(.secondary).accessibilityLabel(counted(line.games, "game"))
                }
                Image(systemName: "chevron.right").font(.footnote.bold()).foregroundStyle(.tertiary)
            }
            .padding(.horizontal)
            .padding(.vertical, 12)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityHint("Plays this line")
    }

    private func problem(_ line: OpeningLine) -> String? {
        switch line.status {
        case .missing: return "No answer yet"
        case .new, .known: return nil
        case .shaky:
            guard let (puzzle, move) = line.problem else { return "Missed when you practised" }
            if puzzle.isChance { return "You missed a chance on move \(move)" }
            return puzzle.games > 1 ? "You often go wrong on move \(move)" : "You went wrong on move \(move)"
        }
    }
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
            let fixes = (model.plan(side, name)?.fixes ?? []).filter { if case .unanswered = $0.source { false } else { true } }
            if !fixes.isEmpty {
                Section("What costs you the most") {
                    ForEach(fixes, id: \.puzzle.id) { fix in
                        switch fix.source {
                        case .repeated(let lesson): NavigationLink(value: lesson) { row(fix) }
                        case .missed(let chance): NavigationLink(value: chance) { row(fix) }
                        case .unanswered: EmptyView()
                        }
                    }
                }
            }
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

    private func row(_ fix: Fix) -> some View {
        let puzzle = fix.puzzle, games = counted(fix.count, "game")
        let last = puzzle.path.last.map { Array(puzzle.path.dropLast()).position.san($0) } ?? ""
        return LineRow(
            line: puzzle.path, side: side, title: puzzle.mistake.map(puzzle.position.san) ?? "After \(last)",
            subtitle: model.book.name(of: puzzle.path)?.name ?? "Opening",
            detail: puzzle.mistake == nil ? "Chance missed in \(games)" : "Played in \(games)")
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
