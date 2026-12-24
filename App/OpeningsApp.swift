import SwiftUI

@main
struct OpeningsApp: App {
    @State private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .tint(.brand)
        }
    }
}

struct RootView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var phase

    var body: some View {
        @Bindable var model = model
        if model.username.isEmpty {
            SignInView()
        } else {
            TabView(selection: $model.tab) {
                Tab("Mistakes", systemImage: "exclamationmark.triangle", value: AppTab.mistakes) { MistakesView() }
                Tab("Tree", systemImage: "arrow.triangle.branch", value: AppTab.tree) { TreeView() }
                Tab("Repertoire", systemImage: "book", value: AppTab.repertoire) { RepertoireView() }
                Tab("Train", systemImage: "target", value: AppTab.train) { TrainView() }
                    .badge(model.dueCount)
            }
            .tabBarMinimizeBehavior(.onScrollDown)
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
            Image("wN").resizable().scaledToFit().frame(width: 96)
                .padding(16)
                .background(Color.darkSquare, in: .rect(cornerRadius: 28))
            Text("What's your chess.com username?").font(.title2.bold()).multilineTextAlignment(.center)
            TextField("Username", text: $name)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .textContentType(.username)
                .submitLabel(.go)
                .focused($focused)
                .onSubmit { model.signIn(name) }
                .padding()
                .background(.quaternary.opacity(0.6), in: .capsule)
            Button { model.signIn(name) } label: { Text("Load my games").frame(maxWidth: .infinity).padding(.vertical, 6) }
                .buttonStyle(.glassProminent)
                .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
            Spacer()
            Spacer()
        }
        .padding(28)
        .onAppear { focused = true }
    }
}
