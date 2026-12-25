import SwiftUI
import UniformTypeIdentifiers

extension Color {
    /// The app is always dark (UIUserInterfaceStyle in project.yml), so every color is picked for a dark background.
    static let brand = Color(red: 0.38, green: 0.76, blue: 0.63)
    /// Behind white text.
    static let button = Color(red: 0.17, green: 0.47, blue: 0.38)
    static let lightSquare = Color(red: 0.80, green: 0.84, blue: 0.80)
    static let darkSquare = Color(red: 0.31, green: 0.51, blue: 0.44)
    static let win = Color(red: 0.36, green: 0.75, blue: 0.48)
    static let loss = Color(red: 0.94, green: 0.42, blue: 0.39)
}

/// "1 move", "2 moves"
func counted(_ n: Int, _ noun: String) -> String { "\(n) \(noun)\(n == 1 ? "" : "s")" }

/// "+0.6", always from White's side, like every chess site shows it.
func evaluation(_ score: Int, mover: Side) -> String {
    let white = mover == .white ? score : -score
    if abs(white) > 9000 { return (white > 0 ? "+" : "−") + "M\(max(1, (10_001 - abs(white)) / 2))" }
    let pawns = Double(abs(white)) / 100
    let text = String(format: "%.1f", pawns)
    return text == "0.0" ? text : (white > 0 ? "+" : "−") + text
}

extension View {
    /// The main action of a screen.
    func prominent() -> some View { buttonStyle(.glassProminent).tint(.button) }

    /// Account on the left; filters and sync on the right.
    func mainToolbar() -> some View { modifier(MainToolbar()) }
}

private struct MainToolbar: ViewModifier {
    @Environment(AppModel.self) private var model
    @State private var showsAccount = false

    func body(content: Content) -> some View {
        @Bindable var model = model
        content
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Account", systemImage: "person") { showsAccount = true }
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Menu("Filter", systemImage: "line.3.horizontal.decrease") {
                        Picker("Period", selection: $model.range) {
                            ForEach(GameRange.allCases) { Text($0.title).tag($0) }
                        }
                        Picker("Time control", selection: $model.timeClass) {
                            Text("Every time control").tag(String?.none)
                            ForEach(model.timeClasses, id: \.self) { Text($0.capitalized).tag(String?.some($0)) }
                        }
                    }
                    if model.isSyncing {
                        ProgressView()
                    } else {
                        Button("Sync games", systemImage: "arrow.clockwise") { model.sync() }
                    }
                }
            }
            .sheet(isPresented: $showsAccount) { AccountView() }
    }
}

struct AccountView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var backup: URL?
    @State private var isImporting = false
    @State private var importResult: String?
    @State private var lichess: (asked: Int, found: Int)?
    @State private var lichessProblem: String?

    var body: some View {
        NavigationStack {
            Form {
                Section("chess.com username") {
                    TextField("Username", text: $name)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
                Section {
                    LabeledContent("Games", value: "\(model.archive.games.count)")
                    LabeledContent("Last sync") {
                        if let date = model.archive.synced { Text(date, format: .relative(presentation: .named)) } else { Text("Never") }
                    }
                }
                if let lichess, lichess.asked > 0 || lichessProblem != nil {
                    Section {
                        LabeledContent("Found on Lichess", value: "\(lichess.found) of \(counted(lichess.asked, "position"))")
                    } footer: {
                        Text("Since the app was opened. Your phone works out the rest.\(lichessProblem.map { " " + $0 } ?? "")")
                    }
                }
                Section {
                    if let backup, Side.allCases.contains(where: { !model.repertoire($0).isEmpty }) {
                        ShareLink("Export repertoire", item: backup)
                    }
                    Button("Import repertoire", systemImage: "square.and.arrow.down") { isImporting = true }
                } footer: {
                    Text(importResult ?? "Deleting the app deletes your repertoire. Importing adds to what you have.")
                }
                Section {
                    Link("Source code and licence", destination: URL(string: "https://github.com/rashad-mb/chess-openings")!)
                } footer: {
                    Text("Uses Stockfish 11 (GPL v3), pieces by Colin M.L. Burnett (GPL v2+) and opening names and evaluations from lichess.org.")
                }
            }
            .navigationTitle("Account")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done", systemImage: "checkmark") {
                        model.signIn(name)
                        dismiss()
                    }
                }
            }
        }
        .fileImporter(isPresented: $isImporting, allowedContentTypes: [.json]) { result in
            guard case .success(let url) = result else { return }
            do {
                importResult = "Added \(counted(try model.restore(from: url), "new move"))."
                backup = model.backup()
            } catch {
                importResult = "That file isn't an Openings repertoire."
            }
        }
        .onAppear {
            name = model.username
            backup = model.backup()
        }
        .task {
            lichess = await Lichess.shared.usage
            lichessProblem = await Lichess.shared.problem
        }
        .presentationDetents([.medium, .large])
    }
}

/// What a list shows when it has no games to work with.
struct NoGamesView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if let error = model.syncError {
            ContentUnavailableView {
                Label("Couldn't load your games", systemImage: "wifi.exclamationmark")
            } description: {
                Text(error)
            } actions: {
                Button("Try again") { model.sync() }.prominent()
            }
        } else if model.isSyncing || !model.isReady {
            ProgressView(model.isSyncing ? model.syncStatus : "")
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            ContentUnavailableView("No games", systemImage: "tray", description: Text("Nothing matches the filter. Try a longer period."))
        }
    }
}

struct ResultBar: View {
    let tally: Tally

    var body: some View {
        GeometryReader { space in
            HStack(spacing: 0) {
                Color.win.frame(width: space.size.width * share(tally.win))
                Color.gray.opacity(0.5).frame(width: space.size.width * share(tally.draw))
                Color.loss
            }
        }
        .frame(height: 6)
        .clipShape(.capsule)
        .accessibilityElement()
        .accessibilityLabel("\(tally.win) won, \(tally.draw) drawn, \(tally.loss) lost")
    }

    private func share(_ n: Int) -> Double { tally.total == 0 ? 0 : Double(n) / Double(tally.total) }
}

extension Tally {
    var percent: String { "\(Int((score * 100).rounded()))%" }
}

struct SideDot: View {
    let side: Side
    var body: some View {
        Circle()
            .fill(side == .white ? .white : .black)
            .stroke(.gray, lineWidth: 1)
            .frame(width: 12, height: 12)
            .accessibilityLabel(side.name)
    }
}

struct SidePicker: View {
    @Binding var side: Side
    var body: some View {
        Picker("Color", selection: $side) {
            ForEach(Side.allCases, id: \.self) { Text($0.name) }
        }
        .pickerStyle(.segmented)
        .frame(maxWidth: 180)
    }
}
