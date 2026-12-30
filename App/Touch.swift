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

/// A button like a key: it stands on a darker edge, and goes down onto it.
struct KeyStyle: ButtonStyle {
    var face = Color.brand
    var edge = Color(rgba: 0xC484_2BFF)
    var ink = Color.ink
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        let height: CGFloat = 5, shape = RoundedRectangle(cornerRadius: 16)
        return Pressed(isPressed: configuration.isPressed) { isDown in
            configuration.label
                .fontWeight(.semibold)
                .foregroundStyle(isEnabled ? ink : Color.secondary)
                .padding(.horizontal, 18)
                .padding(.vertical, 8)
                .frame(minHeight: 42)
                .background(isEnabled ? face : Color.card, in: shape)
                .offset(y: isDown || !isEnabled ? height : 0)
                .background { if isEnabled { shape.fill(edge).offset(y: height) } }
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

extension View {
    /// The main action of a screen.
    func prominent() -> some View { buttonStyle(KeyStyle()) }

    /// Any other button beside it.
    func quiet() -> some View { buttonStyle(KeyStyle(face: .raised, edge: Color(rgba: 0x2438_66FF), ink: .white)) }
}

/// How much of something is done. It fills up with a little swing.
struct ProgressTrack: View {
    let done: Int
    let total: Int

    var body: some View {
        GeometryReader { space in
            let width = space.size.width * CGFloat(done) / CGFloat(max(1, total))
            Capsule().fill(Color.raised)
            Capsule().fill(Color.brand)
                .overlay(alignment: .top) { Capsule().fill(.white.opacity(0.35)).frame(height: 3).padding(.horizontal, 7).padding(.top, 2.5) }
                .frame(width: max(width, done == 0 ? 0 : space.size.height))
                .animation(.spring(response: 0.45, dampingFraction: 0.65), value: done)
        }
        .frame(height: 12)
        .accessibilityElement()
        .accessibilityLabel("\(done) of \(total)")
    }
}

/// A ring and rays that fly off a square after a good move.
struct Burst: View {
    let trigger: Int
    let size: CGFloat
    @Environment(\.accessibilityReduceMotion) private var reducesMotion

    var body: some View {
        // Runs from 0 to 1 once for each change, and shows nothing in between.
        Color.clear
            .keyframeAnimator(initialValue: 1.0, trigger: trigger) { view, t in
                view.overlay { if t < 1, !reducesMotion { rays(t) } }
            } keyframes: { _ in
                KeyframeTrack {
                    MoveKeyframe(0)
                    CubicKeyframe(1, duration: 0.55)
                }
            }
            .frame(width: size, height: size)
            .allowsHitTesting(false)
    }

    private func rays(_ t: Double) -> some View {
        ZStack {
            Circle().stroke(Color.brand.opacity(1 - t), lineWidth: size * 0.12 * (1 - t)).frame(width: size * (0.7 + t), height: size * (0.7 + t))
            ForEach(0..<8, id: \.self) { i in
                Capsule().fill(i.isMultiple(of: 2) ? Color.brand : Color.paper)
                    .frame(width: size * 0.07, height: size * 0.26 * (1 - t))
                    .offset(y: -size * (0.55 + 0.55 * t))
                    .rotationEffect(.degrees(Double(i) * 45 + 22))
                    .opacity(1 - t * t)
            }
        }
    }
}

/// Shakes its content after a wrong move.
struct Shake: ViewModifier {
    let trigger: Int
    @Environment(\.accessibilityReduceMotion) private var reducesMotion

    func body(content: Content) -> some View {
        content.keyframeAnimator(initialValue: 0.0, trigger: trigger) { view, x in
            view.offset(x: reducesMotion ? 0 : x)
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
