import SwiftUI

struct Arrow: Hashable {
    let move: Move
    let color: Color
}

/// An answer that must not work, and the piece that guards against it.
struct Warning: Hashable {
    let answer: Move
    let guardian: Move?
}

/// The pieces in the colors of a theme, each drawn once.
@MainActor
private enum Pieces {
    private static let shapes: [Substring: [Path]] = {
        let url = Bundle.main.url(forResource: "pieces", withExtension: "txt")
        let text = url.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? ""
        let lines = text.split(separator: "\n").map { $0.split(separator: "\t") }
        return Dictionary(uniqueKeysWithValues: lines.map { ($0[0], $0.dropFirst().map { Path(drawing: $0) }) })
    }()
    private static var images: [String: UIImage] = [:]

    static func image(_ piece: Piece) -> UIImage {
        let theme = Palette.theme, key = "\(theme.name) \(piece.raw)"
        if let known = images[key] { return known }
        let letter = ["P", "N", "B", "R", "Q", "K"][Int(piece.kind!.rawValue) - 1]
        let outline = (shapes[Substring(letter)] ?? []).map(\.cgPath), isWhite = piece.side == .white
        let image = UIGraphicsImageRenderer(size: CGSize(width: 90, height: 90)).image { renderer in
            let context = renderer.cgContext
            context.scaleBy(x: 2, y: 2)
            context.setLineJoin(.round)
            context.setLineWidth(1.2)
            for shape in outline {
                context.setFillColor(UIColor(isWhite ? theme.whitePiece : theme.blackPiece).cgColor)
                context.addPath(shape)
                context.fillPath()
                context.setStrokeColor(UIColor(isWhite ? theme.whiteLine : theme.blackLine).withAlphaComponent(isWhite ? 0.6 : 0.5).cgColor)
                context.addPath(shape)
                context.strokePath()
            }
            guard let shade = shapes["shade"]?.first, let first = outline.first else { return }
            context.addPath(outline.dropFirst().reduce(first) { $0.union($1) })
            context.clip()
            context.setFillColor(UIColor(isWhite ? theme.whiteShade : theme.blackShade).withAlphaComponent(0.75).cgColor)
            context.addPath(shade.cgPath)
            context.fillPath()
        }
        images[key] = image
        return image
    }
}

struct BoardView: View {
    let position: Position
    let side: Side
    var lastMove: Move?
    var arrows: [Arrow] = []
    /// A square to mark.
    var hint: Square?
    var warning: Warning?
    /// Numbered arrows, drawn one after the other.
    var plan: [Idea] = []
    var hasNotation = false
    var corners: CGFloat = 6
    /// How many good and bad moves there were. One more of them gets a soft ring or a shake.
    var good = 0
    var bad = 0
    /// Tells of touches while the board is read-only.
    var onTouch: (() -> Void)?
    /// Nil makes the board read-only.
    var onMove: ((Move) -> Void)?

    /// A piece that keeps its identity while it moves, so that it slides instead of jumping.
    private struct Placed: Identifiable {
        let id: Int
        let piece: Piece
        var square: Square
    }

    @State private var pieces: [Placed] = []
    @State private var nextID = 0
    @State private var selected: Square?
    @State private var dragged: (square: Square, point: CGPoint)?
    /// True when the current touch began on the piece that was already selected.
    @State private var wasSelected = false
    @State private var isTouching = false
    @State private var burst = (count: 0, square: 0)
    @State private var shakes = 0
    /// Counts up by one with every arrow of the plan.
    @State private var drawn = 0.0

    var body: some View {
        GeometryReader { space in
            let size = space.size.width / 8
            ZStack(alignment: .topLeading) {
                squares(size)
                ForEach(pieces) { item in
                    Image(uiImage: Pieces.image(item.piece))
                        .resizable()
                        .frame(width: size, height: size)
                        .scaleEffect(dragged?.square == item.square ? 1.5 : 1)
                        .position(dragged?.square == item.square ? dragged!.point : center(item.square, size))
                        .zIndex(dragged?.square == item.square ? 1 : 0)
                        .transition(.opacity)
                }
                ForEach(arrows, id: \.self) { arrow in
                    ArrowShape(from: center(arrow.move.from, size), to: center(arrow.move.to, size), width: size * 0.2)
                        .fill(arrow.color.opacity(0.9))
                        .zIndex(2)
                }
                if let warning {
                    if let guardian = warning.guardian { line(guardian, size).zIndex(2) }
                    ArrowShape(from: center(warning.answer.from, size), to: center(warning.answer.to, size), width: size * 0.2)
                        .fill(Palette.theme.bad.opacity(0.9))
                        .zIndex(2)
                }
                if !plan.isEmpty {
                    PlanView(routes: plan.map { $0.route.map { center($0, size) } }, size: size, drawn: drawn).zIndex(3)
                }
                Burst(trigger: burst.count, size: size).position(center(burst.square, size)).zIndex(4)
            }
            .contentShape(.rect)
            .gesture(touch(size), isEnabled: onMove != nil)
            .simultaneousGesture(TapGesture().onEnded { onTouch?() }, isEnabled: onMove == nil && onTouch != nil)
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(.rect(cornerRadius: corners))
        .onChange(of: position, initial: true) { old, _ in
            selected = nil
            dragged = nil
            if pieces.isEmpty { place() } else { withAnimation(.spring(response: 0.28, dampingFraction: 0.7)) { place() } }
        }
        .onChange(of: good) { old, new in
            // The opponent may have answered already.
            guard new > old, let square = lastMove?.to, position.board[square].belongs(to: side) else { return }
            burst = (burst.count + 1, square)
        }
        .onChange(of: bad) { old, new in if new > old { shakes += 1 } }
        .onChange(of: plan, initial: true) {
            var instantly = Transaction()
            instantly.disablesAnimations = true
            withTransaction(instantly) { drawn = 0 }
            if !plan.isEmpty { withAnimation(.linear(duration: Double(plan.count) * 0.55).delay(0.05)) { drawn = Double(plan.count) } }
        }
        .modifier(Shake(trigger: shakes))
        .sensoryFeedback(.selection, trigger: selected) { $1 != nil }
        .accessibilityElement()
        .accessibilityLabel("Board, \(position.turn.name) to move")
        .accessibilityIdentifier("board")
    }

    private func squares(_ size: CGFloat) -> some View {
        let targets = selected.map(position.legalTargets) ?? []
        let theme = Palette.theme
        return ForEach(0..<64, id: \.self) { s in
            let isDark = (s & 7 + s >> 3).isMultiple(of: 2), isMarked = s == lastMove?.from || s == lastMove?.to || s == selected
            ZStack {
                isDark ? (isMarked ? theme.darkMark : theme.darkSquare) : isMarked ? theme.lightMark : theme.lightSquare
                if hasNotation { notation(s, isDark) }
                if s == hint {
                    RoundedRectangle(cornerRadius: size * 0.14).stroke(theme.accent, lineWidth: size * 0.1).padding(size * 0.05)
                }
                if targets.contains(s) {
                    if position.board[s].isEmpty {
                        Circle().fill(.black.opacity(0.2)).padding(size * 0.34)
                    } else {
                        Circle().strokeBorder(.black.opacity(0.2), lineWidth: size * 0.08)
                    }
                }
            }
            .frame(width: size, height: size)
            .position(center(s, size))
        }
    }

    /// The files along the bottom and the ranks on the left, as on every board.
    private func notation(_ s: Square, _ isDark: Bool) -> some View {
        let theme = Palette.theme, name = Array(squareName(s))
        let isBottom = side == .white ? s < 8 : s > 55, isLeft = side == .white ? s & 7 == 0 : s & 7 == 7
        return ZStack {
            if isLeft { Text(String(name[1])).padding(.leading, 2.5).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading) }
            if isBottom { Text(String(name[0])).padding(.trailing, 2.5).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing) }
        }
        .font(.system(size: 10, weight: .bold))
        .foregroundStyle(isDark ? theme.lightSquare : theme.darkSquare)
        .brightness(isDark ? 0 : -0.1)
    }

    /// A thin line from the piece that guards a square.
    private func line(_ guardian: Move, _ size: CGFloat) -> some View {
        let from = center(guardian.from, size), to = center(guardian.to, size)
        let length = hypot(to.x - from.x, to.y - from.y), x = (to.x - from.x) / length * size, y = (to.y - from.y) / length * size
        return Path { path in
            path.move(to: CGPoint(x: from.x + x * 0.3, y: from.y + y * 0.3))
            path.addLine(to: CGPoint(x: to.x - x * 0.12, y: to.y - y * 0.12))
        }
        .stroke(Palette.theme.good, style: StrokeStyle(lineWidth: size * 0.1, dash: [size * 0.16, size * 0.12]))
    }

    private func center(_ s: Square, _ size: CGFloat) -> CGPoint {
        let x = side == .white ? s & 7 : 7 - s & 7
        let y = side == .white ? 7 - s >> 3 : s >> 3
        return CGPoint(x: (CGFloat(x) + 0.5) * size, y: (CGFloat(y) + 0.5) * size)
    }

    private func square(at p: CGPoint, _ size: CGFloat) -> Square? {
        let x = Int((p.x / size).rounded(.down)), y = Int((p.y / size).rounded(.down))
        guard (0..<8).contains(x), (0..<8).contains(y) else { return nil }
        return side == .white ? (7 - y) * 8 + x : y * 8 + 7 - x
    }

    /// Handles both dragging and tapping a piece, then its destination.
    private func touch(_ size: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { touch in
                guard let start = square(at: touch.startLocation, size), position.board[start].belongs(to: position.turn) else { return }
                if !isTouching {
                    isTouching = true
                    wasSelected = selected == start
                    selected = start
                }
                if dragged != nil || hypot(touch.translation.width, touch.translation.height) > 6 {
                    dragged = (start, touch.location)
                }
            }
            .onEnded { touch in
                let end = square(at: touch.location, size)
                let moved = dragged != nil
                isTouching = false
                withAnimation(.snappy(duration: 0.15)) { dragged = nil }
                guard let from = selected, let end else { return }
                if from == end {
                    if !moved && wasSelected { selected = nil }
                } else if position.legalTargets(from: from).contains(end) {
                    let promotes = position.board[from].kind == .pawn && (end >> 3 == 0 || end >> 3 == 7)
                    selected = nil
                    onMove?(Move(from, end, promotion: promotes ? .queen : nil))
                } else if !moved {
                    selected = nil
                }
            }
    }

    /// Matches the new position with the pieces on screen: first those that stayed, then those that moved.
    private func place() {
        var open = Set((0..<64).filter { !position.board[$0].isEmpty })
        var kept: [Placed] = [], loose: [Placed] = []
        for item in pieces {
            if position.board[item.square] == item.piece {
                kept.append(item)
                open.remove(item.square)
            } else {
                loose.append(item)
            }
        }
        for s in open.sorted() {
            if let i = loose.firstIndex(where: { $0.piece == position.board[s] }) {
                var item = loose.remove(at: i)
                item.square = s
                kept.append(item)
            } else {
                kept.append(Placed(id: nextID, piece: position.board[s], square: s))
                nextID += 1
            }
        }
        pieces = kept.sorted { $0.id < $1.id }
    }
}

/// Arrows along the squares of each route, with a number in the head. Each one grows after the one before.
private struct PlanView: View, Animatable {
    let routes: [[CGPoint]]
    let size: CGFloat
    var drawn: Double

    nonisolated var animatableData: Double {
        get { drawn }
        set { drawn = newValue }
    }

    var body: some View {
        let theme = Palette.theme
        Canvas { context, _ in
            for (i, route) in routes.enumerated() {
                let part = min(max((drawn - Double(i)) * 1.6, 0), 1)
                if part > 0 { draw(route, "\(i + 1)", part, theme, in: &context) }
            }
        }
        .allowsHitTesting(false)
    }

    private func draw(_ route: [CGPoint], _ number: String, _ part: Double, _ theme: Theme, in context: inout GraphicsContext) {
        func direction(_ a: CGPoint, _ b: CGPoint) -> CGPoint {
            let length = hypot(b.x - a.x, b.y - a.y)
            return CGPoint(x: (b.x - a.x) / length, y: (b.y - a.y) / length)
        }
        func move(_ point: CGPoint, _ along: CGPoint, _ squares: Double) -> CGPoint {
            CGPoint(x: point.x + along.x * size * squares, y: point.y + along.y * size * squares)
        }
        var points = route
        points[0] = move(points[0], direction(route[0], route[1]), 0.3)
        let last = route[route.count - 1], along = direction(points[route.count - 2], last), across = CGPoint(x: -along.y, y: along.x)
        let tip = move(last, along, 0.36), base = move(tip, along, -0.62)
        points[points.count - 1] = move(base, along, 0.04)
        // The line grows, and the head follows when it has arrived.
        let shaft = Path { $0.addLines(points) }.trimmedPath(from: 0, to: min(1, part * 1.4))
        context.stroke(shaft, with: .color(theme.accent.opacity(0.95)), style: StrokeStyle(lineWidth: size * 0.17, lineCap: .round, lineJoin: .round))
        let head = min(max((part - 0.6) / 0.4, 0), 1)
        if head == 0 { return }
        let shape = Path { path in
            path.addLines([tip, move(base, across, 0.36), move(base, across, -0.36)])
            path.closeSubpath()
        }
        var top = context
        top.opacity = head
        top.fill(shape, with: .color(theme.accent))
        top.draw(Text(number).font(.system(size: size * 0.27, weight: .bold)).foregroundStyle(theme.ink), at: move(base, along, 0.21))
    }
}

private struct ArrowShape: Shape {
    let from: CGPoint
    let to: CGPoint
    let width: CGFloat

    func path(in rect: CGRect) -> Path {
        let length = hypot(to.x - from.x, to.y - from.y)
        let head = width * 2
        var path = Path()
        path.addLines([
            CGPoint(x: width, y: -width / 2), CGPoint(x: length - head, y: -width / 2), CGPoint(x: length - head, y: -width * 1.2),
            CGPoint(x: length, y: 0),
            CGPoint(x: length - head, y: width * 1.2), CGPoint(x: length - head, y: width / 2), CGPoint(x: width, y: width / 2),
        ])
        path.closeSubpath()
        return path.applying(CGAffineTransform(translationX: from.x, y: from.y).rotated(by: atan2(to.y - from.y, to.x - from.x)))
    }
}
