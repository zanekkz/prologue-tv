package dev.prologue.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween

internal object TvMotion {
    // Keep the existing easing and distance, with fewer blended frames on 32-bit TVs.
    val compact = android.os.Build.VERSION.SDK_INT < 23 || !android.os.Process.is64Bit()
    private fun duration(normal: Int, light: Int) = if (compact) light else normal
    private val HeroFadeMillis = duration(320, 200)
    private val focusEasing = CubicBezierEasing(0.20f, 0.65f, 0.35f, 1f)

    fun <T> focus(focused: Boolean) = tween<T>(if (focused) duration(98, 76) else duration(120, 88), easing = focusEasing)
    fun <T> buttonFocus(focused: Boolean) = tween<T>(if (focused) duration(105, 80) else duration(120, 88), easing = focusEasing)
    fun <T> indicator() = tween<T>(duration(120, 88), easing = focusEasing)
    fun <T> indicatorVisibility(visible: Boolean) = tween<T>(if (visible) duration(100, 67) else duration(130, 84), easing = focusEasing)
    fun <T> control() = tween<T>(duration(125, 90), easing = FastOutSlowInEasing)
    fun <T> navigation() = tween<T>(duration(150, 100), easing = FastOutSlowInEasing)
    fun <T> arrival(overlay: Boolean) = tween<T>(if (overlay) duration(98, 76) else duration(120, 88), easing = focusEasing)
    fun heroFlight(distance: Float = 1f) =
        tween<Float>((duration(390, 250) * distance).toInt().coerceAtLeast(90), easing = CubicBezierEasing(.26f, .22f, .25f, 1f))
    fun brandOpening(reveal: Boolean) = tween<Float>(if (reveal) duration(300, 225) else duration(470, 330), easing = androidx.compose.animation.core.LinearEasing)
    fun <T> hero() = tween<T>(HeroFadeMillis, easing = FastOutSlowInEasing)
}
