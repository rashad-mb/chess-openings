import SwiftUI

// How things feel under the finger: they give way at once, and spring back.

/// Tells its content how far it is pressed. Even a quick tap goes all the way down.
private struct Pressed<Content: View>: View {
    let isPressed: Bool
    @ViewBuilder let content: (Bool) -> Content
    @State private var isDown = false

    var body: some View {
        content(isDown)
            .onChange(of: isPressed) {
                if isPressed {
                    withAnimation(.easeOut(duration: 0.06)) { isDown = true }
                } else {
                    Task {
                        try? await Task.sleep(for: .milliseconds(60))
                        withAnimation(.spring(response: 0.3, dampingFraction: 0.45)) { isDown = false }
                    }
                }
            }
            .sensoryFeedback(.impact(weight: .light), trigger: isPressed) { !$0 && $1 }
    }
}

/// A button like a key: it stands on a darker edge, and goes down onto it. Quiet until there is a reason to press it.
struct KeyStyle: ButtonStyle {
    var isQuiet = false
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        let height: CGFloat = 4, shape = RoundedRectangle(cornerRadius: 14), theme = Palette.theme
        return Pressed(isPressed: configuration.isPressed) { isDown in
            configuration.label
                .font(.system(size: 16, weight: .semibold))
                .lineLimit(1)
                .foregroundStyle(!isEnabled ? theme.faint : isQuiet ? theme.text : theme.ink)
                .padding(.horizontal, 16)
                .frame(height: 42)
                .background(!isEnabled ? theme.panel : isQuiet ? theme.raised : theme.accent, in: shape)
                .offset(y: isDown || !isEnabled ? height : 0)
                .background { if isEnabled { shape.fill(isQuiet ? theme.shadow : theme.accentEdge).offset(y: height) } }
                .padding(.bottom, height)
                .contentShape(.rect)
        }
    }
}

/// Something to tap that shrinks a little under the finger.
struct PressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        Pressed(isPressed: configuration.isPressed) { isDown in configuration.label.scaleEffect(isDown ? 0.95 : 1) }
    }
}

/// A soft ring that fades around a square after a good move.
struct Burst: View {
    let trigger: Int
    let size: CGFloat
    @Environment(\.accessibilityReduceMotion) private var reducesMotion

    var body: some View {
        let isShown = !reducesMotion, color = Palette.theme.good, size = size
        // Runs from 0 to 1 once for each change, and shows nothing in between.
        Color.clear
            .keyframeAnimator(initialValue: 1.0, trigger: trigger) { view, t in
                view.overlay {
                    if t < 1, isShown {
                        Circle().stroke(color.opacity(0.6 * (1 - t)), lineWidth: size * 0.05).padding(size * (0.04 - 0.14 * t))
                    }
                }
            } keyframes: { _ in
                KeyframeTrack {
                    MoveKeyframe(0)
                    CubicKeyframe(1, duration: 0.35)
                }
            }
            .frame(width: size, height: size)
            .allowsHitTesting(false)
    }
}

/// Shakes its content after a wrong move.
struct Shake: ViewModifier {
    let trigger: Int
    @Environment(\.accessibilityReduceMotion) private var reducesMotion

    func body(content: Content) -> some View {
        let isStill = reducesMotion
        return content.keyframeAnimator(initialValue: 0.0, trigger: trigger) { view, x in
            view.offset(x: isStill ? 0 : x)
        } keyframes: { _ in
            KeyframeTrack {
                CubicKeyframe(-7, duration: 0.06)
                CubicKeyframe(6, duration: 0.08)
                CubicKeyframe(-4, duration: 0.08)
                CubicKeyframe(2, duration: 0.07)
                CubicKeyframe(0, duration: 0.07)
            }
        }
    }
}
