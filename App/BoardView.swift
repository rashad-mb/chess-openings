import SwiftUI

struct Arrow: Hashable {
    let move: Move
    let color: Color
}

/// A piece's way over several squares, with a number at its start.
struct RouteArrow: Hashable {
    let route: [Square]
    let number: Int
    let color: Color
}

struct BoardView: View {
    let position: Position
    let side: Side
    var lastMove: Move?
    var arrows: [Arrow] = []
    var routes: [RouteArrow] = []
    var hint: Square?
    /// How many good and bad moves there were. One more of them gets a soft ring or a shake.
    var good = 0
    var bad = 0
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

    var body: some View {
        GeometryReader { space in
            let size = space.size.width / 8
            ZStack(alignment: .topLeading) {
                squares(size)
                ForEach(pieces) { item in
                    Image(item.piece.imageName)
                        .resizable()
                        .frame(width: size, height: size)
                        .scaleEffect(dragged?.square == item.square ? 1.5 : 1)
                        .position(dragged?.square == item.square ? dragged!.point : center(item.square, size))
                        .zIndex(dragged?.square == item.square ? 1 : 0)
                        .transition(.opacity)
                }
                ForEach(arrows, id: \.self) { arrow in
                    ArrowShape(from: center(arrow.move.from, size), to: center(arrow.move.to, size), width: size * 0.2)
                        .fill(arrow.color.opacity(0.8))
                        .zIndex(2)
                }
                ForEach(routes, id: \.self) { arrow in
                    let stops = arrow.route.map { center($0, size) }
                    RouteShape(stops: stops, square: size).fill(arrow.color.opacity(0.9)).zIndex(2)
                    Text("\(arrow.number)")
                        .font(.system(size: size * 0.26, weight: .bold))
                        .foregroundStyle(.white)
                        .frame(width: size * 0.37, height: size * 0.37)
                        .background(arrow.color, in: .circle)
                        .padding(size * 0.035)
                        .background(.white, in: .circle)
                        .position(x: stops[0].x - size * 0.29, y: stops[0].y + size * 0.28)
                        .zIndex(3)
                }
                Burst(trigger: burst.count, size: size).position(center(burst.square, size)).zIndex(4)
            }
            .contentShape(.rect)
            .gesture(touch(size), isEnabled: onMove != nil)
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(.rect(cornerRadius: 6))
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
        .modifier(Shake(trigger: shakes))
        .sensoryFeedback(.selection, trigger: selected) { $1 != nil }
        .accessibilityElement()
        .accessibilityLabel("Board, \(position.turn.name) to move")
        .accessibilityIdentifier("board")
    }

    private func squares(_ size: CGFloat) -> some View {
        let targets = selected.map(position.legalTargets) ?? []
        return ForEach(0..<64, id: \.self) { s in
            ZStack {
                (s & 7 + s >> 3).isMultiple(of: 2) ? Color.darkSquare : Color.lightSquare
                if s == lastMove?.from || s == lastMove?.to || s == selected { Color(rgba: 0xFFC9_4AFF).opacity(0.45) }
                if s == hint { Color.hint.opacity(0.75) }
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

/// Starts beside the piece, bends on the squares in between and ends with a head on the last one.
private struct RouteShape: Shape {
    let stops: [CGPoint]
    let square: CGFloat

    func path(in rect: CGRect) -> Path {
        func direction(_ a: CGPoint, _ b: CGPoint) -> CGVector {
            let length = max(hypot(b.x - a.x, b.y - a.y), 1)
            return CGVector(dx: (b.x - a.x) / length, dy: (b.y - a.y) / length)
        }
        func shift(_ p: CGPoint, _ d: CGVector, _ by: CGFloat) -> CGPoint { CGPoint(x: p.x + d.dx * by * square, y: p.y + d.dy * by * square) }
        let end = stops[stops.count - 1]
        let start = shift(stops[0], direction(stops[0], stops[1]), 0.36)
        let way = direction(stops[stops.count - 2], end), across = CGVector(dx: -way.dy, dy: way.dx)
        let neck = shift(end, way, -0.26)
        var line = Path()
        line.addLines([start] + stops.dropFirst().dropLast() + [neck])
        var path = line.strokedPath(StrokeStyle(lineWidth: square * 0.17, lineCap: .round, lineJoin: .round))
        var head = Path()
        head.addLines([shift(end, way, 0.14), shift(neck, across, 0.27), shift(neck, across, -0.27)])
        head.closeSubpath()
        path = path.union(head)
        return path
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
