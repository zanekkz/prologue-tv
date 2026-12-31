package dev.prologue

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import com.github.catvod.crawler.Spider
import com.github.catvod.net.SourceRequest
import dalvik.system.DexClassLoader
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

internal class SourceLoginRequired(val account: CloudAccount?) : IllegalStateException("需要登录网盘")
internal class SourceProtocolFailure(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
internal class SourceCompatibilityFailure(cause: LinkageError) : IllegalStateException("Spider 搜索 ABI 不兼容", cause)
internal class SourceImportFailure(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
internal class SourceIntegrityFailure : IllegalStateException("Spider MD5 不匹配")

// Protocol extracted from ApiConfig/JarLoader/SourceViewModel; no TVBox application or UI.
class SourceAdapter(context: Context) {
    private data class CachedJar(val file: File, val fetchedAt: Long)

    private companion object {
        const val UNPINNED_JAR_TTL_MS = 5 * 60_000L
        val transport = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS).build()
        val jars = LruCache<Pair<String, String>, CachedJar>(8)
        // Stations in the same subscription often share one plugin file. Avoid parallel downloads.
        val jarLocks = List(32) { Any() }
        // A JAR owns process-wide native libraries, login state and activity listeners.
        val loaders = java.util.concurrent.ConcurrentHashMap<String, DexClassLoader>()
        val loaderLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        val bridges = mutableMapOf<DexClassLoader, SpiderProxy>()
    }

    private val context = context.applicationContext
    // Share connections across station lookups. Closing a station cancels only its own calls.
    private val http = transport.newBuilder().dispatcher(okhttp3.Dispatcher()).build()
    private val managedHttp = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    val metrics = java.util.concurrent.ConcurrentHashMap<String, Long>()
    var sites = listOf<JSONObject>(); private set
    private var config = JSONObject()
    private var configText = ""
    private var base = ""
    private var managedIdentity: String? = null
    internal var subscriptionUrl = ""
        private set
    private var stableSiteIds = emptyMap<String, String>()
    private var spider: Spider? = null
    private var sourceLoader: DexClassLoader? = null
    private var site = JSONObject()
    internal fun officialSourceRevoked() = OfficialSourceLease.revoked(subscriptionUrl, base, managedIdentity)
    internal fun requireOfficialLease() = OfficialSourceLease.requireAllowed(subscriptionUrl, base, managedIdentity)
    fun <T> timed(name: String, block: () -> T): T {
        if (name != "config_parse" && name != "config_load") requireOfficialLease()
        SourceRequest.checkActive()
        val start = SystemClock.elapsedRealtime()
        try {
            return block()
        } finally {
            val elapsed = SystemClock.elapsedRealtime() - start
            metrics[name] = elapsed
            Log.i("PrologueTiming", "$name=${elapsed}ms")
        }
    }
    private fun fetch(url: String, timeoutSeconds: Long, plugin: Boolean = false): ByteArray {
        requireOfficialLease()
        val client = if (OfficialSourceLease.isOfficial(subscriptionUrl, managedIdentity)) managedHttp else http
        // Some plugin CDNs repeatedly reset HTTP/2 streams on older TVs.
        val transportClient = if (plugin) client.newBuilder()
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1)).build() else client
        val call = transportClient.newCall(Request.Builder().url(url).build())
        call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
        return SourceRequest.execute(call) {
            call.execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code()}" }
                response.body()!!.bytes()
            }
        }
    }
    private fun resolve(url: String) = if(base.isEmpty()) url else URI(base).resolve(url).toString()
    fun load(text: String, origin: String = "", identity: String? = null) = timed("config_parse") {
        metrics.clear()
        installConfig(JSONObject(text), text, origin, identity)
    }

    private fun installConfig(parsed: JSONObject, text: String, origin: String, identity: String?) {
        val array = parsed.getJSONArray("sites")
        val next = (0 until array.length()).map { array.getJSONObject(it) }
        require(next.isNotEmpty()) { "配置中无站点" }
        releaseSpider(); config = parsed; configText = text; base = origin; managedIdentity = identity; sites = next
        subscriptionUrl = ""
        stableSiteIds = emptyMap()
    }
    internal fun load(snapshot: dev.prologue.playback.SourceSnapshot, identity: String? =
        snapshot.id.takeIf { it.startsWith(ManagedSources.PREFIX) }) {
        OfficialSourceLease.requireAllowed(snapshot.subscription, snapshot.origin, snapshot.id)
        load(snapshot.config, snapshot.origin, identity)
        subscriptionUrl = snapshot.subscription
        stableSiteIds = snapshot.stableSiteIds
    }

    internal fun applySubscription(snapshot: dev.prologue.playback.SourceSnapshot) {
        check(subscriptionUrl == snapshot.subscription && base == snapshot.origin)
        val previousSelection = sites.indexOfFirst { it === site }
        val parsed = JSONObject(snapshot.config)
        val entries = parsed.getJSONArray("sites")
        val next = (0 until entries.length()).map(entries::getJSONObject)
        check(sites.indices.all { sites[it].optString("key") == next[it].optString("key") })
        if (previousSelection >= 0) site = next[previousSelection]
        config = parsed
        configText = snapshot.config
        sites = next
        stableSiteIds = snapshot.stableSiteIds
    }

    internal data class ImportSummary(val compatible: Int, val skipped: Int, val plugins: Int)

    internal fun sameConfiguration(other: SourceAdapter): Boolean =
        base == other.base && equivalentJson(config, other.config)

    internal fun sameSiteConfiguration(entry: JSONObject, other: SourceAdapter, incoming: JSONObject): Boolean =
        equivalentJson(entry, incoming) && (entry.optInt("type") != 3 ||
            entry.optString("jar").ifBlank { config.optString("spider") } ==
            incoming.optString("jar").ifBlank { other.config.optString("spider") })

    private fun equivalentJson(left: Any?, right: Any?): Boolean = when {
        left is JSONObject && right is JSONObject ->
            left.length() == right.length() && left.keys().asSequence().all { key ->
                right.has(key) && equivalentJson(left.opt(key), right.opt(key))
            }
        left is JSONArray && right is JSONArray ->
            left.length() == right.length() && (0 until left.length()).all {
                equivalentJson(left.opt(it), right.opt(it))
            }
        else -> left == right
    }

    internal fun importConfig(input: String): ImportSummary {
        val text = input.trim().removePrefix("\uFEFF")
        val url = okhttp3.HttpUrl.parse(text)
        val (body, origin) = if (url == null) {
            text to ""
        } else {
            try {
                readConfigUrl(url.toString(), timeoutSeconds = 10).let { checkNotNull(it.text) to it.origin }
            } catch (error: java.io.IOException) {
                SourceRequest.checkActive()
                throw SourceImportFailure(
                    if (error is java.io.InterruptedIOException) "配置请求超时或连接中断" else "配置网络请求失败",
                    error,
                )
            }
        }
        return importBody(body, origin, url?.toString().orEmpty())
    }

    internal fun importBody(body: String, origin: String, subscription: String): ImportSummary {
        OfficialSourceLease.requireAllowed(subscription, origin)
        val parsed = try {
            JSONObject(body.trim().removePrefix("\uFEFF"))
        } catch (error: org.json.JSONException) {
            throw SourceImportFailure("配置格式错误，需要有效的 JSON 对象", error)
        }
        val array = parsed.optJSONArray("sites") ?: if (!parsed.has("sites") && origin.isNotEmpty() &&
            (parsed.optJSONArray("class")?.optJSONObject(0)?.has("type_id") == true ||
                parsed.optJSONArray("list")?.optJSONObject(0)?.has("vod_id") == true)
        ) {
            val name = checkNotNull(okhttp3.HttpUrl.parse(origin)).host()
            JSONArray().put(JSONObject().put("key", "direct-json").put("name", name)
                .put("type", 1).put("api", origin))
        } else {
            throw SourceImportFailure("配置缺少 sites 站点列表，也未识别到影视 JSON API")
        }
        val accepted = JSONArray()
        val keys = mutableSetOf<String>()
        var plugins = 0
        var wellFormed = false
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val api = entry.optString("api").trim()
            val key = entry.optString("key").trim()
            if (key.isEmpty() || entry.optString("name").isBlank() || api.isEmpty()) continue
            wellFormed = true
            val supported = when (entry.optInt("type", -1)) {
                1 -> resolveImportUrl(api, origin) != null
                3 -> {
                    val jar = entry.optString("jar").ifBlank { parsed.optString("spider") }.split(";md5;")
                    api.matches(Regex("csp_[A-Za-z0-9_]+")) &&
                        resolveImportUrl(jar.first(), origin) != null &&
                        (jar.size == 1 || jar.size == 2 && jar[1].trim().matches(Regex("[0-9a-fA-F]{32}")))
                }
                else -> false
            }
            if (!supported || !keys.add(key)) continue
            if (entry.optInt("type") == 3) plugins++
            accepted.put(entry.put("key", key).put("api", api))
        }
        if (accepted.length() == 0) {
            throw SourceImportFailure(if (wellFormed) "配置中的接口或插件类型不兼容" else "配置中没有有效站点")
        }
        parsed.put("sites", accepted)
        timed("config_parse") {
            metrics.clear()
            installConfig(parsed, parsed.toString(), origin, null)
        }
        subscriptionUrl = subscription
        return ImportSummary(accepted.length(), array.length() - accepted.length(), plugins)
    }

    private fun resolveImportUrl(value: String, origin: String): okhttp3.HttpUrl? {
        if (value.isBlank()) return null
        return okhttp3.HttpUrl.parse(value) ?: okhttp3.HttpUrl.parse(origin)?.resolve(value)
    }

    internal data class ConfigResponse(val text: String?, val origin: String, val etag: String, val modified: String)

    internal fun readConfigUrl(
        url: String, timeoutSeconds: Long, etag: String = "", modified: String = "", httpsOnly: Boolean = false,
    ): ConfigResponse {
        val request = Request.Builder().url(url)
        if (etag.isNotEmpty()) request.header("If-None-Match", etag)
        if (modified.isNotEmpty()) request.header("If-Modified-Since", modified)
        val client = if (httpsOnly) http.newBuilder().followSslRedirects(false).build() else http
        val call = client.newCall(request.build())
        call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
        return SourceRequest.execute(call) {
            call.execute().use { response ->
                val origin = response.request().url().toString()
                val responseEtag = response.header("ETag").orEmpty()
                val responseModified = response.header("Last-Modified").orEmpty()
                if (response.code() == 304) return@use ConfigResponse(null, origin, etag, modified)
                if (!response.isSuccessful) throw SourceImportFailure("配置请求失败 · HTTP ${response.code()}")
                val body = requireNotNull(response.body())
                if (body.source().request(4L * 1024 * 1024 + 1)) throw SourceImportFailure("配置文件超过 4 MB")
                val bytes = body.bytes()
                ConfigResponse(decodeConfig(bytes), origin, responseEtag, responseModified)
            }
        }
    }

    private fun decodeConfig(bytes: ByteArray): String {
        if (bytes.size < 2 || bytes[0] != 0xff.toByte() || bytes[1] != 0xd8.toByte()) {
            return String(bytes, Charsets.UTF_8)
        }
        // Some public TVBox endpoints wrap a readable Base64 configuration after a JPEG.
        val envelopeLength = 12 // JPEG end marker, eight alphanumeric tag bytes, then "**".
        val end = (2..bytes.size - envelopeLength).firstOrNull { index ->
            bytes[index] == 0xff.toByte() && bytes[index + 1] == 0xd9.toByte() &&
                bytes[index + 10] == '*'.code.toByte() && bytes[index + 11] == '*'.code.toByte() &&
                (index + 2 until index + 10).all {
                    val char = bytes[it].toInt().toChar()
                    char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9'
                }
        } ?: throw SourceImportFailure("配置返回图片，未识别到 TVBox 配置段")
        val payloadStart = end + envelopeLength
        val payload = String(bytes, payloadStart, bytes.size - payloadStart, Charsets.US_ASCII).trim()
        if (payload.isEmpty() || payload.any { it !in 'A'..'Z' && it !in 'a'..'z' && it !in '0'..'9' && it !in "+/=" }) {
            throw SourceImportFailure("TVBox 图片配置编码无效")
        }
        return try {
            String(android.util.Base64.decode(payload, android.util.Base64.NO_WRAP), Charsets.UTF_8)
        } catch (error: IllegalArgumentException) {
            throw SourceImportFailure("TVBox 图片配置编码无效", error)
        }
    }

    fun loadUrl(url: String) = timed("config_load") {
        val response = readConfigUrl(url, timeoutSeconds = 20)
        load(checkNotNull(response.text), response.origin)
    }
    // Fetch only the shared artifact. Loading classes and initializing stations stays on demand.
    internal fun prepareStationPlugin(index: Int) {
        requireOfficialLease()
        val entry = sites[index]
        if (entry.optInt("type") != 3) return
        val jar = entry.optString("jar").ifBlank { config.optString("spider") }.split(";md5;")
        val checksum = jar.getOrNull(1)?.trim().orEmpty()
        if (!checksum.matches(Regex("[0-9a-fA-F]{32}"))) throw SourceIntegrityFailure()
        checkNotNull(spiderJar(resolve(jar.first()), checksum))
    }

    internal fun prepareSharedPlugin() {
        requireOfficialLease()
        val jar = config.optString("spider").split(";md5;")
        if (jar.first().isBlank() || sites.none { it.optInt("type") == 3 && it.optString("jar").isBlank() }) return
        spiderJar(resolve(jar.first()), jar.getOrNull(1)?.trim().orEmpty())
    }

    // The plugin Init callback may block on the network. Only serialize callers for
    // this artifact; other subscriptions must not wait on a process-wide monitor.
    private fun loaderFor(file: File): DexClassLoader {
        // Running a plugin's Init can display a system toast. Gate outside the
        // artifact lock so cancelled startup work cannot block other callers.
        OpeningPresentationGate.awaitPlugin { SourceRequest.checkActive() }
        loaders[file.path]?.let { return it }
        val lock = loaderLocks.getOrPut(file.path) { Any() }
        return synchronized(lock) {
            loaders[file.path]?.let { return@synchronized it }
            SourceRequest.checkActive()
            val loader = timed("plugin_dex") {
                DexClassLoader(file.path, context.codeCacheDir.path, null, context.classLoader)
            }
            timed("plugin_init") {
                val init = try { loader.loadClass("com.github.catvod.spider.Init") }
                    catch (_: ClassNotFoundException) { null }
                init?.getMethod("init", Context::class.java)?.invoke(null, context)
            }
            loaders[file.path] = loader
            loader
        }
    }

    // Only warm a previously played built-in artifact already verified on disk.
    // A cache miss, unpinned plugin or different configuration waits for an explicit open.
    internal fun warmResumePlugin(snapshot: dev.prologue.playback.SourceSnapshot) {
        if (presetOf(snapshot.subscription) == null) return
        load(snapshot)
        val entry = sites.getOrNull(snapshot.index) ?: return
        if (entry.optInt("type") != 3 || !entry.optString("api").startsWith("csp_")) return
        val jar = entry.optString("jar").ifBlank { config.optString("spider") }.split(";md5;")
        val checksum = jar.getOrNull(1)?.trim() ?: return
        if (!checksum.matches(Regex("[0-9a-fA-F]{32}"))) return
        val file = spiderJar(resolve(jar.first()), checksum, cacheOnly = true) ?: return
        loaderFor(file)
    }

    fun select(index: Int) = timed("spider_init") {
        releaseSpider(); metrics.keys.retainAll(setOf("config_parse", "config_load")); site = sites[index]
        if (site.optInt("type") == 3) {
            val api = site.getString("api")
            require(api.startsWith("csp_")) { "本轮仅支持 Java Spider，尚未移植 JS/Python" }
            val jar = site.optString("jar").ifBlank { config.optString("spider") }.split(";md5;")
            val file = timed("plugin_file") { checkNotNull(spiderJar(resolve(jar[0]), jar.getOrNull(1)?.trim().orEmpty())) }
            val loader = timed("plugin_load") { loaderFor(file) }
            SourceRequest.checkActive()
            // A plugin without a Proxy implementation may still provide direct media.
            try {
                synchronized(bridges) { bridges.getOrPut(loader) { SpiderProxy.open(loader) } }
            } catch (_: ReflectiveOperationException) {
            } catch (_: java.io.IOException) {
                Log.w("PrologueBridge", "Local proxy unavailable")
            }
            val candidate = (loader.loadClass("com.github.catvod.spider.${api.removePrefix("csp_")}").getDeclaredConstructor().newInstance() as Spider)
            spider = candidate
            sourceLoader = loader
            try { timed("plugin_station") { candidate.also { it.siteKey = site.getString("key"); it.net = com.github.catvod.net.Net(); it.init(context, site.optString("ext").let { ext -> if (ext.startsWith("./") || ext.startsWith("../")) resolve(ext) else ext }) } } } catch (error: Throwable) {
                try { releaseSpider() } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
                throw error
            }
        } else require(site.optInt("type") == 1) { "本轮支持 type 1 JSON / type 3 Java Spider" }
    }
    private fun spiderJar(url: String, checksum: String, cacheOnly: Boolean = false): File? {
        if (url.startsWith("http://oss4liview.moji.com/") && checksum.isNotEmpty()) {
            return spiderJar("https" + url.drop(4), checksum, cacheOnly)
        }
        val key = url to checksum.lowercase(java.util.Locale.ROOT)
        return synchronized(jarLocks[(key.hashCode() and Int.MAX_VALUE) % jarLocks.size]) {
            SourceRequest.checkActive()
            spiderJarLocked(url, checksum, key, cacheOnly)
        }
    }

    private fun spiderJarLocked(url: String, checksum: String, key: Pair<String, String>, cacheOnly: Boolean): File? {
        jars.get(key)?.takeIf { cached ->
            cached.file.isFile &&
                (checksum.isNotEmpty() || SystemClock.elapsedRealtime() - cached.fetchedAt < UNPINNED_JAR_TTL_MS)
        }?.let { return it.file }

        val index = context.getSharedPreferences("plugin_cache", Context.MODE_PRIVATE)
        val pinned = checksum.matches(Regex("[0-9a-fA-F]{32}"))
        val cacheKey = if (pinned) java.security.MessageDigest.getInstance("SHA-256")
            .digest((url + ";" + key.second).toByteArray()).joinToString("") { "%02x".format(it) } else null
        // Android clears codeCacheDir on package upgrades. Keep verified downloads
        // in private, evictable cache and leave optimized dex output in codeCacheDir.
        val directory = if (pinned) File(context.cacheDir, "source-plugins").apply {
            check(isDirectory || mkdirs() || isDirectory)
        } else context.codeCacheDir
        val stored = cacheKey?.let { index.getString(it, null) }
        if (stored != null && stored.matches(Regex("[0-9a-f]{64}"))) {
            val cached = File(directory, "source-$stored.jar")
            val digest = if (cached.isFile) try {
                java.security.MessageDigest.getInstance("SHA-256").digest(cached.readBytes())
                    .joinToString("") { "%02x".format(it) }
            } catch (_: java.io.IOException) { null } else null
            if (digest == stored) {
                jars.put(key, CachedJar(cached, SystemClock.elapsedRealtime()))
                return cached
            }
        }
        if (cacheOnly) return null
        val bytes = fetch(url, timeoutSeconds = 20, plugin = true)
        if (checksum.isNotEmpty()) {
            val actual = java.security.MessageDigest.getInstance("MD5").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            if (!actual.equals(checksum, true)) throw SourceIntegrityFailure()
        }
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        val file = File(directory, "source-$digest.jar")
        synchronized(loaders) {
            if (!loaders.containsKey(file.path)) {
                val pending = File.createTempFile("source-", ".tmp", directory)
                try {
                    pending.writeBytes(bytes)
                    check(pending.setReadOnly() && pending.renameTo(file))
                } finally {
                    pending.delete()
                }
            }
            if (cacheKey != null) index.edit().putString(cacheKey, digest).apply()
            jars.put(key, CachedJar(file, SystemClock.elapsedRealtime()))
        }
        return file
    }

    private fun api(params: String): JSONObject {
        val url=site.getString("api")
        if (url.startsWith("asset:")) {
            val response = JSONObject(context.assets.open(url.removePrefix("asset:")).bufferedReader().use { it.readText() })
            val query = okhttp3.HttpUrl.parse("https://localhost/?$params") ?: return response
            val id = query.queryParameter("ids")
            val keyword = query.queryParameter("wd")?.let(::matchTitleKey).orEmpty()
            val category = query.queryParameter("t")
            val page = query.queryParameter("pg")?.toIntOrNull() ?: 1
            if (id == null && keyword.isEmpty() && category == null && page == 1) return response
            val matches = objects(response).filter { film ->
                val aliases = film.optJSONArray("vod_aliases")
                val titles = listOf(film.optString("vod_name")) +
                    (0 until (aliases?.length() ?: 0)).map { aliases!!.optString(it) }
                page == 1 && (id == null || film.optString("vod_id") == id) &&
                    (category == null || film.optString("type_id") == category) &&
                    (keyword.isEmpty() || titles.any { keyword in matchTitleKey(it) })
            }
            return response.put("list", JSONArray(matches))
        }
        val baseUrl = okhttp3.HttpUrl.parse(resolve(url))
            ?: throw SourceProtocolFailure("影视源 API 地址无效")
        val existing = baseUrl.encodedQuery()
        val query = if (existing.isNullOrEmpty()) params else "$existing&$params"
        val endpoint = baseUrl.newBuilder().encodedQuery(query).fragment(null).build()
        return JSONObject(String(fetch(endpoint.toString(), timeoutSeconds = 12), Charsets.UTF_8))
    }
    fun list(): List<JSONObject> = timed("list") {
        var result = spider?.let { JSONObject(it.homeContent(true)) } ?: api("ac=detail")
        if (result.optJSONArray("list").let { it == null || it.length() == 0 }) {
            val id = result.optJSONArray("class")?.optJSONObject(0)?.optString("type_id").orEmpty()
            if (id.isEmpty()) return@timed result.optJSONArray("list")?.let { objects(result) }.orEmpty()
            result = categoryResponse(id, 1, emptyMap())
        }
        objects(result)
    }
    private fun decodeSearch(result: JSONObject): List<dev.prologue.model.Film> {
        val code = result.optInt("code", 0)
        if (!result.optBoolean("success", true) || code !in 0..399) {
            throw SourceProtocolFailure("影视源搜索返回错误状态")
        }
        val list = result.optJSONArray("list")
            ?: throw SourceProtocolFailure("影视源搜索响应缺少影片列表")
        val films = (0 until list.length()).mapNotNull { index ->
            val entry = list.optJSONObject(index) ?: return@mapNotNull null
            if (entry.isNull("vod_id") || entry.optString("vod_id").isBlank() ||
                entry.isNull("vod_name") || entry.optString("vod_name").isBlank()) return@mapNotNull null
            // Reject an invalid row, not the valid results from this station.
            try { dev.prologue.model.Film.fromJson(entry) }
            catch (_: org.json.JSONException) { null }
        }
        if (films.isEmpty() && list.length() > 0) throw SourceProtocolFailure("影视源搜索列表没有有效影片")
        return films.distinctBy { it.id }
    }

    private fun decodeSpiderSearch(body: String): List<dev.prologue.model.Film> {
        if (body.isBlank()) throw SourceProtocolFailure("Spider 搜索未返回结果协议")
        return try { decodeSearch(JSONObject(body)) }
        catch (error: org.json.JSONException) {
            throw SourceProtocolFailure("影视源搜索响应不是有效 JSON 对象", error)
        }
    }

    internal fun search(title: String): List<dev.prologue.model.Film> = timed("source_search") {
        try {
            spider?.let { plugin ->
                try {
                    decodeSpiderSearch(plugin.searchContent(title, false))
                } catch (first: SourceProtocolFailure) {
                    // Some plugins only implement the paged overload. A malformed legacy response
                    // should not prevent trying the supported first-page entry point.
                    SourceRequest.checkActive()
                    try { decodeSpiderSearch(plugin.searchContent(title, false, "1")) }
                    catch (second: SourceProtocolFailure) { second.addSuppressed(first); throw second }
                }
            } ?: decodeSearch(api("ac=detail&wd=" + java.net.URLEncoder.encode(title, "UTF-8")))
        } catch (error: org.json.JSONException) {
            throw SourceProtocolFailure("影视源搜索响应不是有效 JSON 对象", error)
        } catch (error: com.google.gson.JsonParseException) {
            throw SourceProtocolFailure("Spider 无法解析上游搜索响应", error)
        } catch (error: LinkageError) {
            throw SourceCompatibilityFailure(error)
        }
    }

    fun isConfigurationSite(index: Int): Boolean =
        sites.getOrNull(index)?.optString("api") in setOf("csp_PanConfigGuard", "csp_PanConfig")

    fun siteOptions() = sites.mapIndexed { index, site ->
        dev.prologue.model.Site(index, site.optString("name"))
    }

    internal fun searchableSites() = siteOptions().filter { option ->
        val entry = sites[option.index]
        val enabled = entry.optString("searchable", "1") !in setOf("0", "2", "false")
        enabled && !isConfigurationSite(option.index) &&
            entry.optString("api") !in setOf("csp_MyDriveGuard", "csp_MyPanGuard", "csp_MyPan", "csp_LocalFile") &&
            (entry.optInt("type") == 1 || entry.optInt("type") == 3 && entry.optString("api").startsWith("csp_"))
    }

    internal fun snapshot(index: Int): dev.prologue.playback.SourceSnapshot {
        val selected = sites[index]
        val key = listOf(base, selected.optString("key"), selected.optString("api"),
            selected.optString("ext"), selected.optString("jar").ifBlank { config.optString("spider") })
        val identity = if (OfficialSourceLease.isOfficial(subscriptionUrl)) listOf(subscriptionUrl) + key else key
        return dev.prologue.playback.SourceSnapshot(
            managedIdentity ?: stableSiteIds[selected.optString("key")]
                ?: dev.prologue.playback.digest(JSONArray(identity).toString()),
            configText, base, index, subscriptionUrl, stableSiteIds,
        )
    }

    fun films() = list().map(dev.prologue.model.Film::fromJson)

    fun filmDetail(id: String) = dev.prologue.model.FilmDetail.fromJson(detail(id))

    private fun detailData(id: String): JSONObject {
        requireOfficialLease()
        return objects(
        spider?.let { JSONObject(it.detailContent(listOf(id))) }
            ?: api("ac=detail&ids=" + java.net.URLEncoder.encode(id, "UTF-8")),
    ).first()
    }

    fun detail(id: String): JSONObject = timed("detail") { detailData(id) }

    internal fun hasEpisodes(id: String): Boolean =
        dev.prologue.model.FilmDetail.fromJson(detailData(id)).lines.any { it.episodes.isNotEmpty() }
    fun play(flag: String, id: String): JSONObject = timed("spider_player") {
        val flags = config.optJSONArray("flags")
        val plugin = spider ?: return@timed JSONObject().put("url", id).put("parse", 0)
        val raw = plugin.playerContent(flag, id, (0 until (flags?.length() ?: 0)).map { flags!!.getString(it) }).orEmpty()
        val parsed = runCatching { JSONObject(raw) }.getOrNull()
        if (BuildConfig.DEBUG) Log.i("PrologueBridge", "response bytes=${raw.length} parse=${parsed?.optInt("parse")} jx=${parsed?.optInt("jx")} url=${!parsed?.optString("url").isNullOrBlank()}")
        val message = if (parsed == null) raw.take(256) else
            listOf("msg", "message", "error", "toast").joinToString(" ") { parsed.optString(it).take(160) }
        playbackLoginAccount(flag, message, !parsed?.optString("url").isNullOrBlank())?.let {
            throw SourceLoginRequired(it)
        }
        parsed ?: throw SourceProtocolFailure("线路未返回有效播放信息")
    }
    private fun localProxy(): SpiderProxy {
        val loader = checkNotNull(sourceLoader) { "影视源代理尚未初始化" }
        return synchronized(bridges) { bridges.getOrPut(loader) { SpiderProxy.open(loader) } }
    }

    fun configurationUrl(): String {
        requireOfficialLease()
        val proxy = localProxy()
        return "http://127.0.0.1:${proxy.listeningPort}/proxy?do=pan&action=config#quark"
    }

    fun resolvePlayback(result: JSONObject) = timed("address_resolve") {
        val rawUrl = result.optString("url")
        val input = if (rawUrl.startsWith("proxy://") && sourceLoader != null) {
            JSONObject(result.toString()).put("url",
                "http://127.0.0.1:${localProxy().listeningPort}/proxy?" + rawUrl.removePrefix("proxy://"))
        } else result
        val address = PlaybackResolver.resolve(input)
        val uri = okhttp3.HttpUrl.parse(address.url)
        check(uri?.host() !in setOf("pan.baidu.com", "pan.quark.cn", "www.aliyundrive.com", "www.alipan.com", "drive.uc.cn")) {
            "网盘分享地址需由影视源解析为媒体地址"
        }
        if (sourceLoader != null && uri != null && uri.encodedPath() == "/proxy" &&
            uri.queryParameter("do") != null && SpiderProxy.isLocalHost(uri.host())) {
            address.copy(url = uri.newBuilder().host("127.0.0.1").port(localProxy().listeningPort).build().toString())
        } else address
    }

    private fun objects(json: JSONObject): List<JSONObject> { val a=json.getJSONArray("list"); return (0 until a.length()).map { a.getJSONObject(it) } }
    private fun releaseSpider() {
        val previous = spider; spider = null; sourceLoader = null
        try { previous?.destroy() } finally { previous?.net?.close() }
    }
    fun close() { releaseSpider(); http.dispatcher().cancelAll() }
    private fun categoryMetadata(): JSONObject = timed("categories") {
        spider?.let { JSONObject(it.homeContent(true)) } ?: api("ac=list")
    }

    internal fun catalogMetadata(): JSONObject {
        val result = categoryMetadata()
        checkCatalogResponse(result)
        check(result.optJSONArray("class") != null || result.optJSONArray("list") != null) {
            "影视源分类响应格式无效"
        }
        return result
    }

    fun categories(): List<JSONObject> {
        val array = categoryMetadata().optJSONArray("class") ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    fun category(id: String, page: Int = 1): List<JSONObject> =
        timed("category_list") { objects(categoryResponse(id, page, emptyMap())) }

    internal data class CategoryPage(val items: List<dev.prologue.model.Film>, val lastPage: Int?)

    internal fun categoryPage(
        id: String, page: Int, filters: Map<String, String> = emptyMap(),
    ): CategoryPage = timed("category_list") {
        val response = categoryResponse(id, page, filters)
        checkCatalogResponse(response)
        val lastPage = response.optInt("pagecount").takeIf { it > 0 }
            ?: response.optInt("pageCount").takeIf { it > 0 }
        val rows = objects(response)
        val films = rows.mapNotNull { runCatching { dev.prologue.model.Film.fromJson(it) }.getOrNull() }
            .filter { it.id.isNotBlank() && it.title.isNotBlank() }.distinctBy { it.id }
        check(rows.isEmpty() || films.isNotEmpty()) { "影视源影片列表格式无效" }
        CategoryPage(films, lastPage)
    }

    private fun categoryResponse(id: String, page: Int, filters: Map<String, String>): JSONObject {
        spider?.let { return JSONObject(it.categoryContent(id, page.toString(), true, HashMap(filters))) }
        val query = okhttp3.HttpUrl.Builder().scheme("https").host("localhost")
            .addQueryParameter("ac", "detail").addQueryParameter("t", id).addQueryParameter("pg", page.toString())
        filters.forEach { (key, value) ->
            if (key !in setOf("ac", "t", "pg", "f")) query.addQueryParameter(key, value)
        }
        if (filters.isNotEmpty()) query.addQueryParameter("f", JSONObject(filters).toString())
        return api(requireNotNull(query.build().encodedQuery()))
    }

    private fun checkCatalogResponse(response: JSONObject) {
        val code = response.optInt("code", 0)
        check(response.optBoolean("success", true) && code in 0..399) { "影视源返回错误状态" }
    }

    internal fun browsableSites() = siteOptions().filter { option ->
        val entry = sites[option.index]
        val api = entry.optString("api")
        val browseApi = entry.optInt("type") == 1 && when {
            api.startsWith("asset:") -> runCatching {
                context.assets.open(api.removePrefix("asset:")).bufferedReader().use {
                    (JSONObject(it.readText()).optJSONArray("class")?.length() ?: 0) > 0
                }
            }.getOrDefault(false)
            api.isBlank() -> false
            else -> runCatching { okhttp3.HttpUrl.parse(resolve(api)) != null }.getOrDefault(false)
        }
        option.name.isNotBlank() && !isConfigurationSite(option.index) &&
            api !in setOf("csp_Market", "csp_MyPan", "csp_MyPanGuard", "csp_NewDouBanGuard") &&
            entry.optString("browsable", "1") !in setOf("0", "false") &&
            (browseApi ||
                entry.optInt("type") == 3 && api.startsWith("csp_") &&
                entry.optString("jar").ifBlank { config.optString("spider") }.isNotBlank())
    }
}
