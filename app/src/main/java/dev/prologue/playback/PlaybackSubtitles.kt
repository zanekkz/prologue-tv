package dev.prologue.playback

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

data class ExternalSubtitle(
    val url: String, val mime: String, val label: String, val language: String?,
    val headers: Map<String, String> = emptyMap(),
)

internal data class SourceSubtitles(val tracks: List<ExternalSubtitle>, val rejected: Int)

internal fun readSourceSubtitles(result: JSONObject): SourceSubtitles {
    val tracks = mutableListOf<ExternalSubtitle>()
    var rejected = 0
    fun add(value: Any?) {
        when (value) {
            null, JSONObject.NULL -> Unit
            is JSONArray -> for (index in 0 until value.length()) add(value.opt(index))
            is String -> {
                val raw = value.trim()
                if (raw.isEmpty()) return
                if (raw.startsWith("[") || raw.startsWith("{")) {
                    val parsed = runCatching { org.json.JSONTokener(raw).nextValue() }.getOrNull()
                    if (parsed != null) add(parsed) else rejected++
                } else add(JSONObject().put("url", raw))
            }
            is JSONObject -> {
                val url = listOf("url", "src", "file").firstNotNullOfOrNull {
                    value.optString(it).takeIf(String::isNotBlank)
                }
                val address = url?.let(HttpUrl::parse)
                val format = value.optString("format").ifBlank {
                    value.optString("mimeType").ifBlank { value.optString("mime") }.ifBlank {
                        value.optString("type").takeUnless { it in setOf("subtitle", "subtitles", "captions") }.orEmpty()
                    }
                }.ifBlank { address?.encodedPath()?.substringAfterLast('.', "").orEmpty() }.lowercase(java.util.Locale.ROOT)
                val mime = when (format) {
                    "srt", "application/x-subrip" -> MimeTypes.APPLICATION_SUBRIP
                    "ass", "ssa", "text/x-ssa", "text/x-ass" -> MimeTypes.TEXT_SSA
                    "vtt", "webvtt", "text/vtt" -> MimeTypes.TEXT_VTT
                    else -> null
                }
                if (address == null || mime == null) rejected++
                else {
                    val language = value.optString("language").ifBlank { value.optString("lang") }.takeIf(String::isNotBlank)
                    val label = value.optString("label").ifBlank { value.optString("name") }
                        .ifBlank { language ?: "外挂字幕 ${tracks.size + 1}" }
                    val headers = runCatching {
                        dev.prologue.playbackHeaders(value.opt("header") ?: value.opt("headers"))
                    }.getOrElse { emptyMap() }
                    tracks += ExternalSubtitle(address.toString(), mime, label, language, headers)
                }
            }
            else -> rejected++
        }
    }
    for (key in listOf("subtitles", "subtitle", "subs", "subt")) add(result.opt(key))
    return SourceSubtitles(tracks.distinctBy { it.url }, rejected)
}

internal data class SubtitleStyle(
    val size: Int = 1,
    val color: Int = 0,
    val background: Boolean = true,
    val position: Int = 0,
    val offsetMs: Int = 0,
)

internal class PlaybackPreferences(context: Context) {
    private val store = context.getSharedPreferences("playback_tracks", Context.MODE_PRIVATE)
    var autoPreview by mutableStateOf(store.getBoolean("autoPreview", true))
        private set

    fun setAutomaticPreview(enabled: Boolean) {
        autoPreview = enabled
        store.edit().putBoolean("autoPreview", enabled).apply()
    }

    var style by mutableStateOf(SubtitleStyle(
        store.getInt("size", 1).coerceIn(0, 2), store.getInt("color", 0).coerceIn(0, 2),
        store.getBoolean("background", true), store.getInt("position", 0).coerceIn(0, 3),
        store.getInt("offsetMs", 0).coerceIn(-10_000, 10_000),
    ))
        private set
    var textDisabled by mutableStateOf(store.getBoolean("textDisabled", false))
        private set
    var textLanguage by mutableStateOf(store.getString("textLanguage", null))
        private set
    var audioLanguage by mutableStateOf(store.getString("audioLanguage", null))
        private set
    @Volatile var offsetUs = style.offsetMs * 1000L
        private set

    fun updateStyle(value: SubtitleStyle) {
        style = value
        offsetUs = value.offsetMs * 1000L
        store.edit().putInt("size", value.size).putInt("color", value.color)
            .putBoolean("background", value.background).putInt("position", value.position)
            .putInt("offsetMs", value.offsetMs).apply()
    }

    fun rememberText(disabled: Boolean, language: String?) {
        store.edit().putBoolean("textDisabled", disabled).putString("textLanguage", language).apply()
        textDisabled = disabled
        textLanguage = language
    }

    fun rememberAudio(language: String?) {
        store.edit().putString("audioLanguage", language).apply()
        audioLanguage = language
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class SubtitleRenderers(context: Context, private val preferences: PlaybackPreferences) :
    DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
        // Append the audio extension after platform renderers to preserve native playback.
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)
    }
    override fun buildTextRenderers(
        context: Context, output: TextOutput, looper: Looper, extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        val text = TextRenderer(output, looper)
        out.add(object : Renderer by text {
            override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
                text.render(positionUs - preferences.offsetUs, elapsedRealtimeUs)
            }
        })
    }
}

internal fun ExternalSubtitle.configuration(): MediaItem.SubtitleConfiguration =
    MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(url)).setMimeType(mime)
        .setLanguage(language).setLabel(label).build()
