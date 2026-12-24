import SwiftUI

struct Arrow: Hashable {
    let move: Move
    let color: Color
}

struct BoardView: View {
    let position: Position
    let side: Side
    var lastMove: Move?
    var arrows: [Arrow] = []
    var hint: Square?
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
            }
            .contentShape(.rect)
            .gesture(touch(size), isEnabled: onMove != nil)
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(.rect(cornerRadius: 6))
        .onChange(of: position, initial: true) { old, _ in
            selected = nil
            dragged = nil
            if pieces.isEmpty { place() } else { withAnimation(.snappy(duration: 0.2)) { place() } }
        }
        .accessibilityElement()
        .accessibilityLabel("Board, \(position.turn.name) to move")
        .accessibilityIdentifier("board")
    }

    private func squares(_ size: CGFloat) -> some View {
        let targets = selected.map(position.legalTargets) ?? []
        return ForEach(0..<64, id: \.self) { s in
            ZStack {
                (s & 7 + s >> 3).isMultiple(of: 2) ? Color.darkSquare : Color.lightSquare
                if s == lastMove?.from || s == lastMove?.to || s == selected { Color.yellow.opacity(0.4) }
                if s == hint { Color.brand.opacity(0.6) }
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
