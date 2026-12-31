package dev.prologue.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val TopNavigationHeight = 60.dp

/** A draw-only entrance cue. The destination owns input and layout immediately. */
@Composable
internal fun Modifier.navigationArrival(
    destination: Any,
    overlay: Boolean = false,
    enabled: Boolean = true,
    topInset: Dp = 0.dp,
    shadeAlpha: Float? = null,
): Modifier {
    // Avoid a second full-screen blend on top of destination content animations.
    if (TvMotion.compact && !overlay) return this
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

/** Keep a visited tab's lazy layout alive only while switching between the two tabs.
 * An unplaced subtree doesn't draw or participate in remote focus traversal. */
@Composable
internal fun TabContent(active: Boolean, warm: Boolean = false, content: @Composable () -> Unit) {
    var visited by remember { androidx.compose.runtime.mutableStateOf(false) }
    if ((active || warm) && !visited) androidx.compose.runtime.SideEffect { visited = true }
    if (active || visited || warm) {
        androidx.compose.ui.layout.Layout(content = content, modifier = Modifier.fillMaxSize()) { children, bounds ->
            val visible = children.map { it.measure(bounds) }
            layout(bounds.maxWidth, bounds.maxHeight) { if (active) visible.forEach { it.placeWithLayer(0, 0) } }
        }
    }
}
