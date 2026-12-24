import SwiftUI

extension Color {
    static let brand = Color(red: 0.23, green: 0.53, blue: 0.44)
    static let lightSquare = Color(red: 0.92, green: 0.94, blue: 0.91)
    static let darkSquare = Color(red: 0.42, green: 0.64, blue: 0.56)
    static let win = Color(red: 0.30, green: 0.62, blue: 0.42)
    static let loss = Color(red: 0.80, green: 0.33, blue: 0.30)
}

extension Side {
    var name: String { self == .white ? "White" : "Black" }
}

/// "1 move", "2 moves"
func counted(_ n: Int, _ noun: String) -> String { "\(n) \(noun)\(n == 1 ? "" : "s")" }

/// "+0.6", always from White's side, like every chess site shows it.
func evaluation(_ score: Int, mover: Side) -> String {
    let white = mover == .white ? score : -score
    if abs(white) > 9000 { return (white > 0 ? "+" : "−") + "M\(max(1, (10_001 - abs(white)) / 2))" }
    let pawns = Double(abs(white)) / 100
    return (white >= 0 ? "+" : "−") + String(format: "%.1f", pawns)
}

extension View {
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
                Section {
                    Link("Source code and licence", destination: URL(string: "https://github.com/rashad-mb/chess-openings")!)
                } footer: {
                    Text("Uses Stockfish 11 (GPL v3), pieces by Colin M.L. Burnett (GPL v2+) and opening names from lichess.org.")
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
        .onAppear { name = model.username }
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
                Button("Try again") { model.sync() }.buttonStyle(.glassProminent)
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
