package dev.prologue.playback

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import okhttp3.HttpUrl
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.PlaybackStatsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dev.prologue.PlaybackAddress
import dev.prologue.BuildConfig

/** Main-thread owner of one Media3 player and its preparation lifecycle. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackController(private val context: Context) {
    internal val preferences = PlaybackPreferences(context)
    var player: ExoPlayer? = null
        private set

    fun open(
        address: PlaybackAddress,
        position: Long = 0,
        onReady: (Long) -> Unit = {},
        onFirstFrame: (Long) -> Unit = {},
        onError: (PlaybackException) -> Unit = {},
        attach: (ExoPlayer) -> Unit = {},
        onEnded: () -> Unit = {},
        onSubtitleNotice: (String) -> Unit = {},
        onQuality: ((Long, Long, Int) -> Unit)? = null,
    ): ExoPlayer {
        stop()
        val started = SystemClock.elapsedRealtime()
        val mediaOrigin = HttpUrl.parse(address.url)
        val subtitleRequests = address.subtitles.associate { subtitle ->
            val url = checkNotNull(HttpUrl.parse(subtitle.url))
            val sameOrigin = mediaOrigin != null && mediaOrigin.scheme() == url.scheme() &&
                mediaOrigin.host() == url.host() && mediaOrigin.port() == url.port()
            url.toString() to ((if (sameOrigin) address.headers else emptyMap()) + subtitle.headers)
        }
        val dataSource = ResolvingDataSource.Factory(DefaultHttpDataSource.Factory()) { request ->
            val headers = subtitleRequests[request.uri.toString()] ?: address.headers
            request.withRequestHeaders(headers + request.httpRequestHeaders)
        }
        val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val constrained = memory.isLowRamDevice || android.os.Build.VERSION.SDK_INT < 23 ||
            !android.os.Process.is64Bit()
        val buffers = DefaultLoadControl.Builder().setBufferDurationsMs(
            if (constrained) 20_000 else DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            if (constrained) 35_000 else DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
            1_200, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        )
        // Bound compressed samples on 32-bit TVs without changing decoder or stream quality.
        if (constrained) buffers.setTargetBufferBytes((memory.memoryClass / 4).coerceIn(24, 64) * 1024 * 1024)
        val next = ExoPlayer.Builder(context, SubtitleRenderers(context, preferences))
            .setLoadControl(buffers.build())
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource)).build()
        player = next
        next.trackSelectionParameters = next.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, preferences.textDisabled)
            .setPreferredTextLanguage(preferences.textLanguage)
            .setPreferredAudioLanguage(preferences.audioLanguage).build()
        if (address.unsupportedSubtitles > 0) onSubtitleNotice("部分外挂字幕格式不支持")
        next.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?,
            ) {
                val displayHdr = if (Build.VERSION.SDK_INT >= 24) {
                    val displays = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                    displays.getDisplay(Display.DEFAULT_DISPLAY)?.hdrCapabilities
                        ?.supportedHdrTypes?.joinToString(prefix = "[", postfix = "]")
                } else null
                val color = format.colorInfo
                Log.i("PrologueVideoFormat", "mime=${format.sampleMimeType} codecs=${format.codecs} " +
                    "size=${format.width}x${format.height} transfer=${color?.colorTransfer} " +
                    "space=${color?.colorSpace} range=${color?.colorRange} displayHdr=$displayHdr")
            }
        })
        if (subtitleRequests.isNotEmpty()) next.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            private val notified = mutableSetOf<String>()

            override fun onLoadError(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
                error: java.io.IOException, wasCanceled: Boolean,
            ) {
                val url = loadEventInfo.dataSpec.uri.toString()
                if (player === next && url in subtitleRequests && notified.add(url)) {
                    onSubtitleNotice("外挂字幕读取失败，可切换其他轨道")
                }
            }
        })
        if (onQuality != null) next.addAnalyticsListener(PlaybackStatsListener(false) { _, stats ->
            onQuality(stats.totalPlayTimeMs, stats.totalRebufferTimeMs, stats.totalRebufferCount)
        })
        next.addListener(object : Player.Listener {
            private var ready = false
            private var rendered = false

            override fun onPlaybackStateChanged(state: Int) {
                if (player === next && state == Player.STATE_ENDED) onEnded()
                if (player === next && state == Player.STATE_READY && !ready) {
                    ready = true
                    onReady(SystemClock.elapsedRealtime() - started)
                }
            }

            override fun onRenderedFirstFrame() {
                if (player === next && !rendered) {
                    rendered = true
                    onFirstFrame(SystemClock.elapsedRealtime() - started)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player === next) onError(error)
            }
        })
        try {
            attach(next)
            val item = MediaItem.Builder().setUri(address.url)
                .setSubtitleConfigurations(address.subtitles.map(ExternalSubtitle::configuration)).build()
            if (position > 0) next.setMediaItem(item, position) else next.setMediaItem(item)
            next.prepare()
            next.playWhenReady = true
            return next
        } catch (error: Throwable) {
            stop()
            throw error
        }
    }

    fun pause() { player?.pause() }

    fun tracePresentation(presentation: String) {
        if (!BuildConfig.DEBUG) return
        player?.let {
            Log.d("ProloguePlayback", "$presentation player=${System.identityHashCode(it)} " +
                "position=${it.currentPosition} volume=${it.volume} playWhenReady=${it.playWhenReady}")
        }
    }

    fun stop() {
        val previous = player
        tracePresentation("release")
        player = null
        previous?.release()
    }
}
