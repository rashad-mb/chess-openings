import SwiftUI

/// Links to the openings that aren't on the map, which has those in `shown`.
struct OthersLink: Hashable {
    let shown: [String]
}

/// The openings the player is at most often, as places along a path.
struct MapView: View {
    let map: OpeningMap
    @Binding var path: NavigationPath
    /// Lets the picture grow into the page of its opening.
    let zoom: Namespace.ID
    @Environment(AppModel.self) private var model
    @State private var isShown = false

    private struct Stand {
        var x: CGFloat, y: CGFloat, radius: CGFloat
    }

    /// Where the places stand, on a map of 390 by 640: the most played one is the biggest, at the start of the path.
    private static let spots = [
        Stand(x: 112, y: 536, radius: 88), Stand(x: 284, y: 410, radius: 74), Stand(x: 108, y: 306, radius: 64),
        Stand(x: 288, y: 208, radius: 56), Stand(x: 112, y: 122, radius: 48), Stand(x: 276, y: 52, radius: 36),
    ]

    private var spots: [Stand] {
        var spots = Array(MapView.spots.prefix(map.stops.count))
        if map.nearby != nil {
            var last = MapView.spots[map.stops.count]
            if map.stops.count < 5 { last.radius = 40 }
            spots.append(last)
        }
        return spots
    }

    var body: some View {
        GeometryReader { space in
            let x = space.size.width / 390, y = space.size.height / 640, scale = min(x, y), spots = spots
            TrailView(points: spots.map { CGPoint(x: $0.x * x, y: $0.y * y) })
            ForEach(Array(map.stops.enumerated()), id: \.element.name) { i, stop in
                place(
                    stop.name, "\(stop.name), \(counted(stop.games, "game"))", at: spots[i], x, y, scale, order: i,
                    lights: stop.isLit ? stop.score : 0, known: stop.known, isDark: !stop.isLit
                ) { path.append(PlanLink(side: stop.side, name: stop.name)) }
            }
            if let nearby = map.nearby, let spot = spots.last {
                place(
                    nearby.name, "\(nearby.name), new for you", at: spot, x, y, scale, order: map.stops.count, lights: 0.08, known: 0, isDark: true
                ) { path.append(Spot(side: nearby.side, line: nearby.path)) }
            }
            if map.others > 0 {
                others.position(x: space.size.width - 74, y: space.size.height - 34 * scale - 26)
            }
        }
        .onAppear { isShown = true }
    }

    private func place(
        _ name: String, _ label: String, at spot: Stand, _ x: CGFloat, _ y: CGFloat, _ scale: CGFloat, order: Int, lights: Double, known: Double,
        isDark: Bool, open: @escaping () -> Void
    ) -> some View {
        let size = spot.radius * 1.96 * scale
        return Button(action: open) {
            ZStack {
                Circle().fill(Color.night)
                Circle().strokeBorder(Color.ring, lineWidth: 5)
                Circle().inset(by: 2.5).trim(from: 0, to: known).stroke(Color.brand, lineWidth: 5).rotationEffect(.degrees(-90))
                    .animation(.easeOut(duration: 0.9), value: known)
                if let drawing = model.places.of(name) {
                    SceneView(drawing: drawing, lights: lights, part: drawing.round, isDark: isDark)
                        .clipShape(.circle)
                        .padding(9)
                        .matchedTransitionSource(id: name, in: zoom)
                }
            }
            .frame(width: size, height: size)
            .contentShape(.circle)
            .overlay(alignment: .bottom) {
                SignView(signName(name), size: spot.radius < 60 ? 13 : 15, isDark: isDark).fixedSize().offset(y: 14)
            }
        }
        .buttonStyle(PressStyle())
        .accessibilityLabel(label)
        .position(x: spot.x * x, y: spot.y * y)
        .opacity(isShown ? 1 : 0)
        .offset(y: isShown ? 0 : 14)
        .animation(.easeOut(duration: 0.42).delay(Double(order) * 0.08), value: isShown)
    }

    /// The one sign that leads to everything else.
    private var others: some View {
        Button { path.append(OthersLink(shown: map.stops.map(\.name))) } label: {
            Text("Others")
                .font(.sign(16))
                .foregroundStyle(Color.ink)
                .padding(.leading, 16)
                .padding(.trailing, 24)
                .padding(.vertical, 10)
                .background(Color.paper, in: Pointer())
                .background(alignment: .topTrailing) {
                    Rectangle().fill(Color.wood).frame(width: 7, height: 74).offset(x: -31, y: -9)
                }
                .contentShape(.rect)
        }
        .buttonStyle(PressStyle())
    }
}

private struct Pointer: Shape {
    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.addLines([
            CGPoint(x: rect.minX, y: rect.minY), CGPoint(x: rect.maxX - 11, y: rect.minY), CGPoint(x: rect.maxX, y: rect.midY),
            CGPoint(x: rect.maxX - 11, y: rect.maxY), CGPoint(x: rect.minX, y: rect.maxY),
        ])
        path.closeSubpath()
        return path
    }
}

/// The path between the places. Now and then a light walks along it.
private struct TrailView: View {
    let points: [CGPoint]
    @Environment(\.accessibilityReduceMotion) private var reducesMotion

    var body: some View {
        let dots = dots
        TimelineView(.animation(minimumInterval: 1 / 30, paused: reducesMotion || ProcessInfo.processInfo.isLowPowerModeEnabled)) { time in
            Canvas { context, _ in
                let turn = (time.date.timeIntervalSinceReferenceDate / 9).truncatingRemainder(dividingBy: 1.4)
                let walker = turn * Double(dots.count)
                for (i, dot) in dots.enumerated() {
                    let near = reducesMotion ? 0 : max(0, 1 - abs(Double(i) - walker) / 4), radius = 1.75 + near * 1.6
                    context.fill(
                        Path(ellipseIn: CGRect(x: dot.x - radius, y: dot.y - radius, width: 2 * radius, height: 2 * radius)),
                        with: .color(Color(rgba: 0xF6E3_BBFF).opacity(0.5 + near * 0.5)))
                }
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    /// Points along the path, 11 apart.
    private var dots: [CGPoint] {
        var dots: [CGPoint] = []
        var left: CGFloat = 0
        for (a, b) in zip(points, points.dropFirst()) {
            let bend = (a.y - b.y) * 0.75
            var last = a
            for step in 1...200 {
                let t = CGFloat(step) / 200, u = 1 - t
                let point = CGPoint(
                    x: u * u * u * a.x + 3 * u * u * t * a.x + 3 * u * t * t * b.x + t * t * t * b.x,
                    y: u * u * u * a.y + 3 * u * u * t * (a.y - bend) + 3 * u * t * t * (b.y + bend) + t * t * t * b.y)
                left -= hypot(point.x - last.x, point.y - last.y)
                if left <= 0 {
                    dots.append(point)
                    left += 11
                }
                last = point
            }
        }
        return dots
    }
}

/// Hills under a starry sky.
struct LandView: View {
    private static let trees: [(x: CGFloat, y: CGFloat, size: CGFloat)] = [
        (206, 170, 0.7), (222, 178, 0.6), (24, 262, 0.8), (368, 336, 0.9), (352, 344, 0.7), (188, 396, 0.9), (206, 404, 0.7), (22, 452, 1),
        (356, 540, 1), (214, 560, 1.1), (196, 570, 0.8),
    ]

    var body: some View {
        Canvas { context, size in
            let x = size.width / 390, y = size.height / 780
            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(.night))
            var seed: UInt64 = 7
            func random() -> CGFloat {
                seed = seed * 16_807 % 2_147_483_647
                return CGFloat(seed) / 2_147_483_647
            }
            for _ in 0..<34 {
                let radius = 0.5 + random() * 1.1, at = CGPoint(x: random() * size.width, y: random() * 150 * y)
                context.fill(
                    Path(ellipseIn: CGRect(x: at.x - radius, y: at.y - radius, width: 2 * radius, height: 2 * radius)),
                    with: .color(.white.opacity(0.3 + random() * 0.6)))
            }
            func hill(_ color: UInt32, _ top: CGFloat, _ first: CGPoint, _ middle: CGPoint, _ end: CGFloat) {
                var path = Path()
                path.move(to: CGPoint(x: 0, y: top * y))
                path.addQuadCurve(to: CGPoint(x: middle.x * x, y: middle.y * y), control: CGPoint(x: first.x * x, y: first.y * y))
                // Goes on as smoothly as it came.
                path.addQuadCurve(
                    to: CGPoint(x: size.width, y: end * y), control: CGPoint(x: (2 * middle.x - first.x) * x, y: (2 * middle.y - first.y) * y))
                path.addLine(to: CGPoint(x: size.width, y: size.height))
                path.addLine(to: CGPoint(x: 0, y: size.height))
                path.closeSubpath()
                context.fill(path, with: .color(Color(rgba: color)))
            }
            hill(0x1A27_44FF, 150, CGPoint(x: 90, y: 100), CGPoint(x: 200, y: 138), 110)
            hill(0x1E2D_4EFF, 310, CGPoint(x: 120, y: 250), CGPoint(x: 230, y: 298), 280)
            hill(0x2234_58FF, 480, CGPoint(x: 100, y: 420), CGPoint(x: 220, y: 466), 450)
            hill(0x273B_62FF, 640, CGPoint(x: 140, y: 590), CGPoint(x: 250, y: 630), 610)
            for tree in LandView.trees {
                var path = Path()
                path.addLines([
                    CGPoint(x: tree.x * x, y: tree.y * y), CGPoint(x: (tree.x + 11 * tree.size) * x, y: tree.y * y + 34 * tree.size * x),
                    CGPoint(x: (tree.x - 11 * tree.size) * x, y: tree.y * y + 34 * tree.size * x),
                ])
                path.closeSubpath()
                context.fill(path, with: .color(Color(rgba: 0x1521_38FF)))
            }
        }
        .ignoresSafeArea()
        .accessibilityHidden(true)
    }
}
