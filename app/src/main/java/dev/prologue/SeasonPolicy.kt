package dev.prologue

internal data class TvSeason(val number: Int, val name: String, val year: String, val episodeCount: Int = 0)

internal fun regularSeasons(entries: List<TvSeason>) =
    entries.filter { it.number > 0 }.distinctBy { it.number }.sortedBy { it.number }

internal fun seasonQueries(title: String, original: String, number: Int?, seasonName: String, aliases: List<String> = emptyList()): List<String> {
    val base = parseMatchTitle(title).base
    val native = parseMatchTitle(original).base
    if (number == null) return sourceSearchTerms(listOf(base, native) + aliases)
    if (number <= 0 || base.isBlank()) return emptyList()
    val suffix = number.toString().padStart(2, '0')
    val label = seasonName.trim().takeUnless {
        it.matches(Regex("""第\s*[0-9一二三四五六七八九十]+\s*季|season\s*\d+""", RegexOption.IGNORE_CASE))
    }
    val chinese = (if (number in 1..10) "一二三四五六七八九十"[number - 1].toString() else number.toString())
    return sourceSearchTerms(listOfNotNull(
        base, "$base 第${number}季", label?.takeIf(String::isNotBlank)?.let { "$base $it" },
        "$base S$suffix", "$base 第${chinese}季", "${base}第${chinese}季", "${base}第${number}季",
        native.takeIf(String::isNotBlank)?.let { "$it Season $number" },
        native.takeIf(String::isNotBlank)?.let { "$it S$suffix" },
        native.takeIf(String::isNotBlank),
    ) + aliases.map { parseMatchTitle(it).base }.filter(String::isNotBlank).take(2)
        .flatMap { listOf("$it S$suffix", it) })
}

// Provider year/type never determine which season is accepted. Bare series
// titles can seed season one, but an unlabelled result cannot prove a later season.
internal fun seasonMatches(target: Int?, listTitle: MatchTitle, detailTitle: MatchTitle): Boolean {
    val seasons = listOfNotNull(listTitle.season, detailTitle.season).distinct()
    if (seasons.any { it <= 0 || it != target }) return false
    return target == null || target == 1 || seasons.isNotEmpty()
}

/** An exact series + TMDB chapter is evidence only for that season. Bare chapter names never qualify. */
internal fun seasonTitle(raw: String, series: Set<String>, number: Int?, chapter: String): MatchTitle? {
    val parsed = parseMatchTitle(raw)
    if (parsed.season != null && parsed.season != number) return null
    if (parsed.key in series) return parsed
    if (number == null || number <= 0 || chapter.isBlank()) {
        return parsed.takeIf { titleMatchScore(it.key, series) > 0 }
    }
    val suffix = matchTitleKey(chapter)
    if (suffix.isNotBlank() && series.any { it.isNotBlank() && parsed.key == it + suffix })
        return parsed.copy(season = number)
    return parsed.takeIf { titleMatchScore(it.key, series) > 0 }
}

internal fun TvSeason.displayName(): String {
    val prefix = "第${number}季"
    val clean = name.trim()
    return when {
        clean.isBlank() -> prefix
        clean.replace(" ", "").startsWith(prefix) -> clean
        else -> "$prefix · $clean"
    }
}


private val englishEpisodeSeason = Regex("""^\s*(?:S(\d{1,3})\s*[- .]?\s*E\s*\d+|Season\s+(\d{1,3})\s*[- .:]?\s*(?:Episode|E)\s*\d+)""", RegexOption.IGNORE_CASE)
private val chineseEpisodeSeason = Regex("""^\s*第\s*([0-9一二三四五六七八九十两兩]+)\s*季[\s:：·-]*(?:第\s*)?[0-9一二三四五六七八九十]+\s*[集话話]""")

internal fun episodeSeason(title: String): Int? =
    englishEpisodeSeason.find(title)?.groupValues?.drop(1)?.firstOrNull(String::isNotEmpty)?.toIntOrNull()
        ?: chineseEpisodeSeason.find(title)?.groupValues?.get(1)?.let { it.toIntOrNull() ?: chineseSeason(it) }
