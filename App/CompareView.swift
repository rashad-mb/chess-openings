import SwiftUI

/// Shows a wrong and a right move on a board, plays out what follows each, and explains the difference.
struct CompareView: View {
    private enum Page: Hashable { case overview, played, better }

    @Environment(AppModel.self) private var model
    let position: Position
    /// Moves that led to the position.
    let path: [Move]
    /// The worse move, if there is one to compare.
    let played: Move?
    let better: Move
    /// Shown instead of an explanation of what is wrong, for moves that aren't actually bad.
    var note: String?

    @State private var page = Page.overview
    /// How far playing out has come. Use `step`, because this is still from the other page right after switching.
    @State private var progress = 0
    @State private var playedLine: Continuation?
    @State private var betterLine: Continuation?
    @State private var player: Task<Void, Never>?

    private var side: Side { position.turn }
    /// How many moves of the shown continuation are on the board.
    private var step: Int { min(progress, shown?.moves.count ?? 0) }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Picker("Show", selection: $page) {
                Text(played == nil ? "Position" : "Compare").tag(Page.overview)
                if let played { Text("After \(position.san(played))").tag(Page.played) }
                Text("After \(position.san(better))").tag(Page.better)
            }
            .pickerStyle(.segmented)
            board
            if page != .overview { controls }
            explanation
        }
        .task {
            betterLine = await model.follow(better, in: position)
            if let played { playedLine = await model.follow(played, in: position) }
        }
        .onChange(of: page) { play() }
        .onChange(of: shown) { play() }
        .onDisappear { player?.cancel() }
    }

    private var shown: Continuation? {
        switch page {
        case .overview: nil
        case .played: playedLine
        case .better: betterLine
        }
    }

    @ViewBuilder
    private var board: some View {
        if let shown {
            BoardView(position: shown.position(after: step), side: side, lastMove: step > 0 ? shown.moves[step - 1] : path.last)
        } else {
            BoardView(
                position: position, side: side, lastMove: path.last,
                arrows: (played.map { [Arrow(move: $0, color: .wrong)] } ?? []) + [Arrow(move: better, color: .better)])
        }
    }

    @ViewBuilder
    private var controls: some View {
        if let shown {
            HStack {
                GlassEffectContainer {
                    HStack(spacing: 4) {
                        Button("Back", systemImage: "chevron.left") { go(to: step - 1) }.disabled(step == 0)
                        Button("Forward", systemImage: "chevron.right") { go(to: step + 1) }.disabled(step == shown.moves.count)
                        Button("Play again", systemImage: "arrow.counterclockwise") { play() }
                    }
                    .labelStyle(.iconOnly)
                    .buttonStyle(.glass)
                }
                Spacer()
                if step > 0 { Text(shown.position(after: step - 1).san(shown.moves[step - 1])).font(.title3.bold()) }
            }
            MoveText(start: shown.start, ply: path.count, moves: shown.moves, current: step - 1)
        } else {
            waiting
        }
    }

    private var waiting: some View {
        HStack(spacing: 10) {
            ProgressView()
            Text("Working out the next moves").foregroundStyle(.secondary)
        }
    }

    @ViewBuilder
    private var explanation: some View {
        if let betterLine, played == nil || note != nil || playedLine != nil {
            // Without a worse move there is only something good to say.
            let text = Explanation(played: playedLine ?? betterLine, better: betterLine)
            VStack(alignment: .leading, spacing: 10) {
                if let note {
                    ReasonRow(icon: "info.circle.fill", color: .secondary, text: note)
                } else if played != nil {
                    ReasonRow(icon: "xmark.circle.fill", color: .loss, text: text.problem)
                }
                ReasonRow(icon: "checkmark.circle.fill", color: .win, text: text.solution)
            }
        } else if page == .overview {
            waiting
        }
    }

    private func go(to target: Int) {
        player?.cancel()
        progress = target
    }

    /// Plays the continuation from the start, slowly enough to follow.
    private func play() {
        player?.cancel()
        progress = 0
        guard let count = shown?.moves.count else { return }
        player = Task {
            while progress < count {
                try? await Task.sleep(for: .milliseconds(progress == 0 ? 500 : 1100))
                if Task.isCancelled { return }
                progress += 1
            }
        }
    }
}

/// One sentence about a move, marked as bad or good.
struct ReasonRow: View {
    let icon: String
    let color: Color
    let text: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Image(systemName: icon).foregroundStyle(color)
            Text(text).fixedSize(horizontal: false, vertical: true)
        }
    }
}
