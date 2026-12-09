package dev.prologue.v2

import android.content.Context
import android.util.Log
import dev.prologue.v2.playback.SourceSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal class ManagedSources(context: Context, private val endpoint: String) {
    private val prefs = context.getSharedPreferences("managed-sources", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val app = context.applicationContext

    data class Entry(
        val id: String, val name: String, val url: String, val previous: String = "",
        val status: String = "待验证", val failures: Int = 0, val checked: Long = 0,
    ) {
        val sourceId get() = "$PREFIX$id"

        fun snapshot(): SourceSnapshot {
            val site = JSONObject().put("key", id).put("name", name).put("type", 1).put("api", url)
            return SourceSnapshot(sourceId, JSONObject().put("sites", JSONArray().put(site)).toString(), "", 0)
        }
    }

    data class State(val revision: Long = 0, val synced: Long = 0, val entries: List<Entry> = emptyList(), val fingerprint: String = "")
    val configured get() = endpoint.isNotEmpty()
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(value) { prefs.edit().putBoolean("enabled", value).apply() }

    fun read(): State = runCatching {
        val json = JSONObject(prefs.getString("directory", "{}").orEmpty())
        val entries = json.optJSONArray("entries") ?: JSONArray()
        State(json.optLong("revision"), json.optLong("synced"), List(entries.length()) { index ->
            val row = entries.getJSONObject(index)
            Entry(row.getString("id"), row.getString("name"), row.getString("url"),
                row.optString("previous"), row.optString("status", "待验证"), row.optInt("failures"), row.optLong("checked"))
        }, json.optString("fingerprint"))
    }.getOrDefault(State())

    private fun write(state: State) {
        val entries = JSONArray(state.entries.map { entry ->
            JSONObject().put("id", entry.id).put("name", entry.name).put("url", entry.url)
                .put("previous", entry.previous).put("status", entry.status)
                .put("failures", entry.failures).put("checked", entry.checked)
        })
        val json = JSONObject().put("revision", state.revision).put("synced", state.synced).put("entries", entries).put("fingerprint", state.fingerprint)
        check(prefs.edit().putString("directory", json.toString()).commit())
    }

    private var lastAttempt = 0L

    suspend fun sync(current: SourceSnapshot?, manual: Boolean): Boolean = withContext(Dispatchers.IO) {
        syncDirectory(current, manual)
    }

    private suspend fun syncDirectory(current: SourceSnapshot?, manual: Boolean): Boolean = lock.withLock {
        if (!configured || !manual && !enabled) return false
        val state = read()
        val now = System.currentTimeMillis()
        if (now - lastAttempt in 0 until MIN_ATTEMPT_INTERVAL) return false
        if (!manual && (now - state.synced in 0 until SYNC_INTERVAL ||
                    now - lastAttempt in 0 until AUTO_RETRY_INTERVAL)) return false
        lastAttempt = now
        val directory = runSourceRequest {
            val request = Request.Builder().url(checkedUrl(endpoint)).cacheControl(revalidate).build()
            val call = directoryClient(app).newCall(request)
            com.github.catvod.net.SourceRequest.execute(call) {
                call.execute().use { response ->
                    check(response.isSuccessful) { "目录 HTTP ${response.code()}" }
                    val body = checkNotNull(response.body())
                    check(!body.source().request(128 * 1024L + 1)) { "目录超出大小限制" }
                    JSONObject(body.string())
                }
            }
        }
        check(directory.getInt("version") == 1)
        val revision = directory.getLong("revision")
        check(revision > 0 && revision >= state.revision) { "目录版本已过期" }
        val rows = directory.getJSONArray("sources")
        check(rows.length() <= 50)
        val incoming = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            val id = row.getString("id")
            val name = row.getString("name").trim()
            require(id.matches(Regex("[a-z0-9][a-z0-9-]{0,47}")) && name.length in 1..60)
            require(row.getString("type") == "json-api")
            Entry(id, name, checkedUrl(row.getString("url")).toString())
        }
        check(incoming.distinctBy { it.id }.size == incoming.size)
        val fingerprint = dev.prologue.v2.playback.digest(JSONArray(incoming.sortedBy { it.id }.map {
            JSONArray(listOf(it.id, it.name, it.url))
        }).toString())
        check(revision > state.revision || state.fingerprint == fingerprint) { "同一目录版本内容发生变化" }
        val entries = state.entries.associateBy { it.id }.toMutableMap()
        for (candidate in incoming) {
            if (candidate.id !in entries && revision > state.revision && entries.size < 50) entries[candidate.id] = candidate
        }
        val active = entries.values.firstOrNull { it.sourceId == current?.id }
        if (active != null) {
            val candidate = incoming.firstOrNull { it.id == active.id }
            if (manual || now - active.checked !in 0 until HEALTH_RETRY_INTERVAL) {
                val oldHealthy = probe(active)
                val countFailure = active.failures == 0 || now - active.checked !in 0 until 30_000L
                val failures = when {
                    oldHealthy -> 0
                    countFailure -> (active.failures + 1).coerceAtMost(2)
                    else -> active.failures
                }
                val checked = if (oldHealthy || countFailure) now else active.checked
                val replacement = candidate?.takeIf {
                    !oldHealthy && failures >= 2 && it.url != active.url && !it.url.equals(active.previous)
                }?.takeIf { probe(it) }
                entries[active.id] = replacement?.copy(previous = active.url, status = "正常", checked = now)
                    ?: active.copy(status = when {
                        oldHealthy -> "正常"
                        failures >= 2 -> "暂不可用"
                        else -> "待验证"
                    }, failures = failures, checked = checked)
            }
        }
        runSourceRequest { write(State(revision, now, entries.values.toList(), fingerprint)) }
        Log.i("V2ManagedSources", "sync revision=$revision entries=${entries.size}")
        true
    }

    suspend fun verified(entry: Entry): SourceSnapshot? =
        if (probe(entry)) entry.snapshot() else null

    private suspend fun probe(entry: Entry): Boolean = try {
        runSourceRequest {
            val snapshot = entry.snapshot()
            val adapter = SourceAdapter(app)
            try {
                adapter.load(snapshot.config, identity = snapshot.id)
                adapter.select(snapshot.index)
                adapter.catalogMetadata()
                true
            } finally {
                adapter.close()
            }
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        false
    }

    private fun checkedUrl(value: String): HttpUrl {
        val url = requireNotNull(HttpUrl.parse(value))
        // Cleartext loopback is available only in an explicitly configured emulator QA build.
        val qaLoopback = endpoint.startsWith("http://127.0.0.1:") &&
            url.host() == "127.0.0.1" && url.scheme() == "http"
        require((url.isHttps || qaLoopback) && url.username().isEmpty() && url.password().isEmpty() && url.fragment() == null)
        return url
    }

    companion object {
        private val revalidate = CacheControl.Builder().maxAge(0, TimeUnit.SECONDS).build()
        private var client: OkHttpClient? = null

        @Synchronized private fun directoryClient(app: Context): OkHttpClient = client ?: OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).callTimeout(8, TimeUnit.SECONDS)
            .cache(Cache(java.io.File(app.cacheDir, "source-directory-http"), 1024 * 1024L))
            .build().also { client = it }

        const val PREFIX = "managed-"
        private const val SYNC_INTERVAL = 24 * 60 * 60_000L
        private const val HEALTH_RETRY_INTERVAL = 30 * 60_000L
        private const val MIN_ATTEMPT_INTERVAL = 3_000L
        private const val AUTO_RETRY_INTERVAL = 15 * 60_000L
    }
}
