package dev.prologue.ui

import android.app.ActivityManager
import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.prologue.HolidayMotion
import dev.prologue.OperationsSnapshot
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun HolidayCanvas(
    snapshot: OperationsSnapshot,
    modifier: Modifier,
    opening: Boolean = false,
    animate: Boolean = false,
    openingTime: (() -> Float)? = null,
) {
    val scene = snapshot.campaign?.scene ?: return
    val layers = remember(scene, opening) { scene.layers.filter { it.opening == opening } }
    if (layers.isEmpty()) return
    val bitmaps = remember(snapshot.holidayImages) { snapshot.holidayImages.mapValues { it.value.asImageBitmap() } }
    val context = LocalContext.current
    val reduced = remember(context, animate, snapshot.revision) {
        TvMotion.compact ||
            (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true ||
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val duration = remember(layers) { layers.filter { it.motion != HolidayMotion.Static }.maxOfOrNull { it.delay + it.duration } ?: 0 }
    val time = remember(snapshot.revision, opening) { Animatable(0f) }
    LaunchedEffect(snapshot.revision, opening, animate, reduced, duration) {
        time.snapTo(0f)
        if (opening || !animate || reduced || duration == 0) return@LaunchedEffect
        while (true) {
            delay((scene.interval.first * 1000..scene.interval.last * 1000).random().toLong())
            time.animateTo((duration + 1).toFloat(), tween(duration + 1, easing = LinearEasing))
            time.snapTo(0f)
        }
    }
    Canvas(modifier) {
        val scale = if (opening) minOf(size.width / 960f, size.height / 540f) else size.width / 244f
        val originX = if (opening) (size.width - 960 * scale) / 2 else 0f
        val originY = if (opening) (size.height - 540 * scale) / 2 else 0f
        val openingProgress = openingTime?.invoke()
        val elapsed = when {
            reduced -> 0f
            openingProgress != null -> openingProgress * 1050f
            animate -> time.value
            else -> 0f
        }
        val visibility = if (openingProgress == null) 1f else
            motionPhase(openingProgress, 0f, .14f) * (1f - motionPhase(openingProgress, .32f, .91f))
        val fullBrand = !opening && scene.fullBrand
        clipRect(left = if (opening || fullBrand) 0f else 132f * scale) {
            for (layer in layers) {
                val phase = ((elapsed - layer.delay) / layer.duration).coerceIn(0f, 1f)
                val running = phase > 0f && phase < 1f
                val wave = if (running) sin(phase * PI).toFloat() else 0f
                val oscillation = if (running) sin(phase * 2 * PI).toFloat() else 0f
                val ratio = when (layer.motion) {
                    HolidayMotion.Burst -> if (running) .50f + 1.0f * phase else 1f
                    HolidayMotion.Crackle -> 1f + .22f * wave
                    else -> 1f
                }
                val alpha = when (layer.motion) {
                    HolidayMotion.Burst -> if (running) 1f - .60f * phase else .76f
                    HolidayMotion.Crackle -> if (running) .7f + .30f * wave else .83f
                    else -> 1f
                } * visibility * if (fullBrand) .38f else 1f
                val shift = if (layer.motion == HolidayMotion.Hop) -6 * abs(oscillation) * wave else 0f
                val angle = if (layer.motion == HolidayMotion.Sway) 8 * oscillation * wave
                    else if (layer.motion == HolidayMotion.Crackle) 7 * oscillation * wave else 0f
                val frame = if (layer.motion == HolidayMotion.Frames && running)
                    (phase * layer.images.size).toInt().coerceAtMost(layer.images.lastIndex) else 0
                val bitmap = bitmaps[layer.images[frame]] ?: continue
                val width = layer.width * scale * ratio
                val height = layer.height * scale * ratio
                val x = originX + (layer.x + layer.width / 2f) * scale
                val y = originY + (layer.y + layer.height / 2f + shift) * scale
                rotate(angle, Offset(x, if (layer.motion == HolidayMotion.Sway) y - height / 2 else y)) {
                    drawImage(bitmap, dstOffset = IntOffset((x - width / 2).roundToInt(), (y - height / 2).roundToInt()),
                        dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)), alpha = alpha)
                }
            }
        }
    }
}
