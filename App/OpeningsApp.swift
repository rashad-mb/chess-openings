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
        if model.username.isEmpty {
            SignInView()
        } else {
            TabView(selection: $model.tab) {
                Tab("Board", systemImage: "square.grid.2x2", value: AppTab.board) { BoardTab().background(Palette.theme.background) }
                Tab("My games", systemImage: "clock.arrow.circlepath", value: AppTab.games) { GamesTab().background(Palette.theme.background) }
                Tab("Lines", systemImage: "arrow.triangle.branch", value: AppTab.lines) { LinesTab(state: lines).background(Palette.theme.background) }
            }
            .onChange(of: phase, initial: true) { if phase == .active { model.syncIfStale() } }
        }
    }
}

struct SignInView: View {
    @Environment(AppModel.self) private var model
    @State private var name = ""
    @FocusState private var focused: Bool

    var body: some View {
        VStack(spacing: 20) {
            Spacer()
            Image("logo").resizable().scaledToFit().frame(width: 112).clipShape(.rect(cornerRadius: 26))
            Text("What's your chess.com username?").font(.title2.bold()).multilineTextAlignment(.center)
            TextField("Username", text: $name)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .textContentType(.username)
                .submitLabel(.go)
                .focused($focused)
                .onSubmit { model.signIn(name) }
                .padding()
                .background(Palette.theme.raised, in: .rect(cornerRadius: 14))
            Button { model.signIn(name) } label: { Text("Load my games").frame(maxWidth: .infinity) }
                .buttonStyle(KeyStyle())
                .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
            Spacer()
            Spacer()
        }
        .padding(28)
        .background(Palette.theme.background, ignoresSafeAreaEdges: .all)
        .onAppear { focused = true }
    }
}
