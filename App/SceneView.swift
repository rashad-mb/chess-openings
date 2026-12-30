import SwiftUI

extension Color {
    init(rgba: UInt32) {
        self.init(
            red: Double(rgba >> 24) / 255, green: Double(rgba >> 16 & 0xFF) / 255, blue: Double(rgba >> 8 & 0xFF) / 255, opacity: Double(rgba & 0xFF) / 255)
    }
}

/// The paths and paints of one drawing, made once.
@MainActor
private final class Art {
    struct Look {
        let path: Path
        let shading: GraphicsContext.Shading
        let opacity: Double
        let width: Double?
    }

    indirect enum Part {
        case shape(Look)
        case window(Int, Path)
        case shine(Int, Double, Path)
        case group(PlaceDrawing.Group, CGAffineTransform, Path?, [Part])
    }

    /// What stands still, or what moves, in the order it is drawn.
    struct Layer: Identifiable {
        let id: Int
        let moves: Bool
        var parts: [Part]
    }

    let layers: [Layer]
    let windows: Int

    private init(_ drawing: PlaceDrawing) {
        windows = drawing.windows
        var layers: [Layer] = []
        for item in drawing.items {
            let moves = if case .group = item { true } else { false }
            if layers.last?.moves != moves { layers.append(Layer(id: layers.count, moves: moves, parts: [])) }
            layers[layers.count - 1].parts.append(Art.part(item))
        }
        self.layers = layers
    }

    private static var all: [ObjectIdentifier: Art] = [:]

    static func of(_ drawing: PlaceDrawing) -> Art {
        if let known = all[ObjectIdentifier(drawing)] { return known }
        let art = Art(drawing)
        all[ObjectIdentifier(drawing)] = art
        return art
    }

    private static func part(_ item: PlaceDrawing.Item) -> Part {
        switch item {
        case .shape(let shape): .shape(Look(path: path(shape.path), shading: shading(shape.paint), opacity: shape.opacity, width: shape.width))
        case .window(let number, let text): .window(number, path(text))
        case .shine(let number, let opacity, let text): .shine(number, opacity, path(text))
        case .group(let group):
            .group(
                group, CGAffineTransform(a: group.matrix[0], b: group.matrix[1], c: group.matrix[2], d: group.matrix[3], tx: group.matrix[4], ty: group.matrix[5]),
                group.clip.map(path), group.items.map(part))
        }
    }

    private static func shading(_ paint: PlaceDrawing.Paint) -> GraphicsContext.Shading {
        if paint.ends.count < 4 { return .color(Color(rgba: paint.stops[0].color)) }
        return .linearGradient(
            Gradient(stops: paint.stops.map { Gradient.Stop(color: Color(rgba: $0.color), location: $0.at) }),
            startPoint: CGPoint(x: paint.ends[0], y: paint.ends[1]), endPoint: CGPoint(x: paint.ends[2], y: paint.ends[3]))
    }

    /// Reads a path of M, L, C and Z with absolute numbers.
    private static func path(_ text: String) -> Path {
        var path = Path()
        let bytes = Array(text.utf8)
        var i = 0
        while i < bytes.count {
            let command = bytes[i]
            i += 1
            var n: [CGFloat] = []
            while i < bytes.count, bytes[i] < 65 {
                var sign: CGFloat = 1, value: CGFloat = 0, scale: CGFloat = 0
                if bytes[i] == 45 {
                    sign = -1
                    i += 1
                }
                while i < bytes.count, bytes[i] != 32, bytes[i] < 65 {
                    if bytes[i] == 46 {
                        scale = 1
                    } else {
                        value = value * 10 + CGFloat(bytes[i] - 48)
                        scale *= 10
                    }
                    i += 1
                }
                n.append(sign * value / max(scale, 1))
                if i < bytes.count, bytes[i] == 32 { i += 1 }
            }
            switch command {
            case 77: path.move(to: CGPoint(x: n[0], y: n[1]))
            case 76: path.addLine(to: CGPoint(x: n[0], y: n[1]))
            case 67: path.addCurve(to: CGPoint(x: n[4], y: n[5]), control1: CGPoint(x: n[0], y: n[1]), control2: CGPoint(x: n[2], y: n[3]))
            default: path.closeSubpath()
            }
        }
        return path
    }
}

private extension GraphicsContext {
    static let lit = Shading.color(Color(rgba: 0xFFD3_84FF))
    static let unlit = Shading.color(Color(rgba: 0x120B_14FF))

    /// `opacity` is that of the groups around the part.
    func draw(_ part: Art.Part, lights: Int, seconds: Double, opacity: Double = 1) {
        var context = self
        switch part {
        case .shape(let look):
            context.opacity = look.opacity * opacity
            if let width = look.width {
                context.stroke(look.path, with: look.shading, style: StrokeStyle(lineWidth: width, lineCap: .round))
            } else {
                context.fill(look.path, with: look.shading)
            }
        case .window(let number, let path):
            context.opacity = number < lights ? opacity : 0.7 * opacity
            context.fill(path, with: number < lights ? GraphicsContext.lit : GraphicsContext.unlit)
        case .shine(let number, let shine, let path):
            guard number < lights else { return }
            context.opacity = shine * opacity
            context.fill(path, with: GraphicsContext.lit)
        case .group(let group, let matrix, let clip, let parts):
            let frame = group.frame(at: seconds)
            if frame.opacity <= 0.01 { return }
            context.concatenate(matrix)
            context.translateBy(x: group.pivot.x + frame.x, y: group.pivot.y + frame.y)
            context.rotate(by: .degrees(frame.degrees))
            if frame.skew != 0 { context.concatenate(CGAffineTransform(a: 1, b: 0, c: tan(frame.skew * .pi / 180), d: 1, tx: 0, ty: 0)) }
            context.scaleBy(x: frame.scaleX, y: frame.scaleY)
            context.translateBy(x: -group.pivot.x, y: -group.pivot.y)
            if let clip { context.clip(to: clip) }
            for child in parts { context.draw(child, lights: lights, seconds: seconds, opacity: opacity * frame.opacity) }
        }
    }
}

/// A drawing that fills its space with the part of the picture that fits best.
struct SceneView: View {
    let drawing: PlaceDrawing
    /// The share of lit windows, from 0 to 1.
    let lights: Double
    /// The part to show. Nil shows the best one.
    var part: CGRect?
    var isDark = false
    @Environment(\.accessibilityReduceMotion) private var reducesMotion

    var body: some View {
        let art = Art.of(drawing), part = part ?? drawing.best
        let count = Int((Double(art.windows) * lights).rounded())
        ZStack {
            // What stands still is drawn once, and only the rest again and again.
            ForEach(art.layers) { layer in
                if layer.moves && !isDark {
                    // Thirty pictures a second are enough for clouds and windmills, and keep the phone cool.
                    TimelineView(.animation(minimumInterval: 1 / 30, paused: reducesMotion || ProcessInfo.processInfo.isLowPowerModeEnabled)) { time in
                        canvas(layer, count, part, time.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 86_400))
                    }
                } else {
                    canvas(layer, count, part, 0)
                }
            }
        }
        .saturation(isDark ? 0.2 : 1)
        .overlay { if isDark { Color.black.opacity(0.5) } }
        .clipped()
        .accessibilityHidden(true)
    }

    private func canvas(_ layer: Art.Layer, _ lights: Int, _ part: CGRect, _ seconds: Double) -> some View {
        Canvas { context, size in
            let scale = max(size.width / part.width, size.height / part.height)
            context.translateBy(x: size.width / 2 - part.midX * scale, y: size.height / 2 - part.midY * scale)
            context.scaleBy(x: scale, y: scale)
            for item in layer.parts { context.draw(item, lights: lights, seconds: seconds) }
        }
    }
}

extension PlaceDrawing {
    var best: CGRect { CGRect(x: crop[0], y: crop[1], width: crop[2], height: crop[3]) }

    /// The middle of the best part, for round pictures.
    var round: CGRect {
        let side = crop[3] * 1.02
        return CGRect(x: crop[0] + (crop[2] - side) / 2, y: crop[1], width: side, height: crop[3])
    }

    /// As wide as the whole drawing.
    var wide: CGRect { CGRect(x: 0, y: crop[1] - 20, width: 390, height: crop[3] + 15) }
}

extension Font {
    static func sign(_ size: CGFloat) -> Font { .custom("YoungSerif-Regular", size: size) }
}

/// A name on a sign.
struct SignView: View {
    let text: String
    var size: CGFloat = 16
    var isDark = false

    init(_ text: String, size: CGFloat = 16, isDark: Bool = false) {
        self.text = text
        self.size = size
        self.isDark = isDark
    }

    var body: some View {
        Text(text)
            .font(.sign(size))
            .foregroundStyle(Color.ink)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .padding(.horizontal, 11)
            .padding(.top, 5)
            .padding(.bottom, 6)
            .background(isDark ? Color(rgba: 0x8C96_B8FF) : Color.paper, in: .rect(cornerRadius: 4))
            // The lower edge of the board.
            .background(isDark ? Color(rgba: 0x5964_8AFF) : Color(rgba: 0xB99F_78FF), in: RoundedRectangle(cornerRadius: 4).offset(y: 2))
    }
}
