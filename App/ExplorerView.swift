import SwiftUI

struct TreeView: View {
    @State private var side = Side.white

    var body: some View {
        NavigationStack {
            ExplorerView(side: side, line: [])
                .id(side)
                .mainToolbar()
                .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
        }
    }
}

/// A place in the explorer that another screen can open.
struct Spot: Hashable {
    let side: Side
    let line: [Move]
}

/// A board with the moves from the player's games, their repertoire and the engine.
struct ExplorerView: View {
    @Environment(AppModel.self) private var model
    let side: Side
    @State private var line: [Move]
    /// How many moves of `line` are on the board. The rest can be stepped through again.
    @State private var ply: Int
    @State private var engine: [EngineMove] = []
    @State private var removal: Removal?
    @State private var playOn: PlayOnSession?

    private struct Removal: Identifiable {
        let move: Move
        let count: Int
        var id: Move { move }
    }

    init(side: Side, line: [Move]) {
        self.side = side
        _line = State(initialValue: line)
        _ply = State(initialValue: line.count)
    }

    private var path: [Move] { Array(line.prefix(ply)) }

    var body: some View {
        let position = path.position
        VStack(spacing: 0) {
            header
            BoardView(position: position, side: side, lastMove: path.last, onMove: play)
                .padding(.horizontal, 24)
                .layoutPriority(1) // the list below scrolls, so it gives way
            controls
            moves(position)
        }
        .night()
        .navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(item: $playOn) { PlayOnView(session: $0) }
        .task(id: position) {
            engine = []
            // Skip positions that are only passed through.
            try? await Task.sleep(for: .milliseconds(200))
            if Task.isCancelled { return }
            let found = await model.suggest(for: position)
            if !Task.isCancelled { engine = found }
        }
        .confirmationDialog(
            "Remove this move?", isPresented: .init(get: { removal != nil }, set: { if !$0 { removal = nil } }), presenting: removal
        ) { item in
            Button("Remove \(counted(item.count, "move"))", role: .destructive) { model.remove(item.move, at: position, from: side) }
        } message: { _ in
            Text("Everything that follows it goes too.")
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(model.book.name(of: path)?.name ?? "Starting position").font(.headline).lineLimit(1).padding(.horizontal)
            if line.isEmpty {
                Text("Play a move or pick one below").font(.subheadline).foregroundStyle(.secondary)
                    .frame(height: 30)
                    .padding(.horizontal)
            } else {
                MoveStrip(moves: line, ply: ply) { ply = $0 }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 8)
    }

    private var controls: some View {
        HStack {
            GlassEffectContainer {
                HStack(spacing: 4) {
                    Button("Start", systemImage: "backward.end.fill") { ply = 0 }.disabled(ply == 0)
                    Button("Back", systemImage: "chevron.left") { ply -= 1 }.disabled(ply == 0)
                    Button("Forward", systemImage: "chevron.right") { ply += 1 }.disabled(ply == line.count)
                    Button("Play on from here", systemImage: "play.fill") { playOn = PlayOnSession(model: model, side: side, starts: ["": [path]]) }
                        .disabled(ply == 0)
                }
                .labelStyle(.iconOnly)
                .buttonStyle(.glass)
            }
            Spacer()
            if !model.repertoire(side).covers(path) {
                Button("Add line", systemImage: "plus") { model.add(path, to: side) }
                    .prominent()
            }
        }
        .padding(.horizontal)
        .padding(.vertical, 10)
    }

    private func play(_ move: Move) {
        if ply < line.count, line[ply] == move {
            ply += 1
        } else {
            line = path + [move]
            ply += 1
        }
    }

    // MARK: Moves

    private struct Row: Identifiable {
        let move: Move
        var tally: Tally?
        var score: Int?
        var id: Move { move }
    }

    private func rows(_ position: Position) -> [Row] {
        let key = position.key
        var rows = (model.tree(side)[key]?.branches ?? []).map { Row(move: $0.move, tally: $0.tally) }
        for move in model.repertoire(side).moves(at: key).map(\.move) + engine.map(\.move) where !rows.contains(where: { $0.move == move }) {
            rows.append(Row(move: move))
        }
        for i in rows.indices { rows[i].score = engine.first { $0.move == rows[i].move }?.score ?? model.score(of: rows[i].move, in: position) }
        return rows
    }

    private func moves(_ position: Position) -> some View {
        let rows = rows(position)
        return ScrollView {
            LazyVStack(spacing: 0) {
                ForEach(rows) { row in
                    HStack(spacing: 4) {
                        Button { play(row.move) } label: { label(row, position) }
                            .buttonStyle(.plain)
                        mark(row.move, position)
                    }
                    .padding(.leading)
                    .padding(.trailing, 8)
                    Divider().padding(.leading)
                }
            }
        }
        .overlay {
            if rows.isEmpty && position.legalMoves().isEmpty { Text("Game over").foregroundStyle(.secondary) }
        }
    }

    private func label(_ row: Row, _ position: Position) -> some View {
        HStack(spacing: 12) {
            Text(position.san(row.move)).font(.body.weight(.semibold)).frame(width: 62, alignment: .leading)
            if let tally = row.tally {
                Text("\(tally.total)").foregroundStyle(.secondary).frame(width: 44, alignment: .trailing)
                ResultBar(tally: tally)
                Text(tally.percent).frame(width: 46, alignment: .trailing)
            } else {
                Text("Not in your games").foregroundStyle(.secondary).frame(maxWidth: .infinity, alignment: .leading)
            }
            Text(row.score.map { evaluation($0, mover: position.turn) } ?? "")
                .foregroundStyle(.secondary)
                .frame(width: 42, alignment: .trailing)
        }
        .font(.subheadline)
        .monospacedDigit()
        .lineLimit(1)
        .minimumScaleFactor(0.8)
        .frame(minHeight: 44)
        .contentShape(.rect)
    }

    @ViewBuilder
    private func mark(_ move: Move, _ position: Position) -> some View {
        let repertoire = model.repertoire(side)
        if position.turn == side {
            let saved = repertoire.contains(move, at: position.key)
            Button(saved ? "Remove from repertoire" : "Add to repertoire", systemImage: saved ? "bookmark.fill" : "bookmark") {
                saved ? askToRemove(move, position) : model.add(path + [move], to: side)
            }
            .labelStyle(.iconOnly)
            .frame(width: 44, height: 44)
        } else {
            let answered = !repertoire.answers(at: position.after(move).key).isEmpty
            Image(systemName: answered ? "checkmark" : "circle.dotted")
                .foregroundStyle(answered ? AnyShapeStyle(.tint) : AnyShapeStyle(.tertiary))
                .frame(width: 44, height: 44)
                .accessibilityLabel(answered ? "Answered in your repertoire" : "No answer in your repertoire")
        }
    }

    private func askToRemove(_ move: Move, _ position: Position) {
        var smaller = model.repertoire(side)
        let before = smaller.count
        smaller.remove(move, at: position)
        let count = before - smaller.count
        if count > 1 { removal = Removal(move: move, count: count) } else { model.remove(move, at: position, from: side) }
    }
}
