package dev.prologue.ui

import dev.prologue.model.Film
import dev.prologue.playback.SourceSnapshot
import dev.prologue.playback.digest
import java.io.File
import okhttp3.HttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Only unfiltered first pages. Never serialize a plugin response or playback object. */
internal class CatalogDisk(private val dir: File, private val source: SourceSnapshot) {
    data class Page(val categories: List<CatalogCategory>, val root: String, val category: String, val films: List<Film>)

    private val prefix by lazy {
        digest(listOf("v1", source.subscription, source.origin, source.id, source.index.toString(), source.config)
            .joinToString("\n")) + "-"
    }

    private fun file(category: String) = File(dir, prefix + digest(category) + ".json")

    suspend fun read(category: String?): Page? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            runCatching {
                val target = if (category != null) file(category) else dir.listFiles().orEmpty()
                    .filter { it.name.startsWith(prefix) && it.extension == "json" }.maxByOrNull { it.lastModified() }
                    ?: return@runCatching null
                if (!target.isFile || target.length() !in 1..MAX_BYTES ||
                    System.currentTimeMillis() - target.lastModified() !in 0..TTL) return@runCatching null
                val obj = JSONObject(target.readText())
                val categories = CatalogCategory.parse(obj)
                val list = obj.getJSONArray("list")
                val films = List(list.length()) { Film.fromJson(list.getJSONObject(it)) }.distinctBy { it.id }
                val id = obj.getString("category")
                val root = obj.getString("root")
                if (file(id) != target || films.isEmpty() || categories.none { it.id == id } ||
                    categories.none { it.id == root }) return@runCatching null
                Page(categories, root, id, films)
            }.getOrNull()
        }
    }

    suspend fun save(page: Page) = withContext(Dispatchers.IO) {
        if (page.films.isEmpty() || page.categories.isEmpty()) return@withContext
        runCatching {
            fun text(value: String) = value.takeIf { it.length <= 180 && !sensitive.containsMatchIn(it) }.orEmpty()
            val categories = JSONArray()
            for (c in page.categories.take(150)) {
                if (text(c.id).isBlank() || text(c.name).isBlank()) continue
                categories.put(JSONObject().put("type_id", c.id).put("type_name", c.name)
                    .put("type_pid", text(c.parent.orEmpty())))
            }
            val items = JSONArray()
            for (film in page.films.take(60)) {
                if (text(film.id).isBlank() || text(film.title).isBlank()) continue
                val poster = HttpUrl.parse(film.poster)?.takeIf {
                    it.username().isEmpty() && it.password().isEmpty() && it.fragment() == null &&
                        !film.poster.contains(Regex("@(Headers|Cookie|Referer|User-Agent)=", RegexOption.IGNORE_CASE))
                }?.let { "catalog-art:" + digest(it.toString()) }.orEmpty()
                items.put(JSONObject().put("vod_id", film.id).put("vod_name", film.title)
                    .put("vod_pic", poster).put("vod_year", text(film.year)).put("type_name", text(film.category))
                    .put("vod_class", text(film.genre)).put("vod_score", text(film.rating)))
            }
            if (items.length() == 0 || text(page.category).isBlank() || text(page.root).isBlank()) return@runCatching
            val bytes = JSONObject().put("class", categories).put("root", page.root).put("category", page.category)
                .put("list", items).toString().toByteArray()
            if (bytes.size > MAX_BYTES) return@runCatching
            synchronized(lock) {
                dir.mkdirs()
                val tmp = File.createTempFile("page-", ".tmp", dir)
                try {
                    tmp.writeBytes(bytes)
                    check(tmp.renameTo(file(page.category)))
                } finally { tmp.delete() }
                dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.forEachIndexed { index, f ->
                    if (index >= 16 || System.currentTimeMillis() - f.lastModified() > TTL) f.delete()
                }
            }
        }
        Unit
    }

    companion object {
        private val lock = Any()
        private const val TTL = 72 * 60 * 60_000L
        private const val MAX_BYTES = 192 * 1024L
        private val sensitive = Regex("://|[?&=]|token|cookie|authorization|password|\\.m3u8|\\.mp4|[\\r\\n]", RegexOption.IGNORE_CASE)
        fun clear(dir: File) = synchronized(lock) { !dir.exists() || dir.deleteRecursively() }
    }
}
