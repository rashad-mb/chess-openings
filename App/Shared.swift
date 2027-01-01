import SwiftUI

/// "+0.6", always from White's side, like every chess site shows it.
func evaluation(_ score: Int, mover: Side) -> String {
    let white = mover == .white ? score : -score
    if abs(white) > 9000 { return (white > 0 ? "+" : "−") + "M\(max(1, (10_001 - abs(white)) / 2))" }
    let text = String(format: "%.1f", Double(abs(white)) / 100)
    return text == "0.0" ? text : (white > 0 ? "+" : "−") + text
}

extension Tally {
    var percent: String { "\(Int((won * 100).rounded()))%" }
}

/// The row at the top of every tab, with the way to the profile.
struct TopRow<Content: View>: View {
    /// Leads back where it is set, in the place of the profile.
    var back: (() -> Void)?
    @ViewBuilder let content: Content
    @State private var showsProfile = false

    var body: some View {
        HStack(spacing: 10) {
            Button(back == nil ? "Profile" : "Back", systemImage: back == nil ? "person" : "chevron.left") {
                if let back { back() } else { showsProfile = true }
            }
                .labelStyle(.iconOnly)
                .font(.system(size: 19, weight: .medium))
                .foregroundStyle(Palette.theme.dim)
                .frame(width: 44, height: 44)
                .contentShape(.rect)
                .buttonStyle(PressStyle())
            content
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 10)
        .frame(height: 52)
        .sheet(isPresented: $showsProfile) { ProfileView() }
    }
}

/// One choice out of a few, such as White or Black.
struct Segments<Value: Hashable>: View {
    let options: [(value: Value, name: String)]
    @Binding var selection: Value

    var body: some View {
        let theme = Palette.theme
        HStack(spacing: 0) {
            ForEach(options, id: \.value) { value, name in
                Button { selection = value } label: {
                    Text(name)
                        .font(.system(size: 15, weight: .semibold))
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                        .foregroundStyle(value == selection ? theme.text : theme.dim)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(value == selection ? theme.selected : .clear, in: .rect(cornerRadius: 11))
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(value == selection ? .isSelected : [])
            }
        }
        .padding(3)
        .frame(height: 44)
        .background(theme.panel, in: .rect(cornerRadius: 14))
    }
}

/// What a screen shows when it has no games to work with.
struct NoGamesView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        Group {
            if let error = model.syncError {
                ContentUnavailableView {
                    Label("Couldn't load your games", systemImage: "wifi.exclamationmark")
                } description: {
                    Text(error)
                } actions: {
                    Button("Try again") { model.sync() }.buttonStyle(KeyStyle())
                }
            } else if model.isSyncing || !model.isReady {
                ProgressView(model.isSyncing ? model.syncStatus : "")
            } else {
                ContentUnavailableView("No games", systemImage: "tray", description: Text("Nothing matches the period and time control in your profile."))
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// Who stands better: White's share is light. The player's color is at the bottom, like on the board.
struct EvaluationBar: View {
    let whiteChance: Double
    let side: Side
    var width: CGFloat = 10

    var body: some View {
        let theme = Palette.theme, share = min(max(whiteChance / 100, 0.02), 0.98)
        GeometryReader { space in
            VStack(spacing: 0) {
                (side == .white ? theme.selected : theme.whitePiece).frame(height: space.size.height * (side == .white ? 1 - share : share))
                side == .white ? theme.whitePiece : theme.selected
            }
        }
        .frame(width: width)
        .clipShape(.rect(cornerRadius: 3))
        .animation(.smooth(duration: 0.4), value: share)
        .accessibilityElement()
        .accessibilityLabel("White has a \(Int(whiteChance.rounded()))% winning chance")
    }
}
