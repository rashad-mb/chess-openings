import SwiftUI

extension Path {
    /// Reads a path of M, L, C and Z with absolute numbers.
    init(drawing text: some StringProtocol) {
        self.init()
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
            case 77: move(to: CGPoint(x: n[0], y: n[1]))
            case 76: addLine(to: CGPoint(x: n[0], y: n[1]))
            case 67: addCurve(to: CGPoint(x: n[4], y: n[5]), control1: CGPoint(x: n[0], y: n[1]), control2: CGPoint(x: n[2], y: n[3]))
            default: closeSubpath()
            }
        }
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

    private init(_ drawing: PlaceDrawing) {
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
        case .shape(let shape): .shape(Look(path: Path(drawing: shape.path), shading: shading(shape.paint), opacity: shape.opacity, width: shape.width))
        case .window(let number, let text): .window(number, Path(drawing: text))
        case .shine(let number, let opacity, let text): .shine(number, opacity, Path(drawing: text))
        case .group(let group):
            .group(
                group, CGAffineTransform(a: group.matrix[0], b: group.matrix[1], c: group.matrix[2], d: group.matrix[3], tx: group.matrix[4], ty: group.matrix[5]),
                group.clip.map { Path(drawing: $0) }, group.items.map(part))
        }
    }

    private static func shading(_ paint: PlaceDrawing.Paint) -> GraphicsContext.Shading {
        if paint.ends.count < 4 { return .color(Color(rgba: paint.stops[0].color)) }
        return .linearGradient(
            Gradient(stops: paint.stops.map { Gradient.Stop(color: Color(rgba: $0.color), location: $0.at) }),
            startPoint: CGPoint(x: paint.ends[0], y: paint.ends[1]), endPoint: CGPoint(x: paint.ends[2], y: paint.ends[3]))
    }
}

private extension GraphicsContext {
    static let lit = Shading.color(Color(rgba: 0xFFD3_84FF))
    static let unlit = Shading.color(Color(rgba: 0x120B_14FF))

    /// Three of four windows at most. They light up one by one, spread over the picture, as `share` grows from 0 to 1, and the first ones sooner.
    private func isLit(_ window: Int, _ share: Double) -> Bool { window % 4 != 3 && Double(window * 37 % 100) < share.squareRoot() * 100 }

    /// `opacity` is that of the groups around the part.
    func draw(_ part: Art.Part, seconds: Double, share: Double, opacity: Double = 1) {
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
            context.opacity = isLit(number, share) ? opacity : 0.7 * opacity
            context.fill(path, with: isLit(number, share) ? GraphicsContext.lit : GraphicsContext.unlit)
        case .shine(let number, let shine, let path):
            guard isLit(number, share) else { return }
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
            for child in parts { context.draw(child, seconds: seconds, share: share, opacity: opacity * frame.opacity) }
        }
    }
}

/// A drawing that fills its space with the part of the picture that shows the place best.
struct SceneView: View {
    let drawing: PlaceDrawing
    /// How many windows are lit.
    var share = 1.0
    /// Goes across a whole screen.
    var isWide = false
    @Environment(\.accessibilityReduceMotion) private var reducesMotion

    var body: some View {
        ZStack {
            // What stands still is drawn once, and only the rest again and again.
            ForEach(Art.of(drawing).layers) { layer in
                if layer.moves {
                    // Thirty pictures a second are enough for clouds and windmills, and keep the phone cool.
                    TimelineView(.animation(minimumInterval: 1 / 30, paused: reducesMotion || ProcessInfo.processInfo.isLowPowerModeEnabled)) { time in
                        canvas(layer, time.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 86_400))
                    }
                } else {
                    canvas(layer, 0)
                }
            }
        }
        .clipped()
        .accessibilityHidden(true)
    }

    private func canvas(_ layer: Art.Layer, _ seconds: Double) -> some View {
        // The drawings go on to both sides of that part, and all are this wide.
        let part = CGRect(x: isWide ? 0 : drawing.crop[0], y: drawing.crop[1], width: isWide ? 390 : drawing.crop[2], height: drawing.crop[3])
        return Canvas { context, size in
            let scale = max(size.width / part.width, size.height / part.height)
            context.translateBy(x: size.width / 2 - part.midX * scale, y: size.height / 2 - part.midY * scale)
            context.scaleBy(x: scale, y: scale)
            for item in layer.parts { context.draw(item, seconds: seconds, share: share) }
        }
    }
}
