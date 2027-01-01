import SwiftUI

/// All mistakes that keep coming back, costliest first, those that happened twice, and those that are gone.
struct HolesList: View {
    @Environment(AppModel.self) private var model
    @State private var showsClosed = false

    var body: some View {
        VStack(spacing: 0) {
            TopRow(back: back) { Segments(options: [(false, "Open"), (true, "Closed")], selection: $showsClosed) }
            if model.gameCount == 0 { NoGamesView() } else {
                list
                if model.isSearching { SearchProgress().padding(EdgeInsets(top: 10, leading: 20, bottom: 12, trailing: 20)) }
            }
        }
        // As everywhere on the iPhone, a swipe from the left edge leads back.
        .contentShape(.rect)
        .simultaneousGesture(DragGesture(minimumDistance: 20).onEnded { if $0.startLocation.x < 30, $0.translation.width > 60 { back() } })
    }

    private func back() { model.showsHoles = false }

    @ViewBuilder
    private var list: some View {
        let shown = Array(model.holes.filter { $0.isClosed == showsClosed }.prefix(12))
        let twice = showsClosed ? [] : Array(model.twice.prefix(12))
        if shown.isEmpty, twice.isEmpty {
            Text(showsClosed ? "None closed yet" : model.isSearching ? "Looking through your games" : "No mistake that keeps coming back")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Palette.theme.dim)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    rows(shown)
                    if !twice.isEmpty {
                        Text("Happened twice so far")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(Palette.theme.dim)
                            .padding(EdgeInsets(top: shown.isEmpty ? 8 : 22, leading: 6, bottom: 10, trailing: 6))
                        rows(twice)
                    }
                }
            }
            .contentMargins(.horizontal, 14, for: .scrollContent)
            .contentMargins(.vertical, 6, for: .scrollContent)
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    private func rows(_ holes: [Hole]) -> some View {
        VStack(spacing: 0) {
            ForEach(holes) { hole in
                Button { model.train(hole) } label: { HoleRow(hole: hole) }
                    .buttonStyle(PressStyle())
                    .accessibilityIdentifier("hole")
                if hole.id != holes.last?.id { Palette.theme.divider.frame(height: 1) }
            }
        }
        .background(Palette.theme.panel, in: .rect(cornerRadius: 20))
    }
}

/// How far the search through the games is.
struct SearchProgress: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let theme = Palette.theme
        let share = model.searchedShare
        let number = IntegerFormatStyle<Int>.number.locale(Locale(identifier: "en_GB"))
        HStack(spacing: 12) {
            GeometryReader { space in
                Capsule().fill(theme.raised)
                Capsule().fill(theme.accent).frame(width: space.size.width * share).animation(.easeOut(duration: 0.3), value: share)
            }
            .frame(height: 6)
            Text(
                model.isSyncing ? model.syncStatus : model.searched < model.searchable
                    ? "\(model.searched.formatted(number)) of \(model.searchable.formatted(number)) games" : "Checking what stood out")
                .font(.system(size: 14, weight: .semibold))
                .monospacedDigit()
                .foregroundStyle(theme.dim)
                .fixedSize()
        }
        .frame(height: 18)
        .accessibilityElement(children: .combine)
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
                // Two games say too little about when it is gone.
                if hole.isConfirmed { Dots(hole: hole, limit: 13, size: 8, gap: 3).frame(minWidth: 0, maxWidth: .infinity, alignment: .leading).clipped().padding(.top, 6) }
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
    var size: CGFloat = 10
    var gap: CGFloat = 4

    var body: some View {
        let theme = Palette.theme, missing = hole.isClosed ? 0 : max(0, hole.needed - hole.streak)
        let shown = Array(hole.games.suffix(max(4, limit - missing)))
        HStack(spacing: gap) {
            ForEach(shown.indices, id: \.self) { Circle().fill(shown[$0] ? theme.bad : theme.good).frame(width: size, height: size) }
            ForEach(0..<missing, id: \.self) { _ in Circle().strokeBorder(theme.branch, lineWidth: size / 5).frame(width: size, height: size) }
        }
        .accessibilityElement()
        .accessibilityLabel("Fell in \(hole.fell) of \(hole.games.count) games. Closed after \(missing) more without it.")
    }
}
