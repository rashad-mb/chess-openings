import SwiftUI

/// Practice apart from the opening steps: answers to moves the player often meets, and playing on.
struct PuzzlesView: View {
    @Environment(AppModel.self) private var model
    @State private var side = Side.white
    @State private var puzzles: PuzzleSession?
    @State private var playOn: PlayOnSession?

    var body: some View {
        let answers = model.puzzles[side] ?? []
        let starts = model.frequentStarts(side)
        NavigationStack {
            VStack(spacing: 16) {
                card("Answer the move", answers.first?.path, waiting: "Ready when your moves are checked") {
                    puzzles = PuzzleSession(model: model, side: side)
                }
                card(
                    "Play on", starts.max { ($0.value.count, $1.key) < ($1.value.count, $0.key) }?.value.first, waiting: "Needs a few more games"
                ) { playOn = PlayOnSession(model: model, side: side, starts: starts, isFrequent: true) }
            }
            .padding()
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .night()
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
            .fullScreenCover(item: $puzzles) { PuzzleView(session: $0) }
            .fullScreenCover(item: $playOn) { PlayOnView(session: $0) }
        }
    }

    /// A kind of practice: its first position, next to the place that it belongs to.
    private func card(_ title: String, _ path: [Move]?, waiting: String, start: @escaping () -> Void) -> some View {
        let opening = path.flatMap { model.book.name(of: $0)?.family }
        return VStack(alignment: .leading, spacing: 12) {
            Text(title).font(.sign(22))
            // Two squares of one size, as large as the card allows.
            HStack(spacing: 12) {
                Color.clear
                    .overlay {
                        if let place = model.places.of(opening ?? "") { SceneView(drawing: place, lights: 0.6, part: place.round, isDark: path == nil) }
                    }
                    .overlay(alignment: .bottom) { if let opening { SignView(signName(opening), size: 13).padding(8) } }
                    .clipShape(.rect(cornerRadius: 6))
                    .aspectRatio(1, contentMode: .fit)
                BoardView(position: (path ?? []).position, side: side, lastMove: path?.last)
                    .allowsHitTesting(false)
            }
            .aspectRatio(CGSize(width: 2.08, height: 1), contentMode: .fit)
            .frame(maxWidth: .infinity)
            if path == nil {
                Text(waiting).foregroundStyle(.secondary)
            } else {
                Button(action: start) { Text("Start").frame(maxWidth: .infinity) }.prominent()
            }
        }
        .padding(16)
        .background(Color.card, in: .rect(cornerRadius: 24))
        .contentShape(.rect(cornerRadius: 24))
        .onTapGesture { if path != nil { start() } }
    }
}
