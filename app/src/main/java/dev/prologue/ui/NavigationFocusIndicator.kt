package dev.prologue.ui

import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.roundToInt

private const val FalloffSamples = 17

internal fun Modifier.navigationFocusGlow(opacity: State<Float>) = drawWithCache {
    val radius = (size.width * .67f).coerceAtLeast(1f)
    val verticalScale = size.height * .65f / radius
    val center = Offset(size.width / 2f, size.height / 2f)
    val colors = IntArray(FalloffSamples) { index ->
        val distance = index.toFloat() / (FalloffSamples - 1)
        val smooth = distance * distance * (3f - 2f * distance)
        (((1f - smooth) * 255f).roundToInt() shl 24) or 0x00FFFFFF
    }
    val paint = Paint(Paint.DITHER_FLAG).apply {
        shader = RadialGradient(center.x, center.y, radius, colors, null, Shader.TileMode.CLAMP)
    }
    onDrawBehind {
        val alpha = opacity.value
        if (alpha > 0f && verticalScale > 0f) drawIntoCanvas {
            val canvas = it.nativeCanvas
            val saved = canvas.save()
            canvas.scale(1f, verticalScale, center.x, center.y)
            paint.alpha = (alpha * 255f).roundToInt()
            canvas.drawCircle(center.x, center.y, radius, paint)
            canvas.restoreToCount(saved)
        }
    }
}
