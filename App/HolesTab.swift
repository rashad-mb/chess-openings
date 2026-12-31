import SwiftUI

/// All mistakes that keep coming back, costliest first, and those that are gone.
struct HolesTab: View {
    @Environment(AppModel.self) private var model
    @State private var showsClosed = false

    var body: some View {
        VStack(spacing: 0) {
            TopRow { Segments(options: [(false, "Open"), (true, "Closed")], selection: $showsClosed) }
            if model.gameCount == 0 { NoGamesView() } else { list }
        }
    }

    @ViewBuilder
    private var list: some View {
        let shown = Array(model.holes.filter { $0.isClosed == showsClosed }.prefix(12))
        if shown.isEmpty {
            Text(showsClosed ? "None closed yet" : model.isSearching ? "Looking through your games" : "No mistake that keeps coming back")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Palette.theme.dim)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            ScrollView {
                VStack(spacing: 0) {
                    ForEach(shown) { hole in
                        Button { model.train(hole) } label: { HoleRow(hole: hole) }
                            .buttonStyle(PressStyle())
                            .accessibilityIdentifier("hole")
                        if hole.id != shown.last?.id { Palette.theme.divider.frame(height: 1) }
                    }
                }
                .background(Palette.theme.panel, in: .rect(cornerRadius: 20))
            }
            .contentMargins(.horizontal, 14, for: .scrollContent)
            .contentMargins(.vertical, 6, for: .scrollContent)
            .scrollBounceBehavior(.basedOnSize)
        }
    }
}

/// The answer that the player keeps allowing, on the board after their move.
private struct HoleRow: View {
    let hole: Hole

    var body: some View {
        let theme = Palette.theme, spot = hole.spots[0], position = (spot.path + [spot.move!]).position
        HStack(spacing: 14) {
            BoardView(position: position, side: hole.side, arrows: [Arrow(move: spot.answer!, color: theme.bad)])
                .frame(width: 84, height: 84)
                .allowsHitTesting(false)
            VStack(alignment: .leading, spacing: 3) {
                Text(position.san(spot.answer!)).font(.system(size: 17, weight: .semibold)).foregroundStyle(hole.isClosed ? theme.good : theme.bad)
                Text(hole.name).font(.system(size: 15))
                Dots(hole: hole, limit: 13).padding(.top, 6)
            }
            .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 13)
        .contentShape(.rect)
    }
}

/// The player's real games that came near the hole, oldest first: red where they fell in, green where they stayed out, and
/// hollow for those still missing until it counts as closed. Up to `limit`.
struct Dots: View {
    let hole: Hole
    let limit: Int

    var body: some View {
        let theme = Palette.theme, missing = hole.isClosed ? 0 : max(0, hole.needed - hole.streak)
        let shown = Array(hole.games.suffix(max(6, limit - missing)))
        HStack(spacing: 4) {
            ForEach(shown.indices, id: \.self) { Circle().fill(shown[$0] ? theme.bad : theme.good).frame(width: 10, height: 10) }
            ForEach(0..<missing, id: \.self) { _ in Circle().strokeBorder(theme.branch, lineWidth: 2).frame(width: 10, height: 10) }
        }
        .accessibilityElement()
        .accessibilityLabel("Fell in \(hole.fell) of \(hole.games.count) games. Closed after \(missing) more without it.")
    }
}
