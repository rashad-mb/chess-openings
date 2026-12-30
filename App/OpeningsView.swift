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
                        case .new: Capsule().fill(Color.raised)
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

/// The map of the player's openings, and everything that opens from it.
struct OpeningsView: View {
    @Environment(AppModel.self) private var model
    @State private var path = NavigationPath()
    @Namespace private var zoom

    var body: some View {
        NavigationStack(path: $path) {
            Group {
                if let map = model.map, !map.stops.isEmpty {
                    MapView(map: map, path: $path, zoom: zoom)
                } else {
                    NoGamesView()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { LandView() }
            .navigationBarTitleDisplayMode(.inline)
            .mainToolbar()
            .toolbar {
                if let status {
                    ToolbarItem(placement: .principal) {
                        Text(status).font(.subheadline).foregroundStyle(.secondary).lineLimit(2).minimumScaleFactor(0.8)
                    }
                }
            }
            .navigationDestination(for: PlanLink.self) {
                OpeningView(side: $0.side, name: $0.name, path: $path).navigationTransition(.zoom(sourceID: $0.name, in: zoom))
            }
            .navigationDestination(for: OthersLink.self) { OthersView(shown: $0.shown, zoom: zoom) }
            .navigationDestination(for: LinesLink.self) { LinesView(side: $0.side, name: $0.name) }
            .navigationDestination(for: Lesson.self) { LessonView(lesson: $0) }
            .navigationDestination(for: MissedChance.self) { ChanceView(chance: $0) }
            .navigationDestination(for: Spot.self) { ExplorerView(side: $0.side, line: $0.line) }
        }
    }

    /// What the app is busy with, or why it can't be.
    private var status: String? {
        if model.gameCount == 0 { return nil }
        if let error = model.syncError { return error }
        if model.unchecked > 0 { return "Checking \(counted(model.unchecked, "move"))" }
        return model.extending.map { "Extending lines, \($0.done) of \($0.total)" }
    }
}

/// The openings of one color that aren't on the map, those with the most to gain first.
struct OthersView: View {
    @Environment(AppModel.self) private var model
    let shown: [String]
    let zoom: Namespace.ID
    @State private var side = Side.white

    var body: some View {
        // A mistake can belong to an opening that no game or line ends in.
        let plans = (model.plans[side] ?? []).filter {
            !shown.contains($0.name) && ($0.tally.total > 0 || !model.lines(side, $0.name).isEmpty)
        }
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 10) {
                ExtendingRow(side: side)
                if plans.isEmpty { Text("No others with \(side.name)").foregroundStyle(.secondary) }
                ForEach(plans, id: \.name) { plan in
                    NavigationLink(value: PlanLink(side: side, name: plan.name)) { row(plan) }.buttonStyle(PressStyle())
                }
            }
            .padding()
        }
        .night()
        .navigationBarTitleDisplayMode(.inline)
        .toolbarVisibility(.hidden, for: .tabBar)
        .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
    }

    private func row(_ plan: OpeningPlan) -> some View {
        let lines = model.lines(side, plan.name), isLit = plan.tally.total >= OpeningMap.lit
        return HStack(spacing: 14) {
            if let place = model.places.of(plan.name) {
                SceneView(drawing: place, lights: isLit ? plan.tally.score : 0, part: place.round, isDark: !isLit)
                    .frame(width: 56, height: 56)
                    .clipShape(.circle)
                    .matchedTransitionSource(id: plan.name, in: zoom)
            }
            VStack(alignment: .leading, spacing: 8) {
                Text(plan.name).font(.sign(17)).multilineTextAlignment(.leading)
                if !lines.isEmpty { StatusBar(lines: lines) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text("\(plan.tally.total)").foregroundStyle(.secondary).accessibilityLabel(counted(plan.tally.total, "game"))
        }
        .padding(12)
        .background(Color.card, in: .rect(cornerRadius: 24))
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
        .accessibilityValue(lines.isEmpty ? "No lines yet" : StatusCount.of(lines).map { "\($0.count) \($0.status.label)" }.joined(separator: ", "))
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

/// One opening: its lines with both colors, by the moves they begin with, and practice that starts with the weakest.
struct OpeningView: View {
    @Environment(AppModel.self) private var model
    /// The color it is played with more often, which comes first.
    let side: Side
    let name: String
    /// Every screen from here on has to go through the path. A screen pushed in any other way can't open links itself:
    /// the stack puts itself back to what the path says.
    @Binding var path: NavigationPath
    @State private var session: TrainingSession?
    /// Groups that were opened or closed.
    @State private var toggled: [GroupID: Bool] = [:]

    private struct GroupID: Hashable {
        let side: Side
        let path: [Move]
    }

    var body: some View {
        // The last line of an opening can be removed, or belong to another when more games come in.
        let plans = [side, side.other].compactMap { model.plan($0, name) }
        let withLines = plans.filter { !model.lines($0.side, name).isEmpty }
        let shown = withLines.isEmpty ? Array(plans.prefix(1)) : withLines
        VStack(spacing: 0) {
            if plans.isEmpty {
                ContentUnavailableView("Nothing here any more", systemImage: "checkmark.circle")
            } else {
                // The picture stays where it is, and only the lines move.
                header(plans)
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 12) {
                        ForEach(shown, id: \.side) { section($0, isAlone: shown.count == 1) }
                    }
                    .padding()
                }
                .scrollEdgeEffectHidden(true, for: .top)
                if !withLines.isEmpty {
                    HStack(spacing: 12) {
                        ForEach(withLines, id: \.side) { plan in
                            Button { practise(plan.side, model.lines(plan.side, name)) } label: {
                                Text(withLines.count == 1 ? "Practice" : "Practice \(plan.side.name)").frame(maxWidth: .infinity).padding(.vertical, 6)
                            }
                            .prominent()
                        }
                    }
                    .padding(.horizontal)
                    .padding(.vertical, 8)
                }
            }
        }
        .ignoresSafeArea(edges: .top)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .night()
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackgroundVisibility(.hidden, for: .navigationBar)
        .toolbarVisibility(.hidden, for: .tabBar)
        .toolbar {
            // The sign in the picture says it.
            ToolbarItem(placement: .principal) { Color.clear.frame(width: 1, height: 1).accessibilityHidden(true) }
            ToolbarItem(placement: .topBarTrailing) {
                if !shown.isEmpty {
                    Menu("More", systemImage: "ellipsis") {
                        ForEach(shown, id: \.side) { plan in
                            Button(shown.count == 1 ? "Edit lines" : "Edit \(plan.side.name) lines", systemImage: "list.bullet") {
                                path.append(LinesLink(side: plan.side, name: name))
                            }
                        }
                        Button("Open in tree", systemImage: "arrow.triangle.branch") { path.append(Spot(side: shown[0].side, line: shown[0].path)) }
                    }
                }
            }
        }
        .fullScreenCover(item: $session) { TrainingView(session: $0) }
    }

    private func practise(_ side: Side, _ lines: [OpeningLine]) { session = TrainingSession(model: model, side: side, lines: lines) }

    /// The lines of one color.
    @ViewBuilder
    private func section(_ plan: OpeningPlan, isAlone: Bool) -> some View {
        let side = plan.side, lines = model.lines(side, name)
        let groups = LineGroup.of(lines, tree: model.tree(side))
        let titles = LineTitles.of(groups, opening: name, book: model.book)
        ExtendingRow(side: side)
        if !lines.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    if !isAlone {
                        Circle().fill(side == .white ? Color.white : Color.black).stroke(Color.gray, lineWidth: 1).frame(width: 12, height: 12)
                            .accessibilityHidden(true)
                        Text(side.name).font(.headline)
                        Spacer()
                    }
                    Text("\(lines.filter { $0.status == .known }.count) of \(counted(lines.count, "line")) known")
                }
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
        ForEach(Array(zip(groups, titles)), id: \.0) { group, titles in
            let id = GroupID(side: side, path: group.path), isOpen = toggled[id] ?? (group == groups.first)
            GroupCard(
                group: group, titles: titles, isOpen: isOpen, onToggle: { withAnimation { toggled[id] = !isOpen } }, onPlay: { practise(side, [$0]) })
        }
        if !isAlone { Spacer(minLength: 12) }
    }

    /// The place the opening lives in, with its name on a sign.
    private func header(_ plans: [OpeningPlan]) -> some View {
        let games = plans.reduce(0) { $0 + $1.tally.total }
        let points = plans.reduce(0) { $0 + $1.tally.score * Double($1.tally.total) }
        return ZStack(alignment: .bottomLeading) {
            if let place = model.places.of(name) {
                SceneView(drawing: place, lights: games >= OpeningMap.lit ? points / Double(games) : 0, part: place.wide)
            }
            SignView(name, size: 18)
                .background {
                    // The two posts it stands on.
                    HStack {
                        Color.wood.frame(width: 5)
                        Spacer()
                        Color.wood.frame(width: 5)
                    }
                    .padding(.horizontal, 16)
                    .offset(y: 14)
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 14)
        }
        // Leaves room for the lines on a small phone.
        .containerRelativeFrame(.vertical) { height, _ in min(280, max(220, height * 0.34)) }
        .clipped()
    }
}

/// Lines that begin alike. A single one needs no header.
private struct GroupCard: View {
    let group: LineGroup
    let titles: LineTitles
    let isOpen: Bool
    let onToggle: () -> Void
    let onPlay: (OpeningLine) -> Void

    var body: some View {
        VStack(spacing: 0) {
            if group.rows.count == 1 {
                row(group.rows[0].line, titles.group)
            } else {
                header
                if isOpen {
                    ForEach(Array(zip(group.rows, titles.rows)), id: \.0) { item, title in
                        Divider().padding(.leading)
                        row(item.line, title)
                    }
                }
            }
        }
        .background(Color.card, in: .rect(cornerRadius: 24))
    }

    private var header: some View {
        Button(action: onToggle) {
            HStack(spacing: 10) {
                Text(titles.group).font(.headline).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                if group.games > 0 {
                    Text("\(group.games)").font(.subheadline).foregroundStyle(.secondary).accessibilityLabel(counted(group.games, "game"))
                }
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
            .background(Color.card, in: .rect(cornerRadius: 24))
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
            Group {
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
            .listRowBackground(Color.card)
        }
        .night()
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
