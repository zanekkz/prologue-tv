package dev.prologue

import android.content.Context
import android.os.SystemClock
import dev.prologue.playback.SourceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// Only a validated, unexpired directory lease grants access. Config/history alone never does.
internal object OfficialSourceLease {
    data class Lease(val revision: Long, val until: Long, val entries: List<Preset>)
    @Volatile private var lease = Lease(-1, 0, emptyList())
    fun current(now: Long = SystemClock.elapsedRealtime()): List<Preset> =
        lease.let { if (now < it.until) it.entries else emptyList() }
    @Synchronized fun replace(revision: Long, durationMs: Long, entries: List<Preset>, now: Long = SystemClock.elapsedRealtime()) {
        check(revision >= lease.revision && (revision != lease.revision || entries == lease.entries)) { "源清单版本不一致" }
        check(durationMs in 1..300_000)
        lease = Lease(revision, now + durationMs, entries)
    }
    fun snapshot(now: Long = SystemClock.elapsedRealtime()): ManagedSources.State {
        val active = lease
        val fresh = now < active.until
        return ManagedSources.State(active.revision, if (fresh) active.entries else emptyList(), fresh)
    }
    fun remainingMs() = (lease.until - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    fun revision() = lease.revision
    fun isOfficial(subscription: String, id: String? = null) =
        subscription.startsWith("builtin:") || id?.startsWith(ManagedSources.PREFIX) == true
    private fun includes(entries: List<Preset>, subscription: String, origin: String): Boolean =
        entries.any { origin in it.urls && (it.tag == subscription ||
            subscription.startsWith("builtin:") && !subscription.startsWith("builtin:remote:")) }
    fun permits(subscription: String, origin: String, id: String? = null): Boolean =
        !isOfficial(subscription, id) || includes(current(), subscription, origin)
    fun revoked(subscription: String, origin: String, id: String? = null): Boolean {
        val active = lease
        return isOfficial(subscription, id) && active.revision >= 0 &&
            !includes(active.entries, subscription, origin)
    }
    fun permits(snapshot: SourceSnapshot) = permits(snapshot.subscription, snapshot.origin, snapshot.id)
    fun requireAllowed(subscription: String, origin: String, id: String? = null) {
        check(permits(subscription, origin, id)) {
            if (revoked(subscription, origin, id)) "内置源已停用" else "内置源目录待联网刷新"
        }
    }
}

internal class ManagedSources(context: Context, private val endpoint: String) {
    private val prefs = context.getSharedPreferences("managed-sources", Context.MODE_PRIVATE)
    private val resolver = context.applicationContext.contentResolver
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(3, TimeUnit.SECONDS).callTimeout(5, TimeUnit.SECONDS).build()
    data class State(val revision: Long = -1, val entries: List<Preset> = emptyList(), val fresh: Boolean = false)
    val configured get() = endpoint.isNotEmpty()
    // This preference controls optional custom-source refresh, not the mandatory official lease.
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(value) { prefs.edit().putBoolean("enabled", value).apply() }
    fun read() = OfficialSourceLease.snapshot()
    private fun boot() = runCatching {
        android.provider.Settings.Global.getInt(resolver, "boot_count", -1)
    }.getOrDefault(-1)

    // Never reissue a lease on process restart. Missing boot counter, reboot, clock
    // rollback or an incomplete transaction require a successful online refresh.
    suspend fun restore() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (configured && !read().fresh) runCatching {
                val envelope = JSONObject(requireNotNull(prefs.getString("directory", null)))
                val uptime = SystemClock.elapsedRealtime()
                val wall = System.currentTimeMillis()
                check(envelope.getString("endpoint") == endpoint)
                check(boot().let { it >= 0 && it == envelope.getInt("boot") })
                val body = envelope.getJSONObject("body")
                val revision = body.getLong("revision")
                check(revision >= 0 && revision == prefs.getLong("verifiedRevision", -1))
                val remaining = leaseRemaining(envelope.getLong("duration"), envelope.getLong("wall"),
                    envelope.getLong("uptime"), wall, uptime)
                check(remaining > 0 && body.getInt("schema") == 1)
                check(envelope.getLong("duration") <= body.getLong("leaseSeconds").also { check(it in 1..300) } * 1000)
                OfficialSourceLease.replace(revision, remaining, parseEntries(body), uptime)
            }
            read()
        }
    }

    suspend fun sync(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            check(configured)
            try {
                load(endpoint)
            } catch (failure: java.io.IOException) {
                if (endpoint != PRIMARY) throw failure
                load(BACKUP)
            }
        }
    }

    private fun load(address: String): Boolean {
        val url = checkedUrl(address, allowQa = true)
        val call = client.newCall(Request.Builder().url(url)
            .cacheControl(CacheControl.Builder().noCache().noStore().build()).build())
        val start = SystemClock.elapsedRealtime()
        val body = com.github.catvod.net.SourceRequest.execute(call) {
            call.execute().use { response ->
                if (response.code() == 429 || response.code() in 500..599)
                    throw java.io.IOException("目录 HTTP ${response.code()}")
                check(response.isSuccessful) { "目录 HTTP ${response.code()}" }
                val data = checkNotNull(response.body())
                check(!data.source().request(128 * 1024L + 1L))
                JSONObject(data.string())
            }
        }
        check(body.getInt("schema") == 1)
        val revision = body.getLong("revision")
        check(revision >= 0 && revision >= prefs.getLong("verifiedRevision", -1L))
        val now = System.currentTimeMillis()
        val issued = body.getLong("issuedAt")
        check(issued in (now - 300_000)..(now + 30_000))
        val validMs = body.getLong("leaseSeconds").also { check(it in 1..300) } * 1000 -
            maxOf(now - issued, SystemClock.elapsedRealtime() - start)
        check(validMs in 1..300_000)
        val verifiedAt = SystemClock.elapsedRealtime()
        val entries = parseEntries(body)
        val prior = prefs.getString("directory", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (prior != null && prior.optString("endpoint") == endpoint &&
            revision == prefs.getLong("verifiedRevision", -1)) {
            check(parseEntries(prior.getJSONObject("body")) == entries) { "源清单版本不一致" }
        }
        val active = OfficialSourceLease.snapshot()
        check(revision > active.revision || revision == active.revision && (!active.fresh || entries == active.entries))
        val record = JSONObject().put("body", body).put("endpoint", endpoint).put("boot", boot())
            .put("uptime", verifiedAt).put("wall", now).put("duration", validMs)
        // One editor commits the rollback floor and the complete validated record together.
        // Apply revocations in memory even if the filesystem is full.
        val written = prefs.edit().putLong("verifiedRevision", revision)
            .putString("directory", record.toString()).commit()
        OfficialSourceLease.replace(revision, validMs, entries, verifiedAt)
        check(written)
        if (BuildConfig.DEBUG) android.util.Log.i("PrologueManagedSources",
            "verified ${url.host()} revision=$revision count=${entries.size}")
        return true
    }
    private fun parseEntries(body: JSONObject): List<Preset> {
        val rows = body.getJSONArray("sources")
        check(rows.length() <= 40)
        val entries = (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            val id = row.getString("id")
            val name = row.getString("name").trim()
            check(id.matches(Regex("[a-z0-9][a-z0-9_-]{0,39}")) && name.length in 1..80)
            val entry = checkedUrl(row.getString("url"), allowQa = true, sourceEntry = true)
            // Some endpoints were HTTPS in 1.0.8 but are published as HTTP now.
            // Try the secure form first. Never add an HTTP fallback to an HTTPS entry.
            val urls = if (!entry.isHttps && entry.port() == 80) {
                listOf(entry.newBuilder().scheme("https").port(443).build().toString(), entry.toString())
            } else listOf(entry.toString())
            Preset(name, "builtin:remote:$id", urls)
        }
        check(entries.distinctBy { it.tag }.size == entries.size)
        return entries
    }

    private fun checkedUrl(value: String, allowQa: Boolean, sourceEntry: Boolean = false): HttpUrl {
        val url = requireNotNull(HttpUrl.parse(value))
        val qa = allowQa && endpoint.startsWith("http://127.0.0.1:") && url.host() == "127.0.0.1" && url.scheme() == "http"
        val publicHttp = sourceEntry && url.scheme() == "http" && url.port() == 80
        require((url.isHttps && url.port() == 443 || publicHttp || qa) && url.username().isEmpty() &&
            url.password().isEmpty() && url.fragment() == null)
        return url
    }
    companion object {
        private val lock = Mutex()
        const val PREFIX = "managed-"
        private const val PRIMARY = "https://prologue-tv-download.pages.dev/api/catalog"
        private const val BACKUP = "https://prologue-analytics-production.zanekang798.workers.dev/v1/source-catalog"
    }
}
