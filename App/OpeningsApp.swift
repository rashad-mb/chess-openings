import SwiftUI

@main
struct OpeningsApp: App {
    @State private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .tint(Palette.theme.accent)
                .foregroundStyle(Palette.theme.text)
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var phase
    @State private var lines = LinesState()

    var body: some View {
        if model.username.isEmpty && !model.isGuest || model.isStarting {
            StartScreen()
        } else {
            let tab = Binding(get: { model.tab }, set: {
                // A second tap leads back to the list of openings. A lesson goes on where it was.
                if $0 == .openings, model.tab == .openings { model.open(nil) }
                model.tab = $0
                // Mistakes always opens with the board, and Tree with the tree.
                model.showsAll = false
                model.showsGames = false
            })
            TabView(selection: tab) {
                Tab("Openings", systemImage: "building.2", value: AppTab.openings) { OpeningsTab().background(Palette.theme.background) }
                Tab("Mistakes", systemImage: "square.grid.2x2", value: AppTab.mistakes) {
                    Group { if model.showsAll { AllMistakes() } else { MistakesTab() } }.background(Palette.theme.background)
                }
                Tab("Tree", systemImage: "arrow.triangle.branch", value: AppTab.tree) {
                    Group { if model.showsGames { GamesTab { model.showsGames = false } } else { TreeTab(state: lines) } }.background(Palette.theme.background)
                }
            }
            .onChange(of: phase, initial: true) {
                if phase == .active { model.syncIfStale() }
                if phase == .background { model.saveResults() }
            }
        }
    }
}
