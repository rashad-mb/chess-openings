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
        @Bindable var model = model
        if model.username.isEmpty || model.isStarting {
            StartScreen()
        } else {
            TabView(selection: $model.tab) {
                Tab("Fix", systemImage: "square.grid.2x2", value: AppTab.fix) { FixTab().background(Palette.theme.background) }
                Tab("Holes", systemImage: "scope", value: AppTab.holes) { HolesTab().background(Palette.theme.background) }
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
