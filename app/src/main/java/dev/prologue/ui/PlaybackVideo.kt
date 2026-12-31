package dev.prologue.ui

import android.view.ViewGroup
import android.view.View
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.ui.SubtitleView
import androidx.compose.runtime.remember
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
import dev.prologue.playback.SubtitleStyle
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
    val captions = remember { CaptionOutput() }
    val latestStyle = rememberUpdatedState(subtitleStyle)
    val latestInsets = rememberUpdatedState(subtitleInsets)
    AndroidView(
        factory = { context ->
            PlayerView(context).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                // Keep the same video bounds, but let only our cue listener draw subtitles.
                subtitleView?.let { original ->
                    original.visibility = View.GONE
                    val output = SubtitleView(context)
                    (original.parent as ViewGroup).addView(output, original.layoutParams)
                    captions.view = output
                }
                captions.view?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    val subtitles = captions.view ?: return@addOnLayoutChangeListener
                    subtitles.placeSubtitles(width, latestStyle.value, latestInsets.value)
                }
            }
        },
        update = { view ->
            if (view.player !== player) view.player = player
            captions.bind(player, subtitleStyle.position)
            captions.view?.apply {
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
        onRelease = { view -> captions.bind(null, 0); captions.view = null; view.player = null; onSurface(null) },
        modifier = modifier.background(Color.Black),
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
private class CaptionOutput : Player.Listener {
    var view: SubtitleView? = null
    private var bound: Player? = null
    private var position = -1
    private val reported = mutableSetOf<String>()
    private val latinWords = Regex("[A-Za-z]{2,}")

    fun bind(player: Player?, mode: Int) {
        if (player === bound && position == mode) return
        if (player !== bound) {
            bound?.removeListener(this)
            reported.clear()
            bound = player
            player?.addListener(this)
        }
        position = mode
        render(player?.currentCues?.cues.orEmpty())
    }

    override fun onCues(cueGroup: CueGroup) = render(cueGroup.cues)

    private fun render(cues: List<Cue>) {
        // Diagnose mixed subtitles without persisting dialogue or modifying the author's text.
        if (dev.prologue.BuildConfig.DEBUG && cues.any { it.text != null }) {
            val chinese = cues.any { cue -> cue.text?.any { it in '一'..'龥' } == true }
            val english = cues.any { cue -> cue.text?.let { latinWords.findAll(it).take(4).count() >= 4 } == true }
            if (english) {
                val selected = bound?.currentTracks?.groups.orEmpty().filter {
                    it.type == androidx.media3.common.C.TRACK_TYPE_TEXT && it.isSelected
                }
                val zh = selected.any { group -> (0 until group.length).any { index ->
                    val f = group.getTrackFormat(index)
                    group.isTrackSelected(index) && dev.prologue.playback.chineseTrack(f.language, f.label)
                } }
                val diagnostic = "selectedGroups=${selected.size} chineseTrack=$zh chineseInCue=$chinese latinWords=true"
                if (reported.add(diagnostic)) android.util.Log.d("PrologueCaptions", diagnostic)
            }
        }
        // Preserve authored layouts for simultaneous lines, signs, vertical text
        // and bitmap tracks. Only normalize a single horizontal dialogue cue.
        val cue = cues.singleOrNull()
        val text = cue?.text
        if (position == 3 || cue == null || text == null || cue.verticalType != Cue.TYPE_UNSET ||
            text.any { it in "♪♫♬♩" }) {
            view?.setCues(cues)
            return
        }
        view?.setCues(listOf(cue.buildUpon()
            .setLine(Cue.DIMEN_UNSET, Cue.LINE_TYPE_FRACTION)
            .setLineAnchor(Cue.TYPE_UNSET)
            .setPosition(.5f).setPositionAnchor(Cue.ANCHOR_TYPE_MIDDLE)
            .setTextAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
            .setSize(Cue.DIMEN_UNSET).build()))
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private fun SubtitleView.placeSubtitles(hostWidth: Int, style: SubtitleStyle, insets: PlayerSubtitleInsets) {
    val density = resources.displayMetrics.density
    val sideLetterbox = ((hostWidth - width) / 2).coerceAtLeast(0)
    val end = ((insets.end.value * density).roundToInt() - sideLetterbox)
        .coerceIn(0, (width * .45f).roundToInt())
    if (paddingEnd != end) setPaddingRelative(paddingStart, paddingTop, end, paddingBottom)
    val controls = (insets.bottom.value * density / height.coerceAtLeast(1)).coerceAtMost(.24f)
    val bottom = when (style.position) { 1 -> .15f; 2 -> .23f; else -> .08f }
    setBottomPaddingFraction(maxOf(bottom, .08f + controls))
}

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
