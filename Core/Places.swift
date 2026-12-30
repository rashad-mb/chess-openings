import Foundation

/// A drawing of a place at night, made by tools/places/export.js, which also describes the format.
final class PlaceDrawing {
    indirect enum Item {
        case shape(Shape)
        /// Windows light up in the order of their numbers.
        case window(number: Int, path: String)
        /// What a lit window throws on the water.
        case shine(number: Int, opacity: Double, path: String)
        /// Items that move together.
        case group(Group)
    }

    struct Shape {
        let paint: Paint
        let opacity: Double
        /// Nil for a filled shape, otherwise the width of its line.
        let width: Double?
        let path: String
    }

    struct Group {
        let matrix: [Double]
        let pivot: (x: Double, y: Double)
        let duration: Double, delay: Double
        let alternates: Bool, isLinear: Bool
        let frames: [Frame]
        let items: [Item]
        let clip: String?

        /// Where the group is after some seconds.
        func frame(at seconds: Double) -> Frame {
            if duration <= 0 || frames.count == 1 { return frames[0] }
            let turns = (seconds - delay) / duration, whole = turns.rounded(.down)
            var time = turns - whole
            if alternates && !Int(whole).isMultiple(of: 2) { time = 1 - time }
            guard let next = frames.firstIndex(where: { $0.time > time }) else { return frames[frames.count - 1] }
            if next == 0 { return frames[0] }
            let a = frames[next - 1], b = frames[next]
            let part = (time - a.time) / (b.time - a.time)
            return a.mix(b, isLinear ? part : part * part * (3 - 2 * part))
        }
    }

    struct Frame {
        var time: Double, x: Double, y: Double, degrees: Double, scaleX: Double, scaleY: Double, skew: Double, opacity: Double

        func mix(_ b: Frame, _ part: Double) -> Frame {
            func mix(_ a: Double, _ b: Double) -> Double { a + (b - a) * part }
            return Frame(
                time: mix(time, b.time), x: mix(x, b.x), y: mix(y, b.y), degrees: mix(degrees, b.degrees),
                scaleX: mix(scaleX, b.scaleX), scaleY: mix(scaleY, b.scaleY), skew: mix(skew, b.skew), opacity: mix(opacity, b.opacity))
        }
    }

    /// Colors are RGBA. A gradient has two ends and more than one stop.
    struct Paint {
        let ends: [Double]
        let stops: [(at: Double, color: UInt32)]
    }

    /// The part that shows the place best: x, y, width and height.
    let crop: [Double]
    let items: [Item]
    let windows: Int

    fileprivate init(crop: [Double], lines: ArraySlice<Substring>) {
        self.crop = crop
        var rest = lines
        items = PlaceDrawing.items(&rest)
        windows = items.reduce(0) { if case .window = $1 { $0 + 1 } else { $0 } }
    }

    fileprivate static func numbers(_ text: Substring) -> [Double] { text.split(separator: " ").map { Double($0) ?? 0 } }

    private static func paint(_ text: Substring) -> Paint {
        func color(_ hex: Substring) -> UInt32 { UInt32(hex, radix: 16) ?? 0 }
        let parts = text.split(separator: "|")
        if parts.count == 1 { return Paint(ends: [], stops: [(0, color(text))]) }
        return Paint(ends: numbers(parts[0]), stops: parts.dropFirst().map { stop in
            let pair = stop.split(separator: " ")
            return (Double(pair[0]) ?? 0, color(pair[1]))
        })
    }

    /// Reads items up to the end of their group.
    private static func items(_ rest: inout ArraySlice<Substring>) -> [Item] {
        var found: [Item] = []
        while let line = rest.popFirst() {
            let part = line.split(separator: "\t", omittingEmptySubsequences: false)
            switch part[0] {
            case "fill":
                found.append(.shape(Shape(paint: paint(part[1]), opacity: Double(part[2]) ?? 1, width: nil, path: String(part[3]))))
            case "line":
                found.append(.shape(Shape(paint: paint(part[1]), opacity: Double(part[2]) ?? 1, width: Double(part[3]), path: String(part[4]))))
            case "window": found.append(.window(number: Int(part[1]) ?? 0, path: String(part[2])))
            case "shine": found.append(.shine(number: Int(part[1]) ?? 0, opacity: Double(part[2]) ?? 1, path: String(part[3])))
            case "open":
                var clip: String?
                if let next = rest.first, next.hasPrefix("clip\t") {
                    clip = String(next.dropFirst(5))
                    rest.removeFirst()
                }
                let pivot = numbers(part[2]), time = part[3].split(separator: " ")
                let frames = part[4].split(separator: "|").map { text -> Frame in
                    let n = numbers(text)
                    return Frame(time: n[0], x: n[1], y: n[2], degrees: n[3], scaleX: n[4], scaleY: n[5], skew: n[6], opacity: n[7])
                }
                found.append(.group(Group(
                    matrix: numbers(part[1]), pivot: (pivot[0], pivot[1]), duration: Double(time[0]) ?? 0, delay: Double(time[1]) ?? 0,
                    alternates: time[2] == "1", isLinear: time[3] == "linear", frames: frames, items: items(&rest), clip: clip)))
            case "close": return found
            default: break
            }
        }
        return found
    }
}

/// All drawings, and which opening lives where. Each is read when it is first needed.
final class Places {
    private struct Entry {
        let openings: [String]
        let crop: [Double]
        var lines: ArraySlice<Substring>
    }

    private var drawn: [Entry] = []
    /// For openings without a drawing of their own.
    private var villages: [Entry] = []
    private var read: [String: PlaceDrawing] = [:]

    init(_ text: String) {
        let lines = text.split(separator: "\n")
        let heads = lines.indices.filter { lines[$0].hasPrefix("place\t") }
        for (i, head) in heads.enumerated() {
            let part = lines[head].split(separator: "\t", omittingEmptySubsequences: false)
            let entry = Entry(
                openings: part[1].split(separator: ";").map(String.init), crop: PlaceDrawing.numbers(part[2]),
                lines: lines[(head + 1)..<(i + 1 < heads.count ? heads[i + 1] : lines.count)])
            if entry.openings.isEmpty { villages.append(entry) } else { drawn.append(entry) }
        }
    }

    func of(_ opening: String) -> PlaceDrawing? {
        let id: String, entry: Entry
        if let i = drawn.firstIndex(where: { $0.openings.contains { opening.hasPrefix($0) } }) {
            (id, entry) = ("\(i)", drawn[i])
        } else if !villages.isEmpty {
            let i = opening.utf8.reduce(7) { ($0 * 31 + Int($1)) % 99_991 } % villages.count
            (id, entry) = ("village \(i)", villages[i])
        } else {
            return nil
        }
        if let known = read[id] { return known }
        let drawing = PlaceDrawing(crop: entry.crop, lines: entry.lines)
        read[id] = drawing
        return drawing
    }
}

/// The openings screen: the places the player is at most often.
struct OpeningMap: Hashable {
    /// One opening, with either color.
    struct Stop: Hashable {
        let name: String
        /// The color it is played with more often.
        let side: Side
        let games: Int
        /// Points per game, from 0 to 1.
        let score: Double
        /// How much of its lines the player knows, from 0 to 1.
        let known: Double

        /// A place needs some games before its lights go on.
        var isLit: Bool { games >= OpeningMap.lit }
    }

    static let stops = 5
    static let lit = 10

    let stops: [Stop]
    let others: Int

    init(plans: [Side: [OpeningPlan]], lines: (Side, String) -> [OpeningLine]) {
        let all = Dictionary(grouping: Side.allCases.flatMap { plans[$0] ?? [] }, by: \.name).compactMap { name, both -> (stop: Stop, recent: Int)? in
            let games = both.reduce(0) { $0 + $1.tally.total }, own = both.flatMap { lines($0.side, name) }
            if games == 0 && own.isEmpty { return nil }
            let points = both.reduce(0) { $0 + $1.tally.score * Double($1.tally.total) }
            let side = both.max { $0.tally.total < $1.tally.total }!.side
            let stop = Stop(
                name: name, side: side, games: games, score: games == 0 ? 0 : points / Double(games),
                known: own.isEmpty ? 0 : Double(own.filter { $0.status == .known }.count) / Double(own.count))
            return (stop, both.reduce(0) { $0 + $1.recent })
        }
        .sorted { ($0.recent, $0.stop.games, $1.stop.name) > ($1.recent, $1.stop.games, $0.stop.name) }
        // What was only played years ago, or once in a while, isn't one of the player's openings. With few games, it is all there is.
        let often = [OpeningMap.lit, 2].map { least in all.filter { $0.recent >= least } }.first { !$0.isEmpty }
        stops = (often ?? all).prefix(OpeningMap.stops).map(\.stop)
        others = all.count - stops.count
    }
}

/// The name on a sign: "Sicilian" for "Sicilian Defense".
func signName(_ opening: String) -> String {
    guard let ending = [" Defense", " Opening", " Game", " System"].first(where: opening.hasSuffix) else { return opening }
    let short = String(opening.dropLast(ending.count))
    if short == "Petrov's" { return "Petrov" }
    return short.hasSuffix("'s") || ["Center", "Indian", "Modern", "Old Indian"].contains(short) ? opening : short
}
