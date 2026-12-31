import SwiftUI

/// The training: one board, one loop.
struct BoardTab: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(spacing: 0) {
            TopRow { scope }
            if model.round.moment == nil || model.gameCount == 0 { NoGamesView() } else { GeometryReader { game($0.size) } }
        }
    }

    /// Says where the game comes from when it isn't the mix of all openings, and leads back to it.
    @ViewBuilder
    private var scope: some View {
        if let name = model.round.isVisit ? "From My games" : model.round.branch?.name {
            Button { model.leaveScope() } label: {
                HStack(spacing: 7) {
                    Text(name).font(.system(size: 15, weight: .semibold)).lineLimit(1)
                    Image(systemName: "xmark").font(.system(size: 12, weight: .bold)).foregroundStyle(Palette.theme.dim)
                }
                .padding(.horizontal, 13)
                .frame(height: 36)
                .background(Palette.theme.raised, in: .rect(cornerRadius: 12))
            }
            .buttonStyle(PressStyle())
            .accessibilityHint("Leaves it")
        }
    }

    private func game(_ space: CGSize) -> some View {
        // The words and the lines below need their space on every phone.
        let round = model.round, isSmall = space.height < 600
        let row: CGFloat = isSmall ? 26 : 36
        let board = min(space.width - 40, space.height - row * 3 - 64 - (isSmall ? 74 : 100))
        return VStack(spacing: 0) {
            Comment(text: round.text, isSmall: isSmall)
                .padding(.horizontal, 22)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            HStack(spacing: 6) {
                EvaluationBar(whiteChance: round.whiteChance, side: round.side)
                self.board
            }
            .frame(height: max(board, 100))
            // Keeps its height when it is empty, so the board never moves.
            Color.clear
                .frame(height: row * 3 + 6)
                .overlay(alignment: .top) {
                    HelperView(isSmall: isSmall, row: row).padding(EdgeInsets(top: 6, leading: 14, bottom: 0, trailing: 14))
                }
            HStack(spacing: space.width < 380 ? 5 : 8) {
                ForEach(Helper.allCases, id: \.self) { helper in
                    toggle(helper.rawValue, isOn: model.helper == helper) { round.toggle(helper) }
                }
                toggle("Hint", isOn: false) { round.help() }.disabled(!round.canHint).opacity(round.canHint ? 1 : 0.35)
                Spacer(minLength: 0)
                Button("Next game") { model.next() }.buttonStyle(KeyStyle(isQuiet: round.phase != .ended))
            }
            .padding(.horizontal, 14)
            .frame(height: 60)
        }
        // Nothing waits for a screen that nobody looks at.
        .onDisappear { round.touch() }
    }

    private var board: some View {
        let round = model.round, theme = Palette.theme
        let isStill = round.phase == .asking || round.phase == .ended
        var arrows: [Arrow] = []
        // Only one kind of arrow at a time, and the hint comes first.
        if isStill, round.hintStep == 2, let hint = round.hint {
            arrows = [Arrow(move: hint, color: theme.accent)]
        } else if isStill, model.helper == .plan {
            arrows = (round.plan ?? []).flatMap(\.moves).map { Arrow(move: $0, color: theme.accent) }
        }
        let marked: Square? = round.hintStep == 1 && round.phase == .asking ? round.hint?.from : nil
        let play: ((Move) -> Void)? = round.phase == .asking ? { round.play($0) } : nil
        return BoardView(
            position: round.shown.position, side: round.side, lastMove: round.shown.last, arrows: arrows, hint: marked,
            good: round.good, bad: round.bad, onTouch: { round.touch() }, onMove: play)
    }

    private func toggle(_ text: String, isOn: Bool, action: @escaping () -> Void) -> some View {
        let theme = Palette.theme
        return Button(action: action) {
            Text(text)
                .font(.system(size: 15, weight: .semibold))
                .lineLimit(1)
                .fixedSize()
                .foregroundStyle(isOn ? theme.accent : theme.dim)
                .padding(.horizontal, 12)
                .frame(height: 42)
                .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(isOn ? theme.accent : theme.outline, lineWidth: 2) }
                .contentShape(.rect)
        }
        .buttonStyle(PressStyle())
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

private struct Comment: View {
    let text: String
    let isSmall: Bool

    var body: some View {
        let isLong = text.count > 95
        Text(text)
            .font(.system(size: isSmall ? (isLong ? 15 : 17) : isLong ? 17 : 20, weight: .semibold))
            .lineSpacing(3)
            .minimumScaleFactor(0.8)
            .contentTransition(.opacity)
            .animation(.easeOut(duration: 0.2), value: text)
            .accessibilityIdentifier("comment")
    }
}

/// The plan or the engine's lines, whichever is open.
private struct HelperView: View {
    @Environment(AppModel.self) private var model
    let isSmall: Bool
    let row: CGFloat

    var body: some View {
        let round = model.round, theme = Palette.theme
        if let note = round.note {
            Text(note)
                .font(.system(size: isSmall ? 14 : 16, weight: .semibold))
                .foregroundStyle(model.helper == .plan && round.plan?.isEmpty == false ? theme.accent : theme.dim)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else if model.helper == .engine, let comparison = round.comparison {
            VStack(spacing: 0) {
                ForEach(comparison.moves, id: \.self) { item in
                    Button { round.preview(item) } label: { line(comparison, item) }
                        .buttonStyle(PressStyle())
                        .accessibilityHint("Plays this line")
                }
            }
        }
    }

    private func line(_ comparison: Round.Comparison, _ item: ScoredMove) -> some View {
        let theme = Palette.theme, isWrong = comparison.isWrong(item)
        return HStack(spacing: 9) {
            Image(systemName: isWrong ? "xmark" : "checkmark")
                .font(.system(size: 13, weight: .bold))
                .foregroundStyle(isWrong ? theme.bad : theme.good)
                .frame(width: 18)
                .accessibilityLabel(isWrong ? "Costly" : "Good")
            Text(evaluation(item.score, mover: comparison.path.position.turn)).fontWeight(.semibold).frame(width: 46, alignment: .leading)
            words(comparison.path, Array(item.line.prefix(8)))
            Spacer(minLength: 0)
        }
        .font(.system(size: 15))
        .lineLimit(1)
        .padding(.horizontal, 8)
        .frame(height: row)
        .background(item.move == comparison.played && !comparison.isBad ? theme.raised : .clear, in: .rect(cornerRadius: 9))
        .contentShape(.rect)
    }

    /// "5… Qa5 6. Bd2", with the first move in color.
    private func words(_ path: [Move], _ moves: [Move]) -> Text {
        let theme = Palette.theme
        var position = path.position
        var text = AttributedString()
        for (i, move) in moves.enumerated() {
            let ply = path.count + i
            if ply % 2 == 0 || i == 0 {
                var number = AttributedString("\(ply / 2 + 1)\(ply % 2 == 0 ? "." : "…") ")
                number.foregroundColor = theme.faint
                text += number
            }
            var san = AttributedString(position.san(move) + " ")
            if i == 0 {
                san.foregroundColor = theme.accent
                san.font = .system(size: 15, weight: .semibold)
            }
            text += san
            position = position.after(move)
        }
        return Text(text)
    }
}
