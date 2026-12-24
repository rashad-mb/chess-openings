import SwiftUI

struct RepertoireView: View {
    @Environment(AppModel.self) private var model
    @State private var side = Side.white

    var body: some View {
        NavigationStack {
            Group {
                if model.repertoire(side).isEmpty { empty } else { list }
            }
            .navigationBarTitleDisplayMode(.inline)
            .mainToolbar()
            .toolbar { ToolbarItem(placement: .principal) { SidePicker(side: $side) } }
            .navigationDestination(for: Spot.self) { ExplorerView(side: $0.side, line: $0.line) }
        }
    }

    private var empty: some View {
        ContentUnavailableView {
            Label("No \(side.name) repertoire yet", systemImage: "book")
        } description: {
            Text("Start from the moves you already play. Moves the engine calls bad are replaced.")
        } actions: {
            VStack {
                if !model.tree(side).games.isEmpty {
                    Button("Build from my games") { model.buildRepertoire(side) }
                        .prominent()
                        .disabled(model.unchecked > 0)
                    if model.unchecked > 0 {
                        Text("Ready when \(counted(model.unchecked, "more move")) \(model.unchecked == 1 ? "is" : "are") checked").font(.footnote).foregroundStyle(.secondary)
                    }
                }
                NavigationLink("Choose moves myself", value: Spot(side: side, line: []))
                    .buttonStyle(.glass)
            }
        }
    }

    private func variation(_ line: [Move], of opening: Opening) -> String {
        guard let name = model.book.name(of: line)?.name, name != opening.name else { return "Main line" }
        return name.dropFirst(opening.name.count).trimmingCharacters(in: .init(charactersIn: ": "))
    }

    private var list: some View {
        let repertoire = model.repertoire(side)
        let gaps = repertoire.gaps(in: model.tree(side), minimum: model.commonGames(side))
        return List {
            Section {
                NavigationLink(value: Spot(side: side, line: [])) {
                    LabeledContent(counted(repertoire.count, "move"), value: "Browse and add")
                }
            }
            if !gaps.isEmpty {
                Section("Replies you have no answer to") {
                    ForEach(gaps.prefix(8)) { gap in
                        NavigationLink(value: Spot(side: side, line: gap.path)) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(model.book.name(of: gap.path)?.name ?? "Opening").font(.body.weight(.medium)).lineLimit(1)
                                Text(gap.path.notation).font(.subheadline).lineLimit(1).truncationMode(.head)
                                Text("\(counted(gap.tally.total, "game")), scoring \(gap.tally.percent)").font(.subheadline).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            ForEach(model.openings(side)) { opening in
                Section(opening.name) {
                    ForEach(opening.lines, id: \.self) { line in
                        NavigationLink(value: Spot(side: side, line: line)) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(variation(line, of: opening)).font(.body.weight(.medium))
                                Text(line.notation).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
                            }
                        }
                    }
                }
            }
        }
    }
}
