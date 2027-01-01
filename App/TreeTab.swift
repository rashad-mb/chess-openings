import SwiftUI

/// Where the player is in their lines.
@MainActor @Observable
final class LinesState {
    private(set) var side = Side.white
    private(set) var path: [Move] = []
    /// How many of the most played moves are left out, to see the rarer ones.
    private(set) var skipped = 0

    func show(_ side: Side) {
        self.side = side
        path = []
        skipped = 0
    }

    func go(_ path: [Move]) {
        withAnimation(.timingCurve(0.2, 0.7, 0.25, 1, duration: 0.28)) {
            self.path = path
            skipped = 0
        }
    }

    func skip(_ count: Int) { withAnimation(.easeOut(duration: 0.2)) { skipped = count } }
}

/// All lines the player has had or learned. The layout is the same at every position; only what is in it changes.
struct TreeTab: View {
    @Environment(AppModel.self) private var model
    let state: LinesState

    var body: some View {
        VStack(spacing: 0) {
            TopRow {
                Segments(options: Side.allCases.map { ($0, $0.name) }, selection: Binding { state.side } set: { state.show($0) })
                if !model.username.isEmpty {
                    Button("My games", systemImage: "clock.arrow.circlepath") { model.showsGames = true }
                        .labelStyle(.iconOnly)
                        .font(.system(size: 19, weight: .medium))
                        .foregroundStyle(Palette.theme.dim)
                        .frame(width: 40, height: 44)
                        .contentShape(.rect)
                        .buttonStyle(PressStyle())
                }
            }
            if model.gameCount == 0, !model.username.isEmpty, model.learned(state.side).isEmpty { NoGamesView() } else { GeometryReader { content($0.size) } }
        }
    }

    private func content(_ space: CGSize) -> some View {
        let side = state.side, path = state.path
        let names = model.names(side).all(on: path), tally = model.tree(side)[path.position.key]?.tally
        let learned = model.learned(side), planned = model.planned(side)
        let isThere = tally != nil || path.isEmpty || (learned + planned).contains { $0.starts(with: path) }
        let square = max(80, min((space.width - 38) / 2, space.height * 0.27))
        return VStack(spacing: 0) {
            HStack(spacing: 8) {
                Strip(path: path, onGo: state.go)
                if model.gameCount > 0 {
                    Button("Train") { model.train(Branch(side: side, path: path, name: names.first ?? side.name)) }.buttonStyle(KeyStyle())
                }
            }
            .padding(.trailing, 14)
            .frame(height: 52)
            HStack(spacing: 10) {
                SmallBoard(side: side, path: path).id(side).frame(width: square, height: square)
                if let place = model.places.of(names) {
                    ZStack { SceneView(drawing: place).id(ObjectIdentifier(place)).transition(.opacity.animation(.easeInOut(duration: 0.4))) }
                        .frame(width: square, height: square)
                        .clipShape(.rect(cornerRadius: 12))
                }
            }
            .padding(.top, 4)
            HStack(alignment: .top, spacing: 14) {
                field("Opening", names.first ?? "All openings").frame(maxWidth: .infinity, alignment: .leading)
                if model.gameCount > 0 {
                    field("Games", (tally?.total ?? 0).formatted(.number.locale(Locale(identifier: "en_GB")))).frame(width: 62, alignment: .leading)
                    field("Won", tally.flatMap { $0.total > 0 ? $0.percent : nil } ?? "").frame(width: 52, alignment: .leading)
                }
            }
            .padding(EdgeInsets(top: 9, leading: 16, bottom: 0, trailing: 16))
            .frame(height: 64, alignment: .top)
            .transaction { $0.animation = nil }
            GeometryReader { Branches(state: state, learned: learned, planned: planned, space: $0.size) }
                .padding(EdgeInsets(top: 6, leading: 18, bottom: 0, trailing: 14))
            Remark(side: side, path: path)
                .padding(EdgeInsets(top: 0, leading: 18, bottom: 0, trailing: 14))
                .frame(height: 50)
        }
        // Another filter can leave no games here.
        .onChange(of: isThere, initial: true) { if !isThere { state.go([]) } }
    }

    private func field(_ name: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(name).font(.system(size: 12, weight: .semibold)).foregroundStyle(Palette.theme.dim)
            Text(value).font(.system(size: 15, weight: .semibold)).lineLimit(2).lineSpacing(-1).multilineTextAlignment(.leading)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(name)
    }
}

/// What there is to know about the position, and the way to learn more. Keeps its place when there is nothing to say.
private struct Remark: View {
    @Environment(AppModel.self) private var model
    let side: Side
    let path: [Move]

    var body: some View {
        HStack(spacing: 8) {
            switch model.sign(side, path) {
            case .mistake:
                text("Leads to a mistake you repeat", isWarning: true)
            case .noAnswer(let gap):
                text("No steady answer to \(Array(gap.path.dropLast()).position.pretty(gap.path.last!)). Try the \(gap.course.name).", isWarning: true)
                Button("Learn it") { model.open(gap.course, gap.lesson) }.buttonStyle(KeyStyle())
            case .left(let lesson, let course, let san):
                text("You learned \(san) here")
                Button("Repeat") { model.open(course, lesson) }.buttonStyle(KeyStyle(isQuiet: true))
            case .learn(let course):
                text(course.name)
                Button("Learn") { model.open(course) }.buttonStyle(KeyStyle(isQuiet: true))
            case nil:
                Color.clear
            }
        }
    }

    @ViewBuilder
    private func text(_ text: String, isWarning: Bool = false) -> some View {
        if isWarning { Circle().fill(Palette.theme.bad).frame(width: 7, height: 7) }
        Text(text)
            .font(.system(size: 14, weight: .semibold))
            .foregroundStyle(Palette.theme.dim)
            .lineLimit(2)
            .minimumScaleFactor(0.85)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The board follows the moves one by one, and then shows where the player goes wrong.
private struct SmallBoard: View {
    @Environment(AppModel.self) private var model
    let side: Side
    let path: [Move]
    @State private var shown: [Move]
    @State private var isSettled = true

    init(side: Side, path: [Move]) {
        self.side = side
        self.path = path
        _shown = State(initialValue: path)
    }

    var body: some View {
        let position = shown.position
        let mistake = isSettled ? model.mistakes(side, after: shown).first { $0.path.count == shown.count }?.move : nil
        BoardView(
            position: position, side: side, lastMove: shown.last, arrows: mistake.map { [Arrow(move: $0, color: Palette.theme.bad)] } ?? [], corners: 12)
            .task(id: path) {
                guard shown != path else { return isSettled = true }
                isSettled = false
                if path.starts(with: shown) {
                    while shown.count < path.count {
                        shown = Array(path.prefix(shown.count + 1))
                        try? await Task.sleep(for: .milliseconds(230))
                        if Task.isCancelled { return }
                    }
                } else {
                    shown = path
                    try? await Task.sleep(for: .milliseconds(230))
                    if Task.isCancelled { return }
                }
                isSettled = true
            }
    }
}

/// A move in the color of the side that makes it. Without one, it is the start.
private struct Chip: View {
    static let font = UIFont.systemFont(ofSize: 15, weight: .bold)
    let text: String
    let mover: Side?
    let isSelected: Bool
    var height: CGFloat = 30

    var body: some View {
        let theme = Palette.theme, shape = RoundedRectangle(cornerRadius: 9)
        Text(text)
            .font(Font(Chip.font))
            .lineLimit(1)
            .fixedSize()
            .foregroundStyle(mover == .white ? theme.ink : theme.text)
            .padding(.horizontal, 10)
            .frame(height: height)
            .background(mover == .white ? theme.whitePiece : mover == .black ? theme.blackPiece : theme.raised, in: shape)
            .overlay {
                if isSelected { shape.strokeBorder(theme.accent, lineWidth: 2) } else if mover == .black { shape.strokeBorder(theme.blackLine, lineWidth: 1.5) }
            }
            .contentShape(.rect)
    }
}

/// The moves so far. A tap goes back to one.
private struct Strip: View {
    let path: [Move]
    let onGo: ([Move]) -> Void

    var body: some View {
        let steps = path.indices.map { i -> (san: String, mover: Side) in
            let before = Array(path.prefix(i)).position
            return (before.san(path[i]), before.turn)
        }
        ScrollViewReader { reader in
            ScrollView(.horizontal) {
                HStack(spacing: 5) {
                    Button { onGo([]) } label: { Chip(text: "Start", mover: nil, isSelected: path.isEmpty) }.id(-1)
                    ForEach(steps.indices, id: \.self) { i in
                        HStack(spacing: 5) {
                            if i % 2 == 0 { Text("\(i / 2 + 1)").font(.system(size: 13)).foregroundStyle(Palette.theme.faint).padding(.leading, 5) }
                            Button { onGo(Array(path.prefix(i + 1))) } label: {
                                Chip(text: steps[i].san, mover: steps[i].mover, isSelected: i == path.count - 1)
                            }
                        }
                        .id(i)
                    }
                }
                .buttonStyle(PressStyle())
                .padding(.leading, 14)
                .padding(.trailing, 4)
            }
            .scrollIndicators(.hidden)
            .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
            .onChange(of: path.count) { withAnimation { reader.scrollTo(path.count - 1, anchor: .trailing) } }
        }
    }
}

/// What was played next, two moves deep. Thicker branches are played more often, and what the player learned has the color of the
/// app. Dashed is what there is to learn next. A red dot leads to a mistake they repeat, or to a move they have no answer to.
private struct Branches: View {
    @Environment(AppModel.self) private var model
    let state: LinesState
    let learned: [[Move]]
    let planned: [[Move]]
    let space: CGSize

    private struct Item: Identifiable {
        let id: String
        let node: LineMap.Node
        let text: String
        let mover: Side?
        let count: String
        let width: CGFloat
        let countWidth: CGFloat
        let x: CGFloat
        let y: CGFloat
    }

    private static let height: CGFloat = 27
    private static let countFont = UIFont.systemFont(ofSize: 13, weight: .semibold)

    private static func width(_ text: String, _ font: UIFont) -> CGFloat { (text as NSString).size(withAttributes: [.font: font]).width.rounded(.up) }

    var body: some View {
        let theme = Palette.theme, side = state.side, items = items, first = items.filter { $0.node.depth == 1 && $0.node.move != nil }.count
        let page = "\(side.rawValue) \(state.path.map(\.uci).joined()) \(state.skipped)"
        ZStack(alignment: .topLeading) {
            // What doesn't glide fades in once the moves are nearly there.
            ZStack(alignment: .topLeading) {
                branches(items)
                ForEach(items) { item in
                    if item.node.depth > 0, item.node.move != nil {
                        Text(item.count).font(Font(Branches.countFont)).fixedSize().offset(x: item.x + item.width + 7, y: item.y - 8)
                        if let name = item.node.name {
                            Text(name.variation)
                                .font(.system(size: 11.5))
                                .lineLimit(1)
                                .background(theme.background)
                                .frame(width: item.node.depth == 1 ? space.width * 0.32 : space.width * 0.34 + 12, alignment: .leading)
                                .offset(x: item.x, y: item.y + 14)
                        }
                    }
                }
                .foregroundStyle(theme.dim)
            }
            .id(page)
            .transition(.asymmetric(insertion: .opacity.animation(.easeOut(duration: 0.2).delay(0.15)), removal: .identity))
            ForEach(items) { item in
                Group {
                    if let more = item.node.more {
                        Button { state.skip(more > 0 ? state.skipped + first : 0) } label: {
                            Text(item.text).font(Font(Branches.countFont)).foregroundStyle(theme.dim).fixedSize().frame(height: 36).contentShape(.rect)
                        }
                        .offset(x: item.x, y: item.y - 18)
                    } else {
                        Button { if item.node.depth > 0 { state.go(item.node.path) } } label: {
                            Chip(text: item.text, mover: item.mover, isSelected: item.node.depth == 0, height: Branches.height)
                        }
                        .overlay(alignment: .topTrailing) {
                            if item.node.depth > 0, needsWork(item.node.path) {
                                Circle().fill(theme.bad).frame(width: 7, height: 7).padding(2).background(theme.background, in: .circle).offset(x: 4, y: -4)
                                    .accessibilityLabel("Needs work")
                            }
                        }
                        .offset(x: item.x, y: item.y - Branches.height / 2)
                        .accessibilityIdentifier("depth \(item.node.depth)")
                    }
                }
                .buttonStyle(PressStyle())
                .transition(.asymmetric(insertion: .opacity.animation(.easeOut(duration: 0.2).delay(0.12)), removal: .identity))
            }
        }
        .frame(width: space.width, height: space.height, alignment: .topLeading)
    }

    private func branches(_ items: [Item]) -> some View {
        let theme = Palette.theme, most = Double(max(1, items.first?.node.tally.total ?? 1))
        return Canvas { context, _ in
            for item in items {
                guard let parent = item.node.parent else { continue }
                let from = items[parent]
                let a = CGPoint(x: from.x + from.width + (from.count.isEmpty ? 2 : from.countWidth + 11), y: from.y), b = CGPoint(x: item.x - 3, y: item.y)
                let center = (a.x + b.x) / 2
                var path = Path()
                path.move(to: a)
                path.addCurve(to: b, control1: CGPoint(x: center, y: a.y), control2: CGPoint(x: center, y: b.y))
                let width = item.node.more != nil ? 1.5 : min(9, max(1.5, 10 * (Double(item.node.tally.total) / most).squareRoot()))
                let isLearned = item.node.isLearned, isNext = item.node.isNext && !isLearned
                context.stroke(
                    path, with: .color(isLearned || isNext ? theme.accent : theme.branch),
                    style: StrokeStyle(lineWidth: isLearned ? max(3, width) : width, lineCap: .round, dash: isNext ? [5, 6] : []))
            }
        }
        .accessibilityHidden(true)
    }

    private func needsWork(_ path: [Move]) -> Bool {
        model.hasHole(state.side, after: path) || model.gaps[state.side]?.contains { $0.path.starts(with: path) } == true
    }

    private var items: [Item] {
        let side = state.side
        let room = min(8, max(5, Int(space.height / 43)))
        let map = LineMap(tree: model.tree(side), names: model.names(side), path: state.path, room: room, skipped: state.skipped, learned: learned, next: planned)
        let row = space.height / CGFloat(max(room, map.rows)), top = (space.height - row * CGFloat(map.rows)) / 2
        let columns = [0, space.width * 0.3, space.width * 0.66]
        return map.nodes.map { node in
            let y = node.depth == 0 ? space.height / 2 : top + row * (node.row + 0.5), x = columns[node.depth]
            if let more = node.more {
                return Item(id: "\(side.rawValue) more", node: node, text: more > 0 ? "\(more) rarer" : "Most played", mover: nil, count: "", width: 0, countWidth: 0, x: x, y: y)
            }
            let before = Array(node.path.dropLast()).position
            let text = node.path.last.map(before.san) ?? "Start"
            let count = node.depth == 0 || node.tally.total == 0 ? "" : node.tally.total.formatted(.number.locale(Locale(identifier: "en_GB")))
            return Item(
                id: "\(side.rawValue) \(node.id)", node: node, text: text, mover: node.path.isEmpty ? nil : before.turn, count: count,
                width: Branches.width(text, Chip.font) + 20, countWidth: Branches.width(count, Branches.countFont), x: x, y: y)
        }
    }
}
