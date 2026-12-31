package dev.prologue.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class WatchRecord(
    val source: String, val filmId: String, val title: String,
    val line: String, val episodeId: String, val episode: String,
    val position: Long = 0, val duration: Long = 0,
    val year: String = "", val category: String = "", val genre: String = "",
    val tmdbKey: String = "",
    val finished: Boolean = false,
) {
    val key: String get() = "$source:$filmId"
    val groupKey: String get() = tmdbKey.takeIf(String::isNotBlank)?.let { "tmdb:$it" } ?: "source:$key"
    fun sameEpisode(other: WatchRecord): Boolean =
        source == other.source && filmId == other.filmId && line == other.line && episodeId == other.episodeId
    val coverKey: String get() = digest("$key\n$line\n$episodeId")
    fun json() = JSONObject().put("source", source).put("id", filmId).put("title", title)
        .put("line", line).put("episodeId", episodeId).put("episode", episode)
        .put("position", position).put("duration", duration)
        .put("year", year).put("category", category).put("genre", genre).put("tmdb", tmdbKey).put("finished", finished)
}

internal data class SourceSnapshot(
    val id: String, val config: String, val origin: String, val index: Int,
    val subscription: String = "", val stableSiteIds: Map<String, String> = emptyMap(),
)

internal fun digest(value: String): String =
    okio.ByteString.encodeUtf8(value).sha256().hex()

private val sourceFileLock = Any()

/** Per-source and per-film history and bounded per-episode playback covers in private app storage. */
internal class WatchHistory(context: Context) {
    private val prefs = context.getSharedPreferences("watch-history", Context.MODE_PRIVATE)
    private val sources = File(context.filesDir, "watch-sources").apply { mkdirs() }
    private val covers = File(context.filesDir, "watch-covers").apply { mkdirs() }
    private var progress by mutableStateOf(read())
    // Management must include completed records; only the home resume shelf excludes them.
    val records by androidx.compose.runtime.derivedStateOf {
        progress.distinctBy(WatchRecord::groupKey)
    }
    val continueRecords by androidx.compose.runtime.derivedStateOf {
        records.filterNot { it.finished }.take(20)
    }
    val recordCount by androidx.compose.runtime.derivedStateOf { progress.size }
    var coverVersion by mutableStateOf(0)
        private set
    val currentSource get() = prefs.getString("current", null)

    private fun read(): List<WatchRecord> = runCatching {
        val array = JSONArray(prefs.getString("records", "[]"))
        List(array.length()) { index ->
            val item = array.getJSONObject(index)
            WatchRecord(item.getString("source"), item.getString("id"), item.getString("title"),
                item.getString("line"), item.getString("episodeId"), item.getString("episode"),
                item.getLong("position"), item.optLong("duration"),
                item.optString("year"), item.optString("category"), item.optString("genre"), item.optString("tmdb"), item.optBoolean("finished"))
        }
    }.getOrDefault(emptyList())

    fun rememberSource(source: SourceSnapshot, makeCurrent: Boolean = true) = synchronized(sourceFileLock) {
        val json = JSONObject().put("config", source.config).put("origin", source.origin).put("index", source.index)
            .put("subscription", source.subscription).put("siteIds", JSONObject(source.stableSiteIds))
        val file = AtomicFile(File(sources, source.id))
        val bytes = json.toString().toByteArray()
        if (!file.baseFile.exists() || !runCatching { file.readFully().contentEquals(bytes) }.getOrDefault(false)) {
            val out = file.startWrite()
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (error: Exception) {
                file.failWrite(out)
                throw error
            }
        }
        if (makeCurrent) {
            val editor = prefs.edit().putString("current", source.id)
            val key = runCatching {
                JSONObject(source.config).getJSONArray("sites").getJSONObject(source.index).getString("key")
            }.getOrNull()?.takeIf(String::isNotBlank)
            if (key != null) editor.putString(lastStationPreference(source), key)
            editor.apply()
        }
    }

    private fun lastStationPreference(source: SourceSnapshot) =
        "last-station:" + customConfigurationId(source)

    /** Remember the site by its stable configuration key, not a mutable list index. */
    fun lastStationIndex(configuration: SourceSnapshot): Int? {
        val key = prefs.getString(lastStationPreference(configuration), null) ?: return null
        return runCatching {
            val rows = JSONObject(configuration.config).getJSONArray("sites")
            (0 until rows.length()).singleOrNull { rows.getJSONObject(it).optString("key") == key }
        }.getOrNull()
    }

    fun source(id: String): SourceSnapshot? = synchronized(sourceFileLock) { readSource(id) }

    private fun readSource(id: String): SourceSnapshot? = runCatching {
        val item = JSONObject(AtomicFile(File(sources, id)).readFully().decodeToString())
        val ids = item.optJSONObject("siteIds")
        SourceSnapshot(id, item.getString("config"), item.getString("origin"), item.getInt("index"),
            item.optString("subscription"), ids?.keys()?.asSequence()?.associateWith(ids::getString).orEmpty())
    }.getOrNull()

    fun customConfigurationId(source: SourceSnapshot): String =
        "custom-" + digest(source.subscription.ifBlank { source.origin + "\n" + source.config })

    fun saveCustomConfiguration(source: SourceSnapshot): SourceSnapshot {
        val id = customConfigurationId(source)
        rememberSource(source.copy(id = id, index = -1), makeCurrent = false)
        val existing = prefs.getStringSet("custom-configurations", emptySet()).orEmpty()
        prefs.edit().putStringSet("custom-configurations", existing + id).apply()
        return source.copy(id = id, index = -1)
    }

    fun removeCustomConfiguration(id: String) {
        require(id.startsWith("custom-"))
        val existing = prefs.getStringSet("custom-configurations", emptySet()).orEmpty()
        prefs.edit().putStringSet("custom-configurations", existing - id).apply()
        synchronized(sourceFileLock) { AtomicFile(File(sources, id)).delete() }
    }

    fun customConfigurations(): List<SourceSnapshot> =
        prefs.getStringSet("custom-configurations", emptySet()).orEmpty().sorted().mapNotNull(::source)

    fun clearCurrentSource() { prefs.edit().remove("current").apply() }

    fun episodeProgress(record: WatchRecord): WatchRecord? = progress.firstOrNull { !it.finished && it.sameEpisode(record) }

    fun save(record: WatchRecord): WatchRecord? {
        val previous = episodeProgress(record)
        if (record.position < 1_000 && previous == null) return null
        val duration = record.duration.takeIf { it > 0 } ?: previous?.duration ?: 0
        val position = record.position.coerceIn(0, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        val knownIdentity = previous?.tmdbKey?.takeIf(String::isNotBlank) ?: progress.asSequence()
            .filter { it.key == record.key && it.tmdbKey.isNotEmpty() }
            .map(WatchRecord::tmdbKey).distinct().take(2).toList().singleOrNull()
        val next = record.copy(position = position, duration = duration,
            tmdbKey = record.tmdbKey.ifBlank { knownIdentity.orEmpty() })
        // A confirmed match may supply an identity that older entries for this source lack.
        val retained = progress.filterNot(record::sameEpisode).map {
            if (next.tmdbKey.isNotEmpty() && it.key == next.key && it.tmdbKey.isEmpty()) it.copy(tmdbKey = next.tmdbKey)
            else it
        }
        replace((listOf(next) + retained).take(100))
        return next
    }

    fun marks(source: String?, film: String?, line: String): Map<String, Float> =
        progress.asSequence().filter { it.source == source && it.filmId == film && it.line == line }
            .filter { it.finished || it.duration > 0 }.associate {
                it.episodeId to if (it.finished) 1f else (it.position.toFloat() / it.duration).coerceIn(0f, .99f)
            }

    fun complete(record: WatchRecord) {
        // Only a real end-of-stream marks an episode complete. Never seek to the end on replay.
        replace((listOf(record.copy(finished = true)) + progress.filterNot(record::sameEpisode)).take(100))
    }

    fun remove(record: WatchRecord) {
        replace(progress.filterNot { it.groupKey == record.groupKey })
    }

    private fun replace(next: List<WatchRecord>) {
        if (progress == next) return
        progress = next
        prefs.edit().putString("records", JSONArray(next.map { it.json() }).toString()).apply()
    }

    fun clearRecords() = replace(emptyList())

    @Synchronized fun clearCovers() {
        covers.listFiles()?.forEach { it.delete() }
    }

    fun cover(record: WatchRecord): File = File(covers, "${record.coverKey}.jpg")

    /** On the IO dispatcher; reject black or uniform frames. */
    @Synchronized fun writeCover(record: WatchRecord, frame: Bitmap): Boolean {
        try {
            var low = 255
            var high = 0
            var bright = 0
            for (y in 0 until 12) for (x in 0 until 16) {
                val color = frame.getPixel(x * frame.width / 16, y * frame.height / 12)
                val value = maxOf(Color.red(color), Color.green(color), Color.blue(color))
                low = minOf(low, value)
                high = maxOf(high, value)
                if (value > 24) bright++
            }
            if (bright < 8 || high - low < 12) return false
            val target = AtomicFile(cover(record))
            val out = target.startWrite()
            try {
                if (!frame.compress(Bitmap.CompressFormat.JPEG, 78, out)) {
                    target.failWrite(out)
                    return false
                }
                target.finishWrite(out)
            } catch (error: Exception) {
                target.failWrite(out)
                return false
            }
            covers.listFiles()?.filter { it.extension == "jpg" }
                ?.sortedByDescending { it.lastModified() }?.drop(40)?.forEach { it.delete() }
            return true
        } catch (_: Exception) {
            return false
        } finally {
            frame.recycle()
        }
    }

    fun coverChanged() { coverVersion++ }
}
