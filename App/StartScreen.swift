import SwiftUI

/// The first screen after installing: a board shows what the app does, and one question follows.
struct StartScreen: View {
    @Environment(AppModel.self) private var model
    @State private var name = ""
    @State private var demo = Demo()
    @State private var replay = Replay()
    @Environment(\.accessibilityReduceMotion) private var isCalm
    @FocusState private var isTyping: Bool

    var body: some View {
        // Set as soon as the player is known to exist.
        let isLoading = model.isStarting && model.player != nil
        GeometryReader { space in
            // The keyboard takes most of the board's place.
            let board = min(space.size.width, space.size.height - 365)
            VStack(spacing: 0) {
                HStack(spacing: 10) {
                    Image("logo").resizable().scaledToFit().frame(width: 34).clipShape(.rect(cornerRadius: 9))
                    Text("Patzer").font(.system(size: 17, weight: .semibold))
                }
                .frame(height: 38)
                Spacer(minLength: 0)
                let text = isLoading ? "Looking through your games" : demo.text
                ZStack {
                    Text(text)
                        .font(.system(size: 20, weight: .semibold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                        .id(text)
                        .transition(.asymmetric(insertion: .opacity, removal: .identity))
                }
                    .animation(.easeOut(duration: 0.26), value: text)
                    .frame(height: 46, alignment: .top)
                if board > 90 {
                    let moves = isLoading ? replay.moves : demo.moves
                    BoardView(
                        position: moves.position, side: isLoading ? replay.side : .white, lastMove: moves.last,
                        arrows: isLoading ? replay.slip.map { [Arrow(move: $0, color: Palette.theme.bad)] } ?? [] : [],
                        warning: isLoading ? nil : demo.warning.map { Warning(answer: $0, guardian: nil) }, corners: 10, good: demo.good)
                        .frame(width: board, height: board)
                    Group { if isLoading { ReplayLine(replay: replay) } else { HStack(spacing: 7) { ForEach(0..<9, id: \.self, content: dot) } } }
                        .frame(width: board, height: 31, alignment: .bottom)
                }
                Spacer(minLength: 0)
                Group { if isLoading { Facts() } else { question } }
                    .frame(maxWidth: .infinity, alignment: .top)
                    .frame(height: 196, alignment: .top)
                    .padding(.top, 20)
            }
            .frame(maxWidth: .infinity)
        }
        .padding(.horizontal, 24)
        .padding(.vertical, 14)
        .background(Palette.theme.background, ignoresSafeAreaEdges: .all)
        .task(id: isLoading) { if isLoading { await replay.run(model, isCalm: isCalm) } else { await demo.run() } }
    }

    private var question: some View {
        let theme = Palette.theme
        return VStack(alignment: .leading, spacing: 0) {
            NameField(name: $name, onDone: go).focused($isTyping)
            Text(model.startError ?? " ")
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(theme.bad)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .padding(.horizontal, 4)
                .frame(height: 32)
            Button(action: go) { Text("Find my mistakes").frame(maxWidth: .infinity) }
                .buttonStyle(KeyStyle())
                .disabled(model.isStarting || name.trimmingCharacters(in: .whitespaces).isEmpty)
            Button { model.startAsGuest() } label: { Text("I’m new to openings").frame(maxWidth: .infinity) }
                .buttonStyle(KeyStyle(isQuiet: true))
                .disabled(model.isStarting)
                .padding(.top, 10)
        }
    }

    private func go() {
        isTyping = false
        model.start(name)
    }

    private func dot(_ i: Int) -> some View {
        let theme = Palette.theme, isIn = i < Demo.fell, isOut = !isIn && i < Demo.fell + demo.closed
        return Circle()
            .fill(isIn ? theme.bad : isOut ? theme.good : .clear)
            .overlay { if !isIn, !isOut { Circle().strokeBorder(theme.branch, lineWidth: 2) } }
            .frame(width: 12, height: 12)
            .animation(.easeOut(duration: 0.25), value: isOut)
            .accessibilityHidden(true)
    }
}

/// Asks for the player's name on chess.com.
struct NameField: View {
    @Binding var name: String
    let onDone: () -> Void

    var body: some View {
        let theme = Palette.theme
        TextField("Your chess.com name", text: $name, prompt: Text("Your chess.com name").foregroundStyle(theme.dim))
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .textContentType(.username)
            .submitLabel(.go)
            .onSubmit(onDone)
            .font(.system(size: 18, weight: .semibold))
            .padding(.horizontal, 18)
            .frame(height: 54)
            .background(theme.panel, in: .rect(cornerRadius: 16))
            .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(theme.outline, lineWidth: 2) }
    }
}

/// The player's own latest games, one after the other, while the search runs. Where it has found a mistake, they stop at it.
@MainActor @Observable
private final class Replay {
    private(set) var moves: [Move] = []
    private(set) var side = Side.white
    private(set) var opening = ""
    private(set) var slip: Move?

    func run(_ model: AppModel, isCalm: Bool) async {
        func rest(_ milliseconds: Int) async throws { try await Task.sleep(for: .milliseconds(milliseconds)) }
        var seen = Set<String>()
        do {
            while true {
                let left = model.replays.filter { !seen.contains($0.id) }
                // What has a mistake comes first.
                guard let game = left.first(where: { $0.slip != nil }) ?? left.first else {
                    seen = []
                    try await rest(200)
                    continue
                }
                seen.insert(game.id)
                slip = nil
                side = game.side
                opening = game.opening
                moves = []
                try await rest(500)
                if !isCalm {
                    for count in 1..<max(1, game.path.count) {
                        moves = Array(game.path.prefix(count))
                        try await rest(260)
                    }
                }
                moves = game.path
                try await rest(450)
                slip = game.slip
                try await rest(slip != nil || isCalm ? 2200 : 700)
            }
        } catch {
            // The first position is on the board.
        }
    }
}

/// How far the search is, along the edge of the board, and the game that the board shows.
private struct ReplayLine: View {
    @Environment(AppModel.self) private var model
    let replay: Replay

    var body: some View {
        let theme = Palette.theme
        VStack(spacing: 6) {
            GeometryReader { space in
                Capsule().fill(theme.raised)
                Capsule().fill(theme.accent).frame(width: space.size.width * model.searchedShare).animation(.easeOut(duration: 0.3), value: model.searchedShare)
            }
            .frame(height: 3)
            HStack {
                Text(replay.opening).foregroundStyle(theme.dim)
                Spacer(minLength: 8)
                if let slip = replay.slip { Text(replay.moves.position.san(slip)).foregroundStyle(theme.bad) }
            }
            .font(.system(size: 15, weight: .semibold))
            .lineLimit(1)
            .frame(height: 18)
        }
        .accessibilityHidden(true)
    }
}

/// What chess.com says about the player, while the search runs.
private struct Facts: View {
    @Environment(AppModel.self) private var model
    @State private var shown = 0

    var body: some View {
        let facts = model.player.map(facts) ?? []
        HStack(alignment: .top) {
            ForEach(facts.indices, id: \.self) { i in
                if i > 0 { Spacer(minLength: 8) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(facts[i].label).font(.system(size: 14, weight: .semibold)).foregroundStyle(Palette.theme.dim)
                    Text(facts[i].value).font(.system(size: 24, weight: .semibold))
                }
                .lineLimit(1)
                .opacity(i < shown ? 1 : 0)
                .accessibilityElement(children: .combine)
            }
        }
        .padding(6)
        .task {
            for i in 0..<3 {
                try? await Task.sleep(for: .milliseconds(i == 0 ? 300 : 450))
                withAnimation(.easeOut(duration: 0.35)) { shown = i + 1 }
            }
        }
    }

    private func facts(_ player: Player) -> [(label: String, value: String)] {
        var found: [(String, String)] = []
        if let kind = player.favorite, let rating = player.ratings[kind] { found.append((kind.capitalized, "\(rating.now)")) }
        let games = player.ratings.values.reduce(0) { $0 + $1.games }
        if games > 0 { found.append(("Games, all time", games.formatted(.number.locale(Locale(identifier: "en_GB"))))) }
        if let year = player.since { found.append(("Playing since", "\(year)")) }
        return found
    }
}

/// The mistake, the way out, and the games after it, over and over.
@MainActor @Observable
private final class Demo {
    private static let start = parseMoves(pgn: "1. Nf3 d5 2. g3 Nf6 3. Bg2 Nc6 4. d3 e5 5. Nbd2 Bc5 6. O-O O-O", limit: 12)
    private static let mistake = Move(uci: "f1e1")!, answer = Move(uci: "c5f2")!, fix = Move(uci: "e2e3")!
    private static let lines = ["Finds the mistake you keep making", "You fix it on the board", "Your next games show that it’s gone"]
    /// So many games in which the made-up player fell in.
    static let fell = 5

    private(set) var moves = Demo.start
    private(set) var warning: Move?
    private(set) var text = Demo.lines[0]
    private(set) var good = 0
    private(set) var closed = 0

    func reset() {
        moves = Demo.start
        warning = nil
        closed = 0
    }

    func run() async {
        func rest(_ milliseconds: Int) async throws { try await Task.sleep(for: .milliseconds(milliseconds)) }
        do {
            while true {
                reset()
                text = Demo.lines[0]
                try await rest(1100)
                moves = Demo.start + [Demo.mistake]
                try await rest(700)
                warning = Demo.answer
                try await rest(1000)
                warning = nil
                moves = Demo.start + [Demo.mistake, Demo.answer]
                try await rest(1500)
                moves = Demo.start
                text = Demo.lines[1]
                try await rest(1000)
                moves = Demo.start + [Demo.fix]
                good += 1
                try await rest(1600)
                text = Demo.lines[2]
                for _ in 0..<4 {
                    try await rest(480)
                    closed += 1
                }
                try await rest(2200)
            }
        } catch {
            // The player has given their name.
        }
    }
}
