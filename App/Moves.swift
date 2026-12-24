import SwiftUI

/// "4. b4" for White, "4… Bg4" for Black.
func numbered(_ san: String, ply: Int) -> String { "\(ply / 2 + 1)\(ply % 2 == 0 ? "." : "…") \(san)" }

/// Moves in one line that scrolls sideways, with the current move highlighted and always in view.
struct MoveStrip: View {
    let moves: [Move]
    /// How many moves have been played; the rest are dimmed.
    let ply: Int
    /// Called with the number of moves to go to. Nil makes the strip read-only.
    var onSelect: ((Int) -> Void)?

    var body: some View {
        let names = names
        ScrollViewReader { scroll in
            ScrollView(.horizontal) {
                HStack(spacing: 2) {
                    ForEach(names.indices, id: \.self) { i in
                        if i % 2 == 0 {
                            Text("\(i / 2 + 1)").font(.caption).foregroundStyle(.tertiary).padding(.leading, i == 0 ? 0 : 8)
                        }
                        Button { onSelect?(i + 1) } label: {
                            Text(names[i])
                                .font(.subheadline.weight(i == ply - 1 ? .semibold : .regular))
                                .foregroundStyle(i < ply ? Color.primary : Color.secondary)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 4)
                                .background(i == ply - 1 ? Color.button : .clear, in: .rect(cornerRadius: 7))
                        }
                        .buttonStyle(.plain)
                        .allowsHitTesting(onSelect != nil)
                        .accessibilityLabel(numbered(names[i], ply: i))
                        .id(i)
                    }
                }
                .padding(.horizontal)
            }
            .scrollIndicators(.hidden)
            .onChange(of: ply, initial: true) { withAnimation { scroll.scrollTo(max(0, ply - 1), anchor: .center) } }
        }
        .frame(height: 30)
    }

    private var names: [String] {
        var position = Position.start
        return moves.map { move in
            defer { position = position.after(move) }
            return position.san(move)
        }
    }
}

/// Moves as flowing text: dim numbers, and the current move highlighted.
struct MoveText: View {
    let start: Position
    /// Moves played before `start`, for the numbering.
    let ply: Int
    let moves: [Move]
    var current: Int?

    var body: some View {
        var position = start
        var text = AttributedString()
        for (i, move) in moves.enumerated() {
            if (ply + i) % 2 == 0 || i == 0 {
                var number = AttributedString("\((ply + i) / 2 + 1)\((ply + i) % 2 == 0 ? "." : "…")\u{00A0}")
                number.swiftUI.foregroundColor = Color.secondary.opacity(0.7)
                text += number
            }
            var name = AttributedString(position.san(move))
            name.swiftUI.foregroundColor = i == current ? Color.brand : Color.primary
            if i == current { name.swiftUI.font = Font.subheadline.bold() }
            text += name + AttributedString("  ")
            position = position.after(move)
        }
        return Text(text).font(.subheadline).lineSpacing(4)
    }
}

/// A list row with a small board, for a place in the repertoire.
struct LineRow: View {
    let line: [Move]
    let side: Side
    let title: String
    let subtitle: String
    let detail: String

    var body: some View {
        HStack(spacing: 14) {
            BoardView(position: line.position, side: side, lastMove: line.last)
                .frame(width: 92)
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.headline)
                Text(subtitle).font(.subheadline).lineLimit(2)
                Text(detail).font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 4)
    }

    /// The last move of a line, such as "4. b4".
    static func lastMove(_ line: [Move]) -> String {
        guard let move = line.last else { return "" }
        return numbered(Array(line.dropLast()).position.san(move), ply: line.count - 1)
    }
}
