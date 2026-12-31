import SwiftUI

extension Color {
    init(rgba: UInt32) {
        self.init(
            red: Double(rgba >> 24) / 255, green: Double(rgba >> 16 & 0xFF) / 255, blue: Double(rgba >> 8 & 0xFF) / 255, opacity: Double(rgba & 0xFF) / 255)
    }

    fileprivate init(rgb: UInt32) { self.init(rgba: rgb << 8 | 0xFF) }
}

/// `part` of `a` over `b`.
private func mix(_ a: UInt32, _ part: Double, _ b: UInt32) -> Color {
    func channel(_ shift: UInt32) -> Double { (Double(a >> shift & 0xFF) * part + Double(b >> shift & 0xFF) * (1 - part)) / 255 }
    return Color(red: channel(16), green: channel(8), blue: channel(0))
}

/// The colors to choose from. All of them are dark. The same as on Android.
struct Theme: Identifiable, Equatable, Sendable {
    let name: String
    let background, text, dim: Color
    /// Everything that can be tapped, behind `ink`.
    let accent: Color
    let good, bad, ink: Color
    let lightSquare, darkSquare: Color
    /// Squares of the last move, and the one that is picked.
    let lightMark, darkMark: Color
    let whitePiece, whiteLine, whiteShade, blackPiece, blackLine, blackShade: Color
    let panel, divider, raised, outline, selected, branch, shadow, faint, accentEdge, mark: Color

    var id: String { name }

    static func == (a: Theme, b: Theme) -> Bool { a.name == b.name }

    private init(
        _ name: String, _ background: UInt32, tint: UInt32, text: UInt32, dim: UInt32, accent: UInt32, good: UInt32, bad: UInt32, ink: UInt32,
        squares: (light: UInt32, dark: UInt32), marks: (light: UInt32, dark: UInt32),
        white: (piece: UInt32, line: UInt32, shade: UInt32), black: (piece: UInt32, line: UInt32, shade: UInt32)
    ) {
        self.name = name
        self.background = Color(rgb: background)
        self.text = Color(rgb: text)
        self.dim = Color(rgb: dim)
        self.accent = Color(rgb: accent)
        self.good = Color(rgb: good)
        self.bad = Color(rgb: bad)
        self.ink = Color(rgb: ink)
        lightSquare = Color(rgb: squares.light)
        darkSquare = Color(rgb: squares.dark)
        lightMark = Color(rgb: marks.light)
        darkMark = Color(rgb: marks.dark)
        (whitePiece, whiteLine, whiteShade) = (Color(rgb: white.piece), Color(rgb: white.line), Color(rgb: white.shade))
        (blackPiece, blackLine, blackShade) = (Color(rgb: black.piece), Color(rgb: black.line), Color(rgb: black.shade))
        panel = mix(tint, 0.10, background)
        divider = mix(tint, 0.14, background)
        raised = mix(tint, 0.19, background)
        outline = mix(tint, 0.25, background)
        selected = mix(tint, 0.32, background)
        branch = mix(tint, 0.45, background)
        shadow = mix(tint, 0.08, background)
        faint = mix(dim, 0.78, background)
        accentEdge = mix(accent, 0.72, 0)
        mark = mix(bad, 0.30, background)
    }

    static let graphite = Theme(
        "Graphite", 0x151618, tint: 0xB9C0CC, text: 0xF3F3F1, dim: 0xA9ADB5, accent: 0x7CC0FF, good: 0x6FCF9F, bad: 0xFF7D6B, ink: 0x0B1B2A,
        squares: (0xDCDEE2, 0x868D99), marks: (0xBCDCF7, 0x6BA3D3), white: (0xFFFFFF, 0x3C4048, 0xCFD3DA), black: (0x25272C, 0xC3C8D1, 0x121316))

    static let all = [
        graphite,
        Theme(
            "Walnut", 0x1D1613, tint: 0xD8A87C, text: 0xF6ECDF, dim: 0xBFA995, accent: 0xF2B552, good: 0x7FBF8F, bad: 0xF0705A, ink: 0x2B1A0C,
            squares: (0xECD6B2, 0xAB7C55), marks: (0xF1CF7D, 0xCF9A3F), white: (0xFFF6E6, 0x4A3324, 0xDCBF98), black: (0x33211A, 0xD9A985, 0x1C100B)),
        Theme(
            "Night", 0x121A2E, tint: 0x7F9BE0, text: 0xF4EEE0, dim: 0xA3AECB, accent: 0xFFC968, good: 0x5FC2AE, bad: 0xF07A63, ink: 0x2A1F26,
            squares: (0xB4C2DC, 0x647AA3), marks: (0xE8CF90, 0xC9A962), white: (0xFBEED9, 0x3A3346, 0xD9B893), black: (0x3B1A2B, 0xE9B9A0, 0x230D19)),
        Theme(
            "Forest", 0x0F1D19, tint: 0x86C9A8, text: 0xEEF4E6, dim: 0x9DB8AA, accent: 0xDBE07A, good: 0x62CBA0, bad: 0xF27F6B, ink: 0x1C2410,
            squares: (0xDBE5CF, 0x64917A), marks: (0xE6E08E, 0xB0B352), white: (0xFBF8EA, 0x2C3D33, 0xCFD0AC), black: (0x19302A, 0xA8D6BE, 0x0C1B17)),
        Theme(
            "Lagoon", 0x0B2228, tint: 0x6FC3CC, text: 0xEEF6F1, dim: 0x96B8BD, accent: 0xFFD25E, good: 0x5FD3B3, bad: 0xFF7F68, ink: 0x2A2107,
            squares: (0xD5E8E4, 0x4D8F97), marks: (0xF3DD8A, 0xC2AB4B), white: (0xFFFAF0, 0x25444A, 0xD3CDB2), black: (0x0F3038, 0x9BD3D8, 0x071B20)),
        Theme(
            "Plum", 0x21151F, tint: 0xD795B4, text: 0xF8ECE6, dim: 0xC3A5B3, accent: 0xFFC49A, good: 0x7CCBB0, bad: 0xFF6F73, ink: 0x351A1C,
            squares: (0xEEDBD6, 0xA3738A), marks: (0xF7CFA4, 0xD1945F), white: (0xFFF4EA, 0x4A2C3C, 0xDFBFAE), black: (0x3A1C30, 0xE4ADC0, 0x200D1A)),
    ]
}

/// The theme in use.
@MainActor @Observable
final class Palette {
    private static let shared = Palette()
    private var used = Theme.all.first { $0.name == UserDefaults.standard.string(forKey: "theme") } ?? .graphite

    static var theme: Theme {
        get { shared.used }
        set {
            shared.used = newValue
            UserDefaults.standard.set(newValue.name, forKey: "theme")
        }
    }
}
