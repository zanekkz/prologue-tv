package dev.prologue.v2.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector3D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun BoxScope.NavigationFocusIndicator(
    navigationFocused: Boolean,
    targetOffset: Dp,
    targetWidth: Dp,
    targetHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val target = IndicatorGeometry(targetOffset, targetWidth, targetHeight)
    val geometry = remember { Animatable(target, indicatorConverter) }
    val indicatorAlpha = remember { Animatable(0f) }
    LaunchedEffect(navigationFocused, target) {
        if (!navigationFocused) return@LaunchedEffect
        if (indicatorAlpha.value == 0f) geometry.snapTo(target)
        else if (geometry.value != target) geometry.animateTo(target, TvMotion.indicator())
    }
    LaunchedEffect(navigationFocused) {
        val alpha = if (navigationFocused) 1f else 0f
        if (indicatorAlpha.value != alpha) {
            indicatorAlpha.animateTo(alpha, TvMotion.indicatorVisibility(navigationFocused))
        }
    }
    Box(modifier.matchParentSize().drawBehind {
        val alpha = indicatorAlpha.value
        if (alpha > 0f) {
            val width = geometry.value.width.roundToPx().toFloat()
            val height = geometry.value.height.roundToPx().toFloat()
            val offset = geometry.value.offset.roundToPx().toFloat()
            val left = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr) offset
                else size.width - offset - width
            drawRoundRect(
                color = Color.White.copy(alpha = PrologueTokens.NavigationFocusAlpha * alpha),
                topLeft = Offset(left, ((size.height - height) / 2f).roundToInt().toFloat()),
                size = Size(width, height),
                cornerRadius = CornerRadius(minOf(width, height) / 2f),
            )
        }
    })
}


private data class IndicatorGeometry(val offset: Dp, val width: Dp, val height: Dp)

private val indicatorConverter = TwoWayConverter<IndicatorGeometry, AnimationVector3D>(
    convertToVector = { AnimationVector3D(it.offset.value, it.width.value, it.height.value) },
    convertFromVector = { IndicatorGeometry(it.v1.dp, it.v2.dp, it.v3.dp) },
)
