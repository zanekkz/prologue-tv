package dev.prologue.v2.ui

import android.view.ViewGroup
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.common.util.UnstableApi
import dev.prologue.v2.playback.SubtitleStyle
import kotlin.math.roundToInt

internal data class PlayerSubtitleInsets(val bottom: Dp = 0.dp, val end: Dp = 0.dp)

/** This host stays at the same composition location throughout a playback session. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlaybackVideo(
    player: Player?,
    modifier: Modifier,
    subtitleStyle: SubtitleStyle = SubtitleStyle(),
    subtitleInsets: PlayerSubtitleInsets = PlayerSubtitleInsets(),
    onSurface: (android.view.SurfaceView?) -> Unit = {},
) {
    val latestStyle = rememberUpdatedState(subtitleStyle)
    val latestInsets = rememberUpdatedState(subtitleInsets)
    AndroidView(
        factory = { context ->
            PlayerView(context).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                subtitleView?.addOnLayoutChangeListener { subtitles, _, _, _, _, _, _, _, _ ->
                    subtitles.placeSubtitles(width, latestStyle.value, latestInsets.value)
                }
            }
        },
        update = { view ->
            if (view.player !== player) view.player = player
            view.subtitleView?.apply {
                setApplyEmbeddedStyles(false)
                setFractionalTextSize(when (subtitleStyle.size) { 0 -> .043f; 2 -> .070f; else -> .055f })
                placeSubtitles(view.width, subtitleStyle, subtitleInsets)
                val textColor = when (subtitleStyle.color) {
                    1 -> android.graphics.Color.rgb(255, 237, 167)
                    2 -> android.graphics.Color.rgb(190, 234, 255)
                    else -> android.graphics.Color.WHITE
                }
                setStyle(CaptionStyleCompat(textColor,
                    if (subtitleStyle.background) 0xAA000000.toInt() else android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                    android.graphics.Color.BLACK, null))
            }
            onSurface(view.videoSurfaceView as? android.view.SurfaceView)
        },
        onRelease = { view -> view.player = null; onSurface(null) },
        modifier = modifier.background(Color.Black),
    )
}

/** Keep cues above the HUD and inside the part of the picture left open by a drawer. */
private fun View.placeSubtitles(hostWidth: Int, style: SubtitleStyle, insets: PlayerSubtitleInsets) {
    val density = resources.displayMetrics.density
    val sideLetterbox = ((hostWidth - width) / 2).coerceAtLeast(0)
    val end = ((insets.end.value * density).roundToInt() - sideLetterbox)
        .coerceIn(0, (width * .45f).roundToInt())
    if (paddingEnd != end) setPaddingRelative(paddingStart, paddingTop, end, paddingBottom)
    val bottom = (insets.bottom.value * density).coerceAtMost(height * .24f)
    translationY = -maxOf(height * subtitleLift(style), bottom)
}

private fun subtitleLift(style: SubtitleStyle) =
    when (style.position) { 1 -> .07f; 2 -> .15f; else -> 0f }

/** Capture only the decoded video surface, with no controls or application UI. */
internal fun capturePlaybackFrame(surface: android.view.SurfaceView?, done: (android.graphics.Bitmap?) -> Unit) {
    if (android.os.Build.VERSION.SDK_INT < 24 || surface == null ||
        !surface.holder.surface.isValid || surface.width < 16 || surface.height < 16) {
        done(null)
        return
    }
    val scale = minOf(1f, 480f / surface.width, 270f / surface.height)
    val frame = try {
        android.graphics.Bitmap.createBitmap(
            (surface.width * scale).toInt().coerceAtLeast(16),
            (surface.height * scale).toInt().coerceAtLeast(16),
            android.graphics.Bitmap.Config.ARGB_8888,
        )
    } catch (_: OutOfMemoryError) {
        done(null)
        return
    }
    try {
        android.view.PixelCopy.request(surface, frame, { result ->
            if (result == android.view.PixelCopy.SUCCESS) done(frame)
            else {
                frame.recycle()
                done(null)
            }
        }, android.os.Handler(android.os.Looper.getMainLooper()))
    } catch (_: IllegalArgumentException) {
        frame.recycle()
        done(null)
    }
}
