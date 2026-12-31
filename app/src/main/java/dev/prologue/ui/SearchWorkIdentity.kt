package dev.prologue.ui

import dev.prologue.matchYear
import dev.prologue.parseMatchTitle

/** Only merge variants when title, kind, and year agree. Series also need an explicit season. */
internal fun searchWorkKey(title: String, year: String, category: String): String? {
    val parsed = parseMatchTitle(title)
    if (parsed.key.isEmpty()) return null
    val years = matchYear.findAll(year).map { it.value.toInt() }.distinct().toList()
    if (years.size > 1) return null
    val suppliedYear = years.singleOrNull()
    if (suppliedYear != null && parsed.taggedYear != null && suppliedYear != parsed.taggedYear) return null
    val releaseYear = suppliedYear ?: parsed.taggedYear ?: return null
    val movie = "电影" in category || category.endsWith("片")
    val series = "剧" in category || "动漫" in category || "动画" in category
    val season = parsed.season?.takeIf { it > 0 }
    val kind = when {
        movie && !series && parsed.season == null -> "movie"
        series && !movie && season != null -> "series:$season"
        else -> return null
    }
    return "work:$kind:$releaseYear:${parsed.key}"
}
