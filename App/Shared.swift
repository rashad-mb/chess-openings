import SwiftUI
import UniformTypeIdentifiers

extension Color {
    /// The app is always dark (UIUserInterfaceStyle in project.yml), so every color is picked for a dark background.
    static let brand = Color(rgba: 0xFFC9_68FF)
    static let lightSquare = Color(rgba: 0xE2BD_9DFF)
    static let darkSquare = Color(rgba: 0x9650_5AFF)
    static let win = Color(rgba: 0x7ED1_96FF)
    static let loss = Color(rgba: 0xFF82_72FF)
    static let shaky = Color(rgba: 0xFFB0_57FF)
    /// Arrows, readable on both square colors.
    static let better = Color(rgba: 0x2FA8_66FF)
    static let wrong = Color(rgba: 0xE036_2FFF)
    /// The square of a hint.
    static let hint = Color(rgba: 0x7CC5_E8FF)
    static let paper = Color(rgba: 0xF6EA_D2FF)
    /// On paper and on `brand`.
    static let ink = Color(rgba: 0x2A1F_26FF)
    static let wood = Color(rgba: 0x6B4A_35FF)
    /// Behind everything.
    static let night = Color(rgba: 0x1621_3AFF)
    static let card = Color(rgba: 0x2231_54FF)
    static let raised = Color(rgba: 0x384A_78FF)
    static let ring = Color(rgba: 0x4654_7FFF)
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
    func prominent() -> some View { buttonStyle(ProminentStyle()) }

    /// A screen in the colors of the night. Lists need `Color.card` behind their rows as well.
    func night() -> some View { scrollContentBackground(.hidden).background(Color.night, ignoresSafeAreaEdges: .all) }

    /// Account on the left; filters and sync on the right.
    func mainToolbar() -> some View { modifier(MainToolbar()) }
}

/// Gold with dark text. The system's prominent button would put white on it.
private struct ProminentStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .fontWeight(.semibold)
            .foregroundStyle(isEnabled ? Color.ink : Color.secondary)
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .background(isEnabled ? Color.brand : Color.raised, in: .capsule)
            .opacity(configuration.isPressed ? 0.75 : 1)
            .contentShape(.capsule)
    }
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
                Group {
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
                    Text("Uses Stockfish 11 (GPL v3), pieces by Colin M.L. Burnett (GPL v2+), the font Young Serif (OFL) and opening names and evaluations from lichess.org.")
                }
                }
                .listRowBackground(Color.card)
            }
            .night()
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
