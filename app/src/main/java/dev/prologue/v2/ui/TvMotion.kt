package dev.prologue.v2.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween

internal object TvMotion {
    private const val HeroFadeMillis = 320
    private val focusEasing = CubicBezierEasing(0.20f, 0.65f, 0.35f, 1f)

    fun <T> focus(focused: Boolean) = tween<T>(if (focused) 120 else 150, easing = focusEasing)
    fun <T> buttonFocus(focused: Boolean) = tween<T>(if (focused) 125 else 150, easing = focusEasing)
    fun <T> indicator() = tween<T>(150, easing = focusEasing)
    fun <T> indicatorVisibility(visible: Boolean) = tween<T>(if (visible) 100 else 130, easing = focusEasing)
    fun <T> control() = tween<T>(160, easing = FastOutSlowInEasing)
    fun <T> navigation() = tween<T>(200, easing = FastOutSlowInEasing)
    fun <T> arrival(overlay: Boolean) = tween<T>(if (overlay) 120 else 150, easing = focusEasing)
    fun heroFlight(distance: Float = 1f) =
        tween<Float>((390 * distance).toInt().coerceAtLeast(90), easing = CubicBezierEasing(.26f, .22f, .25f, 1f))
    fun brandOpening() = tween<Float>(1_130, easing = androidx.compose.animation.core.LinearEasing)
    fun <T> hero() = tween<T>(HeroFadeMillis, easing = FastOutSlowInEasing)
}
