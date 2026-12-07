package dev.prologue.v2

import com.github.catvod.net.SourceRequest
import okhttp3.HttpUrl
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class PlaybackAddress(
    val url: String,
    val headers: Map<String, String>,
    val subtitles: List<dev.prologue.v2.playback.ExternalSubtitle> = emptyList(),
    val unsupportedSubtitles: Int = 0,
)

internal fun playbackHeaders(value: Any?): Map<String, String> {
    val json = when (value) {
        is JSONObject -> value
        is String -> if (value.isBlank()) JSONObject() else JSONObject(value)
        else -> JSONObject()
    }
    return json.keys().asSequence().associateWith { json.getString(it) }
}

/** Replays the public HHJX page's bootstrap and parse request on demand. */
internal object PlaybackResolver {
    private val http = OkHttpClient.Builder()
        // A connected parser can take longer to produce its first bytes.
        // The caller still enforces a deadline across bootstrap, parsing and fallback.
        .followRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS).build()
    private val bootstrap = Regex("""window\.__HHJX_BOOTSTRAP__\s*=\s*(\{[^\r\n]+?\});""")
    private val jsonType = MediaType.parse("application/json; charset=utf-8")

    fun resolve(result: JSONObject): PlaybackAddress {
        val url = result.getString("url")
        val headers = playbackHeaders(result.opt("header"))
        val subtitles = dev.prologue.v2.playback.readSourceSubtitles(result)
        if (result.optInt("parse", 0) == 0 && result.optInt("jx", 0) == 0) {
            require(HttpUrl.parse(url) != null) { "需要插件代理或非 HTTP 协议" }
            return PlaybackAddress(url, headers, subtitles.tracks, subtitles.rejected)
        }

        val page = HttpUrl.parse(url)
        require(page != null && page.isHttps && page.host() == "hhjx.hhplayer.com" &&
            page.port() == 443 && page.encodedPath() == "/" && result.optInt("jx", 0) == 0
        ) { "该播放页需要其他解析方式" }
        val pageRequest = Request.Builder().url(page)
        headers.forEach { (name, value) -> pageRequest.header(name, value) }
        val html = fetch(pageRequest.build(), "解析页面")
        val config = bootstrap.find(html)?.groupValues?.get(1)?.let(::JSONObject)
            ?: error("解析页未返回 HHJX 播放参数")
        check(!config.has("error")) { "HHJX 拒绝了播放页参数" }

        val origin = "https://hhjx.hhplayer.com"
        val userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
        fun parse(fallback: Boolean): JSONObject {
            val body = JSONObject().put("url", config.getString("url"))
                .put("t", config.getLong("t")).put("key", config.getString("key"))
                .put("client_fallback", fallback)
            if (config.optInt("act") == 99) body.put("act", 99)
            val request = Request.Builder().url("$origin/api/parse")
                .header("Origin", origin).header("Referer", page.toString())
                .post(RequestBody.create(jsonType, body.toString()))
            userAgent?.let { request.header("User-Agent", it) }
            val parsed = JSONObject(fetch(request.build(), "HHJX 解析接口"))
            check(parsed.optInt("code") == 200 && parsed.optString("url").isNotBlank()) {
                "HHJX 未返回媒体地址（code=${parsed.optInt("code")}）"
            }
            return parsed
        }

        var parsed = parse(false)
        if (parsed.optString("ext") == "youku") parsed = parse(true)
        val media = HttpUrl.parse(parsed.getString("url")) ?: error("HHJX 返回的地址不是 HTTP 媒体")
        val ext = parsed.optString("ext")
        val path = media.encodedPath()
        val hls = path.endsWith(".m3u8", true) || path.endsWith("/m3u8", true)
        check(ext.isEmpty()) { "HHJX 返回了未支持的播放方式" }
        check(hls || path.endsWith(".mp4", true)) { "HHJX 返回的地址不是可识别的 HLS 或 MP4" }
        val mediaHeaders = mutableMapOf("Referer" to "$origin/", "Origin" to origin)
        userAgent?.let { mediaHeaders["User-Agent"] = it }
        mediaHeaders.putAll(playbackHeaders(parsed.opt("header")))
        val parserSubtitles = dev.prologue.v2.playback.readSourceSubtitles(parsed)
        return PlaybackAddress(media.toString(), mediaHeaders, (subtitles.tracks + parserSubtitles.tracks).distinctBy { it.url },
            subtitles.rejected + parserSubtitles.rejected)
    }

    private fun fetch(request: Request, stage: String): String {
        val call = http.newCall(request)
        return SourceRequest.execute(call) {
            call.execute().use { response ->
                check(response.isSuccessful) { "$stage HTTP ${response.code()}" }
                response.body()?.string() ?: error("$stage 响应为空")
            }
        }
    }
}
