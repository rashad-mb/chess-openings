package com.rashadmb.chess.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest

// How things feel under the finger: they give way at once, and spring back.

/** How far something is pressed, from 0 to 1. Even a quick tap goes all the way down. */
@Composable
private fun pressed(touch: MutableInteractionSource): State<Float> {
    val depth = remember { Animatable(0f) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(touch) {
        touch.interactions.collectLatest {
            if (it is PressInteraction.Press) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                depth.animateTo(1f, tween(60))
            } else if (it is PressInteraction.Release || it is PressInteraction.Cancel) {
                if (it is PressInteraction.Release) depth.animateTo(1f, tween(50))
                depth.animateTo(0f, spring(0.45f, 700f))
            }
        }
    }
    return depth.asState()
}

/** Something to tap that shrinks a little under the finger. */
@Composable
fun Modifier.pressable(enabled: Boolean = true, label: String? = null, onClick: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    val depth = pressed(touch)
    return graphicsLayer {
        scaleX = 1 - 0.05f * depth.value
        scaleY = scaleX
    }.clickable(touch, null, enabled, label, Role.Button, onClick)
}

/** A button like a key: it stands on a darker edge, and goes down onto it. */
@Composable
fun KeyButton(text: String, face: Color, edge: Color, ink: Color, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val depth = pressed(touch)
    Box(
        modifier.heightIn(min = 52.dp).drawBehind {
            val height = EDGE.toPx()
            val corner = CornerRadius(16.dp.toPx())
            val area = Size(size.width, size.height - height)
            val down = if (enabled) height * depth.value else height
            if (enabled) drawRoundRect(edge, Offset(0f, height), area, corner)
            drawRoundRect(if (enabled) face else Palette.card, Offset(0f, down), area, corner)
        }.clickable(touch, null, enabled, role = Role.Button, onClick = onClick).padding(20.dp, 10.dp, 20.dp, 10.dp + EDGE)
            .offset { IntOffset(0, (EDGE.toPx() * if (enabled) depth.value else 1f).toInt()) },
        Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = if (enabled) ink else Palette.faint, maxLines = 1)
    }
}

private val EDGE = 5.dp

/** What a new screen does when it opens: it comes up a little and settles. */
@Composable
fun Modifier.settling(key: Any?): Modifier {
    val shown = remember(key) { Animatable(if (key == null) 1f else 0f) }
    LaunchedEffect(key) { shown.animateTo(1f, tween(280, easing = FastOutSlowInEasing)) }
    return graphicsLayer {
        alpha = shown.value
        translationY = (1 - shown.value) * 28.dp.toPx()
    }
}
