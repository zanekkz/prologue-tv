package dev.prologue

import android.content.Context
import dev.prologue.playback.SourceSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import org.json.JSONObject
import java.io.File

internal const val SOURCE_WEEK_MS = 7L * 24 * 60 * 60 * 1000

internal data class Preset(val name: String, val tag: String, val urls: List<String>)

// Only a fresh official lease may supply presets; no embedded URL or scraped directory fallback.
internal fun presetOf(tag: String) = OfficialSourceLease.current().find { it.tag == tag }

// An old mirror can disappear. Only fetch the currently published replacement.
internal fun legacyReplacement(previous: SourceSnapshot): Preset? {
    val name = when (previous.subscription) {
        "builtin:fty" -> "饭太硬"
        "builtin:wex" -> "王二小"
        else -> return null
    }
    return OfficialSourceLease.current().singleOrNull { it.name == name }
}

internal fun migrateStation(previous: SourceSnapshot, fresh: SourceSnapshot): SourceSnapshot {
    if (!OfficialSourceLease.permits(fresh)) return fresh
    return runCatching {
        val old = JSONObject(previous.config).getJSONArray("sites").getJSONObject(previous.index)
        val key = old.getString("key").also { require(it.isNotBlank()) }
        val sites = JSONObject(fresh.config).getJSONArray("sites")
        val index = (0 until sites.length()).singleOrNull {
            val site = sites.getJSONObject(it)
            site.optString("key") == key && site.getInt("type") == old.getInt("type")
        } ?: return fresh
        fresh.copy(index = index, id = previous.id, stableSiteIds = previous.stableSiteIds + (key to previous.id))
    }.getOrDefault(fresh)
}

// Restore by station key, never by the old position. Changed plugins require explicit selection.
internal fun restorePreset(old: SourceSnapshot, next: SourceSnapshot): SourceSnapshot {
    if (!OfficialSourceLease.permits(old) || !OfficialSourceLease.permits(next) || old.subscription != next.subscription ||
        old.config == next.config && old.origin == next.origin) return old
    return runCatching {
        val before = JSONObject(old.config)
        val after = JSONObject(next.config)
        val rows = before.getJSONArray("sites")
        val selected = rows.getJSONObject(old.index)
        val key = selected.getString("key")
        val prior = (0 until rows.length()).map { rows.getJSONObject(it) }.associateBy { it.getString("key") }
        val incoming = after.getJSONArray("sites")
        var index = -1
        for (i in 0 until incoming.length()) {
            val site = incoming.getJSONObject(i)
            val id = site.getString("key")
            if (id == key) {
                if (site.getInt("type") != selected.getInt("type")) return old
                index = i
            }
            if (site.getInt("type") == 3 && (site.toString() != prior[id]?.toString() ||
                before.optString("spider") != after.optString("spider") || old.origin != next.origin)) return old
        }
        if (index < 0) old else next.copy(id = old.id, index = index,
            stableSiteIds = old.stableSiteIds + (key to old.id))
    }.getOrDefault(old)
}

internal class BuiltinSubscriptions(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("preset-checks", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private fun file(p: Preset) = File(app.filesDir, p.tag.replace(':', '-') + ".json")

    fun restore(old: SourceSnapshot): SourceSnapshot {
        if (!OfficialSourceLease.permits(old)) return old
        val preset = presetOf(old.subscription) ?: OfficialSourceLease.current()
            .singleOrNull { old.origin in it.urls && old.subscription.startsWith("builtin:") &&
                !old.subscription.startsWith("builtin:remote:") } ?: return old
        val current = if (old.subscription == preset.tag) old else {
            // Keep the existing station and its history identity when adopting the server tag.
            val key = runCatching { JSONObject(old.config).getJSONArray("sites")
                .getJSONObject(old.index).getString("key") }.getOrNull() ?: return old
            old.copy(subscription = preset.tag, stableSiteIds = old.stableSiteIds + (key to old.id))
        }
        return cached(preset)?.let { restorePreset(current, it) } ?: current
    }

    internal fun cached(p: Preset): SourceSnapshot? = runCatching {
        check(presetOf(p.tag) == p)
        val data = JSONObject(file(p).readText())
        val sites = JSONObject(data.getString("config")).getJSONArray("sites")
        check(data.getInt("index") in 0 until sites.length())
        for (i in 0 until sites.length()) sites.getJSONObject(i)
        SourceSnapshot(data.getString("id"), data.getString("config"), data.getString("origin"), data.getInt("index"), p.tag).takeIf(OfficialSourceLease::permits)
    }.getOrNull()

    // Fetching and parsing a configuration never selects a site or instantiates a spider.
    suspend fun read(p: Preset, force: Boolean = false, automatic: Boolean = true): SourceSnapshot? = mutex.withLock {
        runSourceRequest {
            if (presetOf(p.tag) != p) return@runSourceRequest null
            val previous = cached(p)
            val now = System.currentTimeMillis()
            if (!force && previous != null && (!automatic || now - prefs.getLong(p.tag, 0) in 0 until SOURCE_WEEK_MS))
                return@runSourceRequest previous
            val reader = SourceAdapter(app)
            try {
                for (url in p.urls) {
                    try {
                        val response = reader.readConfigUrl(url, 8L, httpsOnly = true)
                        OfficialSourceLease.requireAllowed(p.tag, response.origin)
                        reader.importBody(requireNotNull(response.text), response.origin, p.tag)
                        // Directory and local-only entries can return posters without playable details.
                        val browse = reader.browsableSites()
                        val searchable = reader.searchableSites().mapTo(hashSetOf()) { it.index }
                        val candidates = browse.filter { site ->
                            site.index in searchable &&
                                listOf("豆瓣", "片单", "配置", "本地", "中心", "更新日期").none { it in site.name }
                        }
                        val index = (candidates.firstOrNull() ?: browse.firstOrNull())?.index ?: continue
                        OfficialSourceLease.requireAllowed(p.tag, response.origin)
                        val snapshot = reader.snapshot(index)
                        val target = file(p)
                        val temp = File(target.path + ".tmp")
                        temp.writeText(JSONObject().put("id", snapshot.id).put("config", snapshot.config).put("origin", snapshot.origin)
                            .put("index", index).toString())
                        check(temp.renameTo(target))
                        prefs.edit().putLong(p.tag, now).putString(p.tag + ".url", url).apply()
                        return@runSourceRequest snapshot
                    } catch (e: CancellationException) { throw e } catch (_: Exception) {
                        com.github.catvod.net.SourceRequest.checkActive()
                    }
                }
                if (force) null else previous?.takeIf(OfficialSourceLease::permits)
            } finally { reader.close() }
        }
    }
}
