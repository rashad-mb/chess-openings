package com.rashadmb.chess.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The app is always dark, so every color is picked for a night sky. The same colors as on the iPhone. */
object Palette {
    /** Lit windows, and everything that can be tapped. Behind [ink]. */
    val brand = Color(0xFFFFC968)
    val lightSquare = Color(0xFFE2BD9D)
    val darkSquare = Color(0xFF96505A)
    val win = Color(0xFF7ED196)
    val loss = Color(0xFFFF8272)
    val shaky = Color(0xFFFFB057)

    /** Arrows, readable on both square colors. */
    val better = Color(0xFF2FA866)
    val wrong = Color(0xFFE0362F)
    val hint = Color(0xFF7CC5E8)

    /** Signs, and what is written on them. */
    val paper = Color(0xFFF6EAD2)
    val ink = Color(0xFF2A1F26)
    val wood = Color(0xFF6B4A35)

    val night = Color(0xFF16213A)
    val bar = Color(0xFF111A30)
    val card = Color(0xFF223154)
    val raised = Color(0xFF384A78)
    val ring = Color(0xFF46547F)
    val dim = Color(0xFFB3BDDC)
    val faint = Color(0xFF7683AE)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Palette.brand,
        onPrimary = Palette.ink,
        secondary = Palette.brand,
        secondaryContainer = Color(0xFF3A3F55),
        onSecondaryContainer = Palette.brand,
        background = Palette.night,
        onBackground = Color.White,
        surface = Palette.night,
        onSurface = Color.White,
        onSurfaceVariant = Palette.dim,
        surfaceContainerLow = Palette.card,
        surfaceContainer = Palette.card,
        surfaceContainerHigh = Color(0xFF2B3C66),
        surfaceContainerHighest = Palette.raised,
        outline = Palette.faint,
        outlineVariant = Color(0xFF34446F),
        error = Palette.loss,
    ),
    content = content)
