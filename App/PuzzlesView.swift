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
            ScrollView {
                VStack(spacing: 16) {
                    section(
                        "Answer the move",
                        answers.isEmpty ? "Ready when your moves are checked" : "Find your reply to a move you often meet, and the \(Puzzle.moves - 1) good moves after it.",
                        answers.first?.path
                    ) { puzzles = PuzzleSession(model: model, side: side) }
                    section(
                        "Play on",
                        starts.isEmpty ? "Needs a few more games" : "Start from positions you often get, and find \(PlayOn.moves) good moves.",
                        starts.max { ($0.value.count, $1.key) < ($1.value.count, $0.key) }?.value.first
                    ) { playOn = PlayOnSession(model: model, side: side, starts: starts, isFrequent: true) }
                }
                .padding()
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
            .fullScreenCover(item: $puzzles) { PuzzleView(session: $0) }
            .fullScreenCover(item: $playOn) { PlayOnView(session: $0) }
        }
    }

    private func section(_ title: String, _ text: String, _ path: [Move]?, start: @escaping () -> Void) -> some View {
        VStack(spacing: 16) {
            HStack(spacing: 16) {
                if let path { BoardView(position: path.position, side: side, lastMove: path.last).frame(width: 116) }
                VStack(alignment: .leading, spacing: 6) {
                    Text(title).font(.title3.bold())
                    Text(text).foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
            }
            Button(action: start) { Text("Start").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .prominent()
                .disabled(path == nil)
        }
        .card()
    }
}
