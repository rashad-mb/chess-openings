package com.rashadmb.chess.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The app is always dark, so every color is picked for a dark background. The same colors as on the iPhone. */
object Palette {
    val brand = Color(0xFF61C2A1)

    /** Behind white text. */
    val button = Color(0xFF2B7861)
    val lightSquare = Color(0xFFCCD6CC)
    val darkSquare = Color(0xFF4F8270)
    val win = Color(0xFF5CBF7A)
    val loss = Color(0xFFF06B63)
    val shaky = Color(0xFFE0A53A)

    /** The arrows of a plan, readable on both square colors. */
    val plan = Color(0xFF2E9E5B)
    val threat = Color(0xFFD9483F)
    val card = Color(0xFF1C1C1E)
    val raised = Color(0xFF3A3A3D)
    val dim = Color(0xFF9A9AA0)
    val faint = Color(0xFF6A6A70)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Palette.brand,
        onPrimary = Color.Black,
        secondary = Palette.brand,
        secondaryContainer = Color(0xFF24493D),
        onSecondaryContainer = Palette.brand,
        background = Color.Black,
        onBackground = Color.White,
        surface = Color.Black,
        onSurface = Color.White,
        onSurfaceVariant = Palette.dim,
        surfaceContainerLow = Palette.card,
        surfaceContainer = Palette.card,
        surfaceContainerHigh = Color(0xFF2A2A2D),
        surfaceContainerHighest = Palette.raised,
        outline = Palette.faint,
        outlineVariant = Color(0xFF333336),
        error = Palette.loss,
    ),
    content = content)
