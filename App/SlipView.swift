import SwiftUI

/// A move that gave something away.
struct Slip: Hashable {
    let path: [Move]
    let position: Position
    /// What the engine would rather have played, best first. Never empty.
    let best: [EngineMove]
    /// The move, and what follows it.
    let played: EngineMove

    var move: Move { played.move }
    var better: Move { best[0].move }
    var name: String { position.san(move) }
    var lines: [EngineMove] { best + [played] }

    /// Winning chance given away, in percentage points.
    var cost: Double { Verdict.winChance(best[0].score) - Verdict.winChance(played.score) }

    /// What goes wrong, in words. Nil when the engine's lines are too short to tell how things settle.
    var problem: String? {
        let lines = [played, best[0]].map { Continuation(start: position, moves: $0.line) }
        let settled = lines.map { $0.settled(minimum: 8) }
        if zip(lines, settled).contains(where: { $0.moves.count == $1.moves.count }) { return nil }
        return Explanation(played: settled[0], better: settled[1]).problem
    }
}

/// Who stands better: White's share is light. The player's color is at the bottom, like on the board.
struct EvaluationBar: View {
    /// White's winning chance in percent.
    let chance: Double
    let side: Side

    var body: some View {
        let own = side == .white ? chance : 100 - chance
        GeometryReader { space in
            VStack(spacing: 0) {
                color(side.other)
                color(side).frame(height: space.size.height * min(max(own / 100, 0.02), 0.98))
            }
        }
        .clipShape(.rect(cornerRadius: 3))
        .animation(.snappy, value: chance)
        .accessibilityElement()
        .accessibilityLabel("White has a \(Int(chance.rounded()))% winning chance")
    }

    private func color(_ side: Side) -> Color { side == .white ? Color(white: 0.95) : Color(white: 0.35) }
}

extension View {
    /// Puts an evaluation bar to the left of a board, as high as the board.
    func evaluated(_ chance: Double, side: Side, width: CGFloat) -> some View {
        overlay(alignment: .leading) { EvaluationBar(chance: chance, side: side).frame(width: width).offset(x: -width - 5) }
            .padding(.leading, width + 5)
    }

    /// For the board of a screen that doesn't scroll: it takes the space that everything else leaves. `score` is the
    /// evaluation in centipawns for White.
    func filling(score: Int?, side: Side) -> some View {
        evaluated(Verdict.winChance(score ?? 0), side: side, width: 10)
            .padding(.horizontal, 8)
            .frame(maxWidth: .infinity)
            .layoutPriority(1)
    }
}

/// A slip on the board, with the engine's lines to play out. It starts with the player's move, just played.
@MainActor @Observable
final class LinePlayer {
    /// How many moves of a line fit in a row.
    static let shown = 6

    let slip: Slip
    private(set) var line: EngineMove
    private var step = 1
    @ObservationIgnored private var player: Task<Void, Never>?

    init(_ slip: Slip) {
        self.slip = slip
        line = slip.played
    }

    private var moves: [Move] { Array(line.line.prefix(LinePlayer.shown)) }
    var position: Position { moves.prefix(step).reduce(slip.position) { $0.after($1) } }
    var lastMove: Move? { step > 0 ? moves[step - 1] : slip.path.last }
    /// Index of the move on the board.
    var current: Int { step - 1 }
    /// The evaluation of the line, in centipawns for White.
    var score: Int { slip.position.turn == .white ? line.score : -line.score }

    /// Plays a line, slowly enough to follow.
    func show(_ line: EngineMove) {
        player?.cancel()
        self.line = line
        step = 0
        player = Task {
            while step < moves.count {
                try? await Task.sleep(for: .milliseconds(step == 0 ? 400 : 900))
                if Task.isCancelled { return }
                step += 1
            }
        }
    }

    func stop() { player?.cancel() }
}

/// What was wrong with a move, and the engine's lines. Tapping one plays it on the board.
struct SlipPanel: View {
    let player: LinePlayer
    let title: String
    let color: Color
    let note: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.headline).foregroundStyle(color)
            if let note { Text(note).font(.subheadline).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true) }
            VStack(spacing: 0) {
                ForEach(player.slip.lines, id: \.move) { row($0) }
            }
            .background(Color(.secondarySystemGroupedBackground))
            .clipShape(.rect(cornerRadius: 14))
        }
        .padding(.horizontal)
        .onDisappear { player.stop() }
    }

    private func row(_ line: EngineMove) -> some View {
        let slip = player.slip, isPlayed = line.move == slip.move, isShown = line.move == player.line.move
        return Button { player.show(line) } label: {
            HStack(spacing: 10) {
                Image(systemName: isPlayed ? "xmark.circle.fill" : "checkmark.circle.fill")
                    .foregroundStyle(isPlayed ? Color.loss : Color.win)
                    .accessibilityLabel(isPlayed ? "Your move" : "Better")
                Text(evaluation(line.score, mover: slip.position.turn))
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .frame(width: 46, alignment: .leading)
                MoveText(
                    start: slip.position, ply: slip.path.count, moves: Array(line.line.prefix(LinePlayer.shown)),
                    current: isShown ? player.current : nil)
                    .lineLimit(1)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12)
            .frame(height: 44)
            .background(isShown ? Color(.tertiarySystemGroupedBackground) : .clear)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityHint("Plays this line on the board")
    }
}
