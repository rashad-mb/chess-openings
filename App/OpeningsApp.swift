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
        if model.username.isEmpty || model.isStarting {
            StartScreen()
        } else {
            // Fix always opens with the board.
            let tab = Binding(get: { model.tab }, set: {
                model.tab = $0
                if $0 == .fix { model.showsHoles = false }
            })
            TabView(selection: tab) {
                Tab("Fix", systemImage: "square.grid.2x2", value: AppTab.fix) {
                    Group { if model.showsHoles { HolesList() } else { FixTab() } }.background(Palette.theme.background)
                }
                Tab("My games", systemImage: "clock.arrow.circlepath", value: AppTab.games) { GamesTab().background(Palette.theme.background) }
                Tab("Lines", systemImage: "arrow.triangle.branch", value: AppTab.lines) { LinesTab(state: lines).background(Palette.theme.background) }
            }
            .onChange(of: phase, initial: true) {
                if phase == .active { model.syncIfStale() }
                if phase == .background { model.saveResults() }
            }
        }
    }
}
