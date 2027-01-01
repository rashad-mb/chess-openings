import SwiftUI

/// One position after the other: what goes wrong, the way out, and the plan. Nothing on this screen ever moves.
struct FixTab: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(spacing: 0) {
            TopRow {
                HStack(spacing: 10) {
                    scope
                    Spacer(minLength: 0)
                    Switch(text: "Engine", isOn: model.showsLines) { model.toggleLines() }
                }
                .frame(maxWidth: .infinity)
            }
            if let spot = model.round.spot, model.gameCount > 0 { GeometryReader { game(spot, $0.size) } } else { NoGamesView() }
        }
        // Nothing waits for a screen that nobody looks at.
        .onDisappear { model.round.touch() }
    }

    /// Says where the game comes from when it isn't the mix of all openings, and leads back to it.
    @ViewBuilder
    private var scope: some View {
        if let name = model.isVisit ? "From My games" : model.branch?.name {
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

    private var allHoles: some View {
        Button { model.showsHoles = true } label: {
            HStack(spacing: 4) {
                Text("All holes").font(.system(size: 15, weight: .semibold))
                Image(systemName: "chevron.right").font(.system(size: 12, weight: .bold))
            }
            .foregroundStyle(Palette.theme.accent)
            .padding(.horizontal, 18)
            .frame(height: 40)
            .contentShape(.rect)
        }
        .buttonStyle(PressStyle())
    }

    private func game(_ spot: Spot, _ space: CGSize) -> some View {
        let round = model.round, isSmall = space.height < 600
        let row: CGFloat = isSmall ? 30 : 34
        let board = max(100, min(space.width - 34, space.height - row * 2 - 170 - (isSmall ? 8 : 20)))
        return VStack(spacing: 0) {
            // Keeps its height when it is empty, so the board never moves.
            Color.clear
                .frame(height: row * 2 + 6)
                .overlay(alignment: .top) { engine(row).padding(.horizontal, 10) }
            NoteLine(note: round.note)
            HStack(spacing: 6) {
                EvaluationBar(whiteChance: round.whiteChance, side: round.side)
                self.board.frame(width: board, height: board)
            }
            .frame(height: board)
            Color.clear
                .overlay(alignment: .top) {
                    Group {
                        if let hole = model.hole(spot) {
                            Track(hole: hole, isSmall: isSmall)
                        } else if let text = model.standIn {
                            VStack(alignment: .leading, spacing: isSmall ? 0 : 4) {
                                Text(text.state).font(.system(size: isSmall ? 15 : 17, weight: .semibold))
                                Text(text.position).font(.system(size: isSmall ? 13 : 15)).foregroundStyle(Palette.theme.dim)
                            }
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                    .padding(EdgeInsets(top: isSmall ? 5 : 10, leading: 18, bottom: 0, trailing: 18))
                }
                // Beside the dots, and at the same place without them.
                .overlay(alignment: .topTrailing) { allHoles.padding(.top, isSmall ? 30 : 43) }
            HStack(spacing: 8) {
                step("chevron.left", "Back a move", round.canGoBack) { round.step(-1) }
                step("chevron.right", "Forward a move", round.isBack) { round.step(1) }
                Switch(text: "Hint", isOn: false) { round.help() }.disabled(!round.canHint).opacity(round.canHint ? 1 : 0.35)
                Spacer(minLength: 0)
                Button("Next") { model.next() }.buttonStyle(KeyStyle(isQuiet: round.phase != .ended))
            }
            .padding(.horizontal, 14)
            .frame(height: 60)
        }
    }

    private var board: some View {
        let round = model.round, theme = Palette.theme
        let hint = round.phase == .asking && !round.isBack ? round.hint : nil
        let warning = round.isBack || round.hintStep == 2 ? nil : round.warning
        // Before the player takes something protected, there is no answer to it yet.
        let isGrabNext = warning?.grab.map { $0.move != round.shown.last } ?? false
        let play: ((Move) -> Void)? = round.phase == .asking && !round.isBack ? { round.play($0) } : nil
        return BoardView(
            position: round.shown.position, side: round.side, lastMove: round.shown.last,
            // Only one kind of arrow at a time, and the hint comes first.
            arrows: round.hintStep == 2 ? hint.map { [Arrow(move: $0, color: theme.accent)] } ?? [] : [],
            hint: round.hintStep == 1 ? hint?.from : nil,
            warning: warning.map { Warning(answer: isGrabNext ? $0.grab!.move : $0.answer, guardian: $0.guardian) },
            plan: round.phase == .ended && !round.isBack ? round.plan : [],
            hasNotation: true, good: round.good, bad: round.bad, onTouch: { round.touch() }, onMove: play)
    }

    private func step(_ icon: String, _ label: String, _ isEnabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Palette.theme.dim)
                .frame(width: 44, height: 42)
                .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(Palette.theme.outline, lineWidth: 2) }
                .contentShape(.rect)
        }
        .buttonStyle(PressStyle())
        .disabled(!isEnabled)
        .opacity(isEnabled ? 1 : 0.35)
        .accessibilityLabel(label)
    }

    // MARK: Engine

    private func engine(_ row: CGFloat) -> some View {
        let round = model.round
        return VStack(spacing: 0) {
            if let lines = round.lines {
                ForEach(lines.moves, id: \.move) { item in
                    Button { round.preview(item) } label: { line(lines, item).frame(height: row) }
                        .buttonStyle(PressStyle())
                        .disabled(lines.isOld)
                        .opacity(lines.isOld ? 0.3 : 1)
                        .accessibilityHint("Plays this line")
                        .accessibilityIdentifier("line")
                }
            }
        }
    }

    private func line(_ lines: Round.Lines, _ item: ScoredMove) -> some View {
        HStack(spacing: 9) {
            Text(evaluation(item.score, mover: lines.path.count % 2 == 0 ? .white : .black)).fontWeight(.semibold).frame(width: 46, alignment: .leading)
            words(lines.path, Array(item.line.prefix(8)))
            Spacer(minLength: 0)
        }
        .font(.system(size: 15))
        .lineLimit(1)
        .padding(.horizontal, 8)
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

/// One label and one short value, always on the same line.
private struct NoteLine: View {
    let note: Round.Note

    var body: some View {
        let theme = Palette.theme
        ZStack(alignment: .leading) {
            HStack(spacing: 8) {
                Text(note.label).foregroundStyle(theme.dim)
                Text(note.value).fontWeight(.semibold).foregroundStyle(note.isGood.map { $0 ? theme.good : theme.bad } ?? theme.text)
            }
            .font(.system(size: 18))
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .id(note)
            .transition(.asymmetric(insertion: .opacity, removal: .identity))
        }
        .animation(.easeOut(duration: 0.18), value: note)
        .padding(.horizontal, 18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .frame(height: 40)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("note")
    }
}

/// What the player's real games say about the hole.
private struct Track: View {
    let hole: Hole
    let isSmall: Bool

    var body: some View {
        let theme = Palette.theme
        VStack(alignment: .leading, spacing: isSmall ? 5 : 9) {
            HStack(spacing: 8) {
                field("Your games", hole.games.count, theme.text)
                field("Fell in", hole.fell, theme.bad)
                field("Stayed out", hole.games.count - hole.fell, theme.good)
                field("Punished", hole.punished, theme.text)
            }
            Dots(hole: hole, limit: 18, size: isSmall ? 8 : 9, gap: isSmall ? 3 : 3.5)
        }
    }

    private func field(_ label: String, _ value: Int, _ color: Color) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(label).font(.system(size: 12, weight: .semibold)).foregroundStyle(Palette.theme.dim)
            Text("\(value)").font(.system(size: isSmall ? 15 : 18, weight: .semibold)).foregroundStyle(color)
        }
        .lineLimit(1)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// A quiet button that can stay on.
private struct Switch: View {
    let text: String
    let isOn: Bool
    let action: () -> Void

    var body: some View {
        let theme = Palette.theme
        Button(action: action) {
            Text(text)
                .font(.system(size: 15, weight: .semibold))
                .lineLimit(1)
                .fixedSize()
                .foregroundStyle(isOn ? theme.accent : theme.dim)
                .padding(.horizontal, 13)
                .frame(height: 42)
                .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(isOn ? theme.accent : theme.outline, lineWidth: 2) }
                .contentShape(.rect)
        }
        .buttonStyle(PressStyle())
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}
