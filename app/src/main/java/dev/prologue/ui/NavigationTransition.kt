package dev.prologue.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val TopNavigationHeight = 72.dp

/** A draw-only entrance cue. The destination owns input and layout immediately. */
@Composable
internal fun Modifier.navigationArrival(
    destination: Any,
    overlay: Boolean = false,
    enabled: Boolean = true,
    topInset: Dp = 0.dp,
    shadeAlpha: Float? = null,
): Modifier {
    val entranceAlpha = shadeAlpha ?: if (overlay) .08f else .045f
    val shade = remember { Animatable(if (enabled) entranceAlpha else 0f) }
    LaunchedEffect(destination, enabled, overlay, entranceAlpha) {
        if (enabled) {
            if (shadeAlpha != null || shade.value == 0f) shade.snapTo(entranceAlpha)
            shade.animateTo(0f, TvMotion.arrival(overlay))
        } else {
            shade.snapTo(0f)
        }
    }
    return drawWithContent {
        drawContent()
        val alpha = if (enabled) shade.value else 0f
        val top = topInset.toPx()
        if (alpha > 0f && top < size.height) {
            drawRect(PrologueTokens.Background.copy(alpha = alpha), Offset(0f, top), Size(size.width, size.height - top))
        }
    }
}

/** Moves only the rendered content; layout and interaction remain with the destination. */
@Composable
internal fun Modifier.contentArrival(
    destination: Any,
    horizontal: Dp = 0.dp,
    vertical: Dp = 6.dp,
    hero: Boolean = false,
): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(destination) {
        if (progress.value == 1f) progress.snapTo(0f)
        progress.animateTo(1f, if (hero) TvMotion.hero() else TvMotion.arrival(overlay = true))
    }
    return graphicsLayer {
        val remaining = 1f - progress.value
        translationX = horizontal.toPx() * remaining
        translationY = vertical.toPx() * remaining
        alpha = 1f - (if (hero) .42f else .18f) * remaining
    }
}
