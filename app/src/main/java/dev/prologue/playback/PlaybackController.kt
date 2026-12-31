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
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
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

    private var currentManifest = java.util.concurrent.atomic.AtomicBoolean()
    val manifestReceived get() = currentManifest.get()

    fun open(
        address: PlaybackAddress,
        position: Long = 0,
        preferHls: Boolean = false,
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
        // Spider URLs often omit the extension. Inspect bytes already read by the player.
        val hls = java.util.concurrent.atomic.AtomicBoolean().also { currentManifest = it }
        var retried = false
        val localPlaylist = mediaOrigin?.host() == "127.0.0.1" && mediaOrigin.encodedPath() == "/proxy" &&
            mediaOrigin.queryParameter("do") != null
        val firstAsHls = localPlaylist || (preferHls && mediaOrigin != null &&
            !mediaOrigin.encodedPath().lowercase().endsWith(".mp4") &&
            androidx.media3.common.util.Util.inferContentType(android.net.Uri.parse(address.url)) == androidx.media3.common.C.CONTENT_TYPE_OTHER)
        val http = DefaultHttpDataSource.Factory().apply {
            if (localPlaylist) setReadTimeoutMs(15_000)
        }
        val detecting = DataSource.Factory {
            val upstream = http.createDataSource()
            object : DataSource by upstream {
                private val prefix = ByteArray(7)
                private var count = prefix.size
                override fun open(dataSpec: DataSpec): Long {
                    count = if (dataSpec.position == 0L && dataSpec.uri.toString() == address.url) 0 else prefix.size
                    return try {
                        upstream.open(dataSpec)
                    } catch (failure: androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                        if (BuildConfig.DEBUG) {
                            val initial = dataSpec.uri.toString() == address.url
                            val local = dataSpec.uri.host == "127.0.0.1"
                            Log.w("PrologueBridge", "http=${failure.responseCode} initial=$initial local=$local manifest=${hls.get()}")
                        }
                        throw failure
                    }
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    val n = upstream.read(buffer, offset, length)
                    if (n > 0 && count < prefix.size) {
                        val copied = minOf(n, prefix.size - count)
                        buffer.copyInto(prefix, count, offset, offset + copied)
                        count += copied
                        if (count == prefix.size) {
                            val header = String(prefix, Charsets.US_ASCII)
                            if (header == "#EXTM3U") hls.set(true)
                            if (BuildConfig.DEBUG) Log.i("PrologueBridge",
                                "manifest=${hls.get()} markup=${header.trimStart().startsWith("<")} json=${header.trimStart().startsWith("{")}")
                        }
                    }
                    return n
                }
            }
        }
        val dataSource = ResolvingDataSource.Factory(detecting) { request ->
            val headers = subtitleRequests[request.uri.toString()] ?: address.headers
            request.withRequestHeaders(headers + request.httpRequestHeaders)
        }
        val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val constrained = memory.isLowRamDevice || android.os.Build.VERSION.SDK_INT < 23 ||
            !android.os.Process.is64Bit()
        val buffers = DefaultLoadControl.Builder().setBufferDurationsMs(
            if (constrained) 20_000 else DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            if (constrained) 35_000 else DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
            850, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        )
        // Bound compressed samples on 32-bit TVs without changing decoder or stream quality.
        if (constrained) buffers.setTargetBufferBytes((memory.memoryClass / 4).coerceIn(24, 64) * 1024 * 1024)
        // A rejected URL will not improve by repeatedly fetching it before the first frame.
        val startedVideo = java.util.concurrent.atomic.AtomicBoolean()
        val loadPolicy = object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
            override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                val response = info.exception as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                if (skipStartupRetry(startedVideo.get(), response?.responseCode)) {
                    return androidx.media3.common.C.TIME_UNSET
                }
                return super.getRetryDelayMsFor(info)
            }
        }
        val renderers = SubtitleRenderers(context, preferences)
        val next = ExoPlayer.Builder(context, renderers)
            .setLoadControl(buffers.build())
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource).setLoadErrorHandlingPolicy(loadPolicy)).build()
        player = next
        next.trackSelectionParameters = next.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, preferences.textDisabled)
            .setPreferredTextLanguage(preferences.textLanguage)
            .setPreferredAudioLanguage(preferences.audioLanguage).build()
        if (address.unsupportedSubtitles > 0) onSubtitleNotice("部分外挂字幕格式不支持")
        next.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime, decoderName: String,
                initializedTimestampMs: Long, initializationDurationMs: Long,
            ) {
                Log.i("PrologueAudio", "decoder=$decoderName initMs=$initializationDurationMs")
            }
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime, decoderName: String,
                initializedTimestampMs: Long, initializationDurationMs: Long,
            ) {
                Log.i("PrologueVideoFormat", "decoder=$decoderName initMs=$initializationDurationMs")
            }
            override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
                Log.w("PrologueVideoFormat", "codecError=${videoCodecError.javaClass.simpleName}")
            }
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
            override fun onTracksChanged(tracks: Tracks) {
                if (player !== next || preferences.textDisabled) return
                val params = next.trackSelectionParameters
                if (params.overrides.values.any { it.type == C.TRACK_TYPE_TEXT }) return
                val language = preferences.textLanguage
                if (!language.isNullOrBlank() && language != "und" && !chineseTrack(language, null)) return
                val candidates = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { group ->
                    (0 until group.length).mapNotNull { i ->
                        val f = group.getTrackFormat(i)
                        if (!group.isTrackSupported(i) || f.selectionFlags and C.SELECTION_FLAG_FORCED != 0 ||
                            !chineseTrack(f.language, f.label) || bilingualLabel(f.label)) null
                        else group to i
                    }
                }
                val (group, index) = candidates.minByOrNull { (g, i) ->
                    val f = g.getTrackFormat(i)
                    when {
                        !language.isNullOrBlank() && language == f.language -> 0
                        f.label?.contains("简") == true || f.language == "zh-Hans" -> 1
                        else -> 2
                    }
                } ?: return
                if (!group.isTrackSelected(index)) next.trackSelectionParameters = params.buildUpon()
                    .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
            }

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
                    startedVideo.set(true)
                    rendered = true
                    onFirstFrame(SystemClock.elapsedRealtime() - started)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player !== next) return
                val current = next.currentMediaItem
                // Try the other extractor only when the actual prefix contradicts our initial choice.
                val retryFormat = if (firstAsHls) !hls.get() && error.errorCode in PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED..PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
                    else hls.get() && error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                if (!rendered && !retried && current != null && retryFormat) {
                    retried = true
                    next.setMediaItem(current.buildUpon()
                        .setMimeType(if (firstAsHls) null else androidx.media3.common.MimeTypes.APPLICATION_M3U8).build(), position)
                    next.prepare()
                    return
                }
                onError(error)
            }
        })
        try {
            attach(next)
            val item = MediaItem.Builder().setUri(address.url)
                .apply { if (firstAsHls) setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8) }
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
