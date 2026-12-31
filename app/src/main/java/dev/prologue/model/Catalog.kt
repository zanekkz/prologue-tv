package dev.prologue.model

import org.json.JSONObject

data class Site(val index: Int, val name: String)

data class Film(
    val id: String,
    val title: String,
    val poster: String,
    val backdrop: String,
    val summary: String,
    val year: String,
    val genre: String,
    val category: String,
    val rating: String = "",
    val updated: String = "",
    val playable: Boolean = false,
    private val storedSearchNames: List<String>? = null,
    val premiere: String? = null,
    val remarks: String? = null,
) {
    // Older Gson snapshots predate aliases and leave the stored field null.
    internal val searchNames: List<String> get() = storedSearchNames.orEmpty()

    companion object {
        fun fromJson(json: JSONObject) = Film(
            id = json.getString("vod_id"),
            title = json.field("vod_name"),
            poster = json.field("vod_pic"),
            backdrop = json.landscape(),
            summary = json.summary(),
            year = json.field("vod_year"),
            premiere = json.field("vod_pubdate").ifBlank { json.field("vod_release_date") },
            genre = json.field("vod_class"),
            category = json.field("type_name"),
            rating = json.field("vod_score"),
            remarks = json.field("vod_remarks").ifBlank { null },
            updated = json.field("vod_time").ifBlank { json.field("vod_time_add") },
            playable = json.field("vod_play_url").contains('$'),
            storedSearchNames = buildList {
                json.optJSONArray("vod_aliases")?.let { aliases ->
                    for (index in 0 until aliases.length()) add(aliases.optString(index))
                }
                addAll(json.field("vod_sub").split('/', '、', ',', '，', '|'))
                add(json.field("vod_original_name"))
            }.map(String::trim).filter(String::isNotEmpty).distinct(),
        )
    }
}

private fun JSONObject.field(key: String) = if (isNull(key)) "" else optString(key).trim()

private fun JSONObject.landscape() =
    field("vod_pic_slide").ifBlank { field("vod_pic_screenshot") }

private val summaryWhitespace = Regex("\\s+")

private fun JSONObject.summary(): String {
    val content = field("vod_content")
    if (content.isEmpty()) return content
    val plain = if ('<' in content || '&' in content || content.any { it < ' ' }) {
        android.text.Html.fromHtml(content).toString()
    } else content
    return plain.replace(summaryWhitespace, " ").trim()
}

data class Episode(val title: String, val id: String)
data class Line(
    val flag: String,
    val episodes: List<Episode>,
    val sourceFilmId: String? = null,
    val label: String = flag,
)

data class FilmDetail(
    val lines: List<Line>,
    val summary: String,
    val backdrop: String,
    val year: String,
    val genre: String,
    val sourceBackdrop: String,
    val category: String,
    val sourceId: String = "",
    val sourceTitle: String = "",
) {
    companion object {
        fun fromJson(json: JSONObject): FilmDetail {
            val groups = json.optString("vod_play_url").split("$$$")
            val lines = json.optString("vod_play_from").split("$$$").mapIndexed { index, flag ->
                val episodes = groups.getOrElse(index) { "" }.split('#')
                    .filter { it.contains('$') }
                    .map { Episode(it.substringBefore('$'), it.substringAfter('$')) }
                Line(flag, episodes)
            }
            return FilmDetail(
                lines, json.summary(), json.landscape().ifBlank { json.field("vod_pic") },
                year = json.field("vod_year"),
                genre = json.field("vod_class").ifBlank { json.field("type_name") },
                sourceBackdrop = json.landscape(),
                category = json.field("type_name"),
                sourceId = json.field("vod_id"),
                sourceTitle = json.field("vod_name"),
            )
        }
    }
}
