import SwiftUI

struct ProfileView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var lichess: (asked: Int, found: Int)?
    @State private var lichessProblem: String?

    var body: some View {
        @Bindable var model = model
        let theme = Palette.theme
        NavigationStack {
            Form {
                Group {
                    Section("chess.com username") {
                        TextField("Username", text: $name)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .submitLabel(.done)
                            .onSubmit(close)
                    }
                    Section {
                        Picker("Games from", selection: $model.range) {
                            ForEach(GameRange.allCases) { Text($0.title).tag($0) }
                        }
                        Picker("Time control", selection: $model.timeClass) {
                            Text("All").tag(String?.none)
                            ForEach(model.timeClasses, id: \.self) { Text($0.capitalized).tag(String?.some($0)) }
                        }
                        LabeledContent("Games", value: "\(model.gameCount)")
                        LabeledContent("Last sync") {
                            Button { model.sync() } label: {
                                if model.isSyncing {
                                    Text("Syncing")
                                } else if let date = model.archive.synced {
                                    Text(date, format: .relative(presentation: .named))
                                } else {
                                    Text("Never")
                                }
                            }
                            .disabled(model.isSyncing)
                        }
                        if let error = model.syncError { Text(error).font(.footnote).foregroundStyle(theme.bad) }
                    }
                    Section("Theme") { themes }
                    Section {
                        if let lichess, lichess.asked > 0 || lichessProblem != nil {
                            LabeledContent("Positions from Lichess", value: "\(lichess.found) of \(lichess.asked)")
                        }
                        Link("Source code and licence", destination: URL(string: "https://github.com/rashad-mb/chess-openings")!)
                    } footer: {
                        Text("\(lichessProblem.map { $0 + " " } ?? "")Uses Stockfish 11 (GPL v3), and opening names and evaluations from lichess.org.")
                    }
                }
                .listRowBackground(theme.raised)
            }
            .scrollContentBackground(.hidden)
            .background(theme.panel)
            .navigationTitle("Profile")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done", systemImage: "checkmark", action: close) }
            }
        }
        .foregroundStyle(theme.text)
        .tint(theme.accent)
        .onAppear { name = model.username }
        .task {
            lichess = await Lichess.shared.usage
            lichessProblem = await Lichess.shared.problem
        }
    }

    private func close() {
        model.signIn(name)
        dismiss()
    }

    /// Every theme as a piece of its board.
    private var themes: some View {
        LazyVGrid(columns: Array(repeating: GridItem(spacing: 10), count: 3), spacing: 10) {
            ForEach(Theme.all) { theme in
                let isUsed = theme == Palette.theme
                Button { Palette.theme = theme } label: {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 0) {
                            theme.lightSquare.frame(width: 20, height: 20)
                            theme.darkSquare.frame(width: 20, height: 20)
                            Spacer(minLength: 0)
                            Circle().fill(theme.accent).frame(width: 14, height: 14)
                        }
                        Text(theme.name).font(.system(size: 14, weight: .semibold)).foregroundStyle(theme.text).lineLimit(1)
                    }
                    .padding(.horizontal, 11)
                    .padding(.vertical, 11)
                    .background(theme.background, in: .rect(cornerRadius: 14))
                    .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(isUsed ? theme.accent : theme.outline, lineWidth: 2) }
                }
                .buttonStyle(PressStyle())
                .accessibilityLabel(theme.name)
                .accessibilityAddTraits(isUsed ? .isSelected : [])
            }
        }
        .listRowInsets(EdgeInsets(top: 12, leading: 12, bottom: 12, trailing: 12))
    }
}
