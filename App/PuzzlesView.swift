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
            .night()
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
            .fullScreenCover(item: $puzzles) { PuzzleView(session: $0) }
            .fullScreenCover(item: $playOn) { PlayOnView(session: $0) }
        }
    }

    /// A kind of practice, in the place that its first position belongs to.
    private func card(_ title: String, _ path: [Move]?, waiting: String, start: @escaping () -> Void) -> some View {
        ZStack {
            if let place = model.places.of(path.flatMap { model.book.name(of: $0)?.family } ?? "") {
                SceneView(drawing: place, lights: 0.6, isDark: path == nil)
            }
            LinearGradient(colors: [.night.opacity(0.55), .night.opacity(0.1)], startPoint: .leading, endPoint: .trailing)
            HStack(alignment: .center, spacing: 12) {
                VStack(alignment: .leading) {
                    SignView(title, size: 18)
                    Spacer()
                    if path == nil { Text(waiting) } else { Button("Start", action: start).prominent() }
                }
                Spacer(minLength: 0)
                if let path { BoardView(position: path.position, side: side, lastMove: path.last).frame(maxWidth: 176).allowsHitTesting(false) }
            }
            .padding(16)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .clipShape(.rect(cornerRadius: 24))
        .contentShape(.rect(cornerRadius: 24))
        .onTapGesture { if path != nil { start() } }
    }
}
