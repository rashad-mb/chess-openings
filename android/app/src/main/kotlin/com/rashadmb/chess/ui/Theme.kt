package com.rashadmb.chess.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

private fun color(rgb: Long) = Color(0xFF000000 or rgb)
private fun mix(a: Color, part: Float, b: Color) =
    Color(a.red * part + b.red * (1 - part), a.green * part + b.green * (1 - part), a.blue * part + b.blue * (1 - part))

/** The colors to choose from. All of them are dark. The same as on the iPhone. */
enum class Theme(
    val label: String,
    background: Long, tint: Long, text: Long, dim: Long, accent: Long, good: Long, bad: Long, ink: Long,
    lightSquare: Long, darkSquare: Long, lightMark: Long, darkMark: Long,
    whitePiece: Long, whiteLine: Long, whiteShade: Long, blackPiece: Long, blackLine: Long, blackShade: Long,
) {
    GRAPHITE("Graphite", 0x151618, 0xB9C0CC, 0xF3F3F1, 0xA9ADB5, 0x7CC0FF, 0x6FCF9F, 0xFF7D6B, 0x0B1B2A, 0xDCDEE2, 0x868D99, 0xBCDCF7, 0x6BA3D3,
        0xFFFFFF, 0x3C4048, 0xCFD3DA, 0x25272C, 0xC3C8D1, 0x121316),
    WALNUT("Walnut", 0x1D1613, 0xD8A87C, 0xF6ECDF, 0xBFA995, 0xF2B552, 0x7FBF8F, 0xF0705A, 0x2B1A0C, 0xECD6B2, 0xAB7C55, 0xF1CF7D, 0xCF9A3F,
        0xFFF6E6, 0x4A3324, 0xDCBF98, 0x33211A, 0xD9A985, 0x1C100B),
    NIGHT("Night", 0x121A2E, 0x7F9BE0, 0xF4EEE0, 0xA3AECB, 0xFFC968, 0x5FC2AE, 0xF07A63, 0x2A1F26, 0xB4C2DC, 0x647AA3, 0xE8CF90, 0xC9A962,
        0xFBEED9, 0x3A3346, 0xD9B893, 0x3B1A2B, 0xE9B9A0, 0x230D19),
    FOREST("Forest", 0x0F1D19, 0x86C9A8, 0xEEF4E6, 0x9DB8AA, 0xDBE07A, 0x62CBA0, 0xF27F6B, 0x1C2410, 0xDBE5CF, 0x64917A, 0xE6E08E, 0xB0B352,
        0xFBF8EA, 0x2C3D33, 0xCFD0AC, 0x19302A, 0xA8D6BE, 0x0C1B17),
    LAGOON("Lagoon", 0x0B2228, 0x6FC3CC, 0xEEF6F1, 0x96B8BD, 0xFFD25E, 0x5FD3B3, 0xFF7F68, 0x2A2107, 0xD5E8E4, 0x4D8F97, 0xF3DD8A, 0xC2AB4B,
        0xFFFAF0, 0x25444A, 0xD3CDB2, 0x0F3038, 0x9BD3D8, 0x071B20),
    PLUM("Plum", 0x21151F, 0xD795B4, 0xF8ECE6, 0xC3A5B3, 0xFFC49A, 0x7CCBB0, 0xFF6F73, 0x351A1C, 0xEEDBD6, 0xA3738A, 0xF7CFA4, 0xD1945F,
        0xFFF4EA, 0x4A2C3C, 0xDFBFAE, 0x3A1C30, 0xE4ADC0, 0x200D1A);

    private val tint = color(tint)
    val background = color(background)
    val text = color(text)
    val dim = color(dim)

    /** Everything that can be tapped, behind [ink]. */
    val accent = color(accent)
    val good = color(good)
    val bad = color(bad)
    val ink = color(ink)
    val lightSquare = color(lightSquare)
    val darkSquare = color(darkSquare)

    /** Squares of the last move, and the one that is picked. */
    val lightMark = color(lightMark)
    val darkMark = color(darkMark)
    val whitePiece = color(whitePiece)
    val whiteLine = color(whiteLine)
    val whiteShade = color(whiteShade)
    val blackPiece = color(blackPiece)
    val blackLine = color(blackLine)
    val blackShade = color(blackShade)

    val panel = mix(this.tint, 0.10f, this.background)
    val divider = mix(this.tint, 0.14f, this.background)
    val raised = mix(this.tint, 0.19f, this.background)
    val outline = mix(this.tint, 0.25f, this.background)
    val selected = mix(this.tint, 0.32f, this.background)
    val branch = mix(this.tint, 0.45f, this.background)
    val shadow = mix(this.tint, 0.08f, this.background)
    val faint = mix(this.dim, 0.78f, this.background)
    val accentEdge = mix(this.accent, 0.72f, Color.Black)
    val mark = mix(this.bad, 0.30f, this.background)
}

/** The theme in use. */
object Palette {
    var theme by mutableStateOf(Theme.GRAPHITE)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val theme = Palette.theme
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = theme.accent,
            onPrimary = theme.ink,
            secondary = theme.accent,
            secondaryContainer = theme.raised,
            onSecondaryContainer = theme.accent,
            background = theme.background,
            onBackground = theme.text,
            surface = theme.background,
            onSurface = theme.text,
            onSurfaceVariant = theme.dim,
            surfaceContainerLow = theme.panel,
            surfaceContainer = theme.panel,
            surfaceContainerHigh = theme.raised,
            surfaceContainerHighest = theme.raised,
            outline = theme.faint,
            outlineVariant = theme.outline,
            error = theme.bad,
        ),
        content = content)
}
