package dev.prologue.v2

import android.content.Context
import android.os.SystemClock
import dev.prologue.v2.playback.SourceSnapshot
import dev.prologue.v2.playback.digest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

/** Refreshes the original subscription without running any newly advertised plugin. */
internal class CustomSourceRefresh(context: Context) {
    private val app = context.applicationContext
    private val prefs = context.getSharedPreferences("custom-source-refresh", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val attempts = mutableMapOf<String, Long>()
    private val failures = mutableMapOf<String, Pair<Int, Long>>()

    data class Plan(
        val base: SourceSnapshot,
        val updated: SourceSnapshot?,
        val response: SourceAdapter.ConfigResponse,
        val fingerprint: String,
        val selectedAddressChanged: Boolean,
        val needsApproval: Boolean,
        val held: Boolean,
    )

    fun lastSuccess(url: String) = metadata(url).optLong("lastSuccess")

    private fun metadata(url: String): JSONObject = runCatching {
        JSONObject(prefs.getString(digest(url), "{}").orEmpty())
    }.getOrDefault(JSONObject())

    fun record(plan: Plan, applied: Boolean) {
        val entry = metadata(plan.base.subscription)
        entry.put("lastSuccess", System.currentTimeMillis())
        // A held address must be checked again, even when the remote bytes remain identical.
        if (!plan.held && (!plan.needsApproval || applied)) {
            entry.put("etag", plan.response.etag).put("modified", plan.response.modified)
                .put("fingerprint", plan.fingerprint)
        } else {
            entry.remove("etag")
            entry.remove("modified")
            entry.remove("fingerprint")
        }
        prefs.edit().putString(digest(plan.base.subscription), entry.toString()).apply()
    }

    suspend fun check(current: SourceSnapshot, manual: Boolean, recover: Boolean): Plan? = mutex.withLock {
        val url = HttpUrl.parse(current.subscription) ?: return null
        val now = SystemClock.elapsedRealtime()
        val lastAttempt = attempts[current.subscription]
        if (lastAttempt != null && now - lastAttempt < if (manual || recover) 3_000 else 15 * 60_000) return null
        val cached = metadata(current.subscription)
        if (!manual && !recover && System.currentTimeMillis() - cached.optLong("lastSuccess") in 0 until DAY_MS) return null
        attempts[current.subscription] = now
        runSourceRequest {
            val reader = SourceAdapter(app)
            try {
                val response = reader.readConfigUrl(current.subscription, 10,
                    cached.optString("etag"), cached.optString("modified"), httpsOnly = url.isHttps)
                if (response.origin != current.origin) throw SourceImportFailure("配置跳转地址已变化，请重新导入确认")
                val fingerprint = response.text?.let(::digest) ?: cached.optString("fingerprint")
                if (response.text == null || fingerprint == cached.optString("fingerprint")) {
                    return@runSourceRequest Plan(current, null, response, fingerprint, false, false, false)
                }
                reader.importBody(response.text, response.origin, current.subscription)
                merge(current, reader, response, fingerprint, url.isHttps, now, manual)
            } finally {
                reader.close()
            }
        }
    }

    private fun merge(
        current: SourceSnapshot, incoming: SourceAdapter, response: SourceAdapter.ConfigResponse,
        fingerprint: String, trusted: Boolean, now: Long, manual: Boolean,
    ): Plan {
        val old = SourceAdapter(app)
        try {
            old.load(current)
            val incomingByKey = incoming.sites.associateBy { it.getString("key") }.toMutableMap()
            val selected = old.sites.getOrNull(current.index)
            val ids = current.stableSiteIds.toMutableMap()
            var held = false
            var selectedChanged = false
            val merged = old.sites.mapIndexed { index, entry ->
                val key = entry.getString("key")
                val replacement = incomingByKey.remove(key)
                if (replacement == null || old.sameSiteConfiguration(entry, incoming, replacement)) {
                    return@mapIndexed entry
                }
                val oldApi = httpsApi(entry, current.origin)
                val newApi = httpsApi(replacement, response.origin)
                if (entry !== selected || oldApi == null || newApi == null || oldApi == newApi ||
                    oldApi.host() != newApi.host() || oldApi.port() != newApi.port() ||
                    entry.getString("name").trim() != replacement.getString("name").trim() ||
                    !trusted && !manual) {
                    held = true
                    return@mapIndexed entry
                }
                val failureKey = current.subscription + "\n" + key
                if (probe(oldApi, key)) {
                    failures.remove(failureKey)
                    held = true
                    return@mapIndexed entry
                }
                val previous = failures[failureKey]
                val count = if (previous == null || now - previous.second >= 30_000) {
                    ((previous?.first ?: 0) + 1).coerceAtMost(2).also { failures[failureKey] = it to now }
                } else previous.first
                if (count < 2 || !probe(newApi, key)) {
                    held = true
                    return@mapIndexed entry
                }
                ids[key] = old.snapshot(index).id
                selectedChanged = true
                // Preserve local presentation and options. Only replace the verified transport address.
                JSONObject(entry.toString()).put("api", newApi.toString())
            }.toMutableList()

            for ((_, item) in incomingByKey) {
                val api = httpsApi(item, response.origin)
                if (api == null || !trusted && !manual) {
                    held = true
                    continue
                }
                merged += JSONObject(item.toString()).put("api", api.toString())
            }
            val changed = selectedChanged || merged.size != old.sites.size
            val updated = if (changed) current.copy(
                config = JSONObject(current.config).put("sites", JSONArray(merged)).toString(),
                stableSiteIds = ids,
            ) else null
            return Plan(current, updated, response, fingerprint, selectedChanged, changed && !trusted, held)
        } finally {
            old.close()
        }
    }

    private fun httpsApi(entry: JSONObject, origin: String): HttpUrl? {
        if (entry.optInt("type") != 1) return null
        val address = HttpUrl.parse(origin)?.resolve(entry.optString("api")) ?: return null
        return address.takeIf { it.isHttps && it.username().isEmpty() && it.password().isEmpty() && it.fragment() == null }
    }

    private fun probe(address: HttpUrl, key: String): Boolean {
        val adapter = SourceAdapter(app)
        return try {
            val site = JSONObject().put("key", key).put("name", key).put("type", 1).put("api", address.toString())
            adapter.load(JSONObject().put("sites", JSONArray().put(site)).toString(), identity = "managed-refresh-probe")
            adapter.select(0)
            val metadata = adapter.catalogMetadata()
            (metadata.optJSONArray("class")?.length() ?: 0) > 0 || (metadata.optJSONArray("list")?.length() ?: 0) > 0
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            com.github.catvod.net.SourceRequest.checkActive()
            false
        } finally {
            adapter.close()
        }
    }

    companion object { private const val DAY_MS = 24 * 60 * 60_000L }
}
