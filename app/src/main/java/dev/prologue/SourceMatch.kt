package dev.prologue

import dev.prologue.model.Film
import dev.prologue.model.FilmDetail

internal object SourceMatch {
    data class Found(val film: Film, val detail: FilmDetail, val titleScore: Int = 100) {
        val priority get() = stationPlaybackPriority(titleScore, detail)
    }
}

/** Use the same name relevance as Search. Provider years and categories are not evidence. */
internal class FeaturedIdentity(private val work: TmdbWork, aliases: List<String>) {
    val names = (listOf(work.film.title, work.originalTitle) + aliases)
        .map { parseMatchTitle(it).base.trim() }.filter(String::isNotBlank).distinct().take(10)
    private val keys = names.map(::matchTitleKey).toSet()

    private fun titleScore(title: String): Int {
        val parsed = parseMatchTitle(title).key
        // A provider sometimes appends a release year without delimiters.
        // Ignore it for matching rather than comparing it to TMDB.
        val withoutYear = parsed.takeLast(4).toIntOrNull()
            ?.takeIf { it in 1900..2099 && parsed.dropLast(4) in keys }
            ?.let { parsed.dropLast(4) }
        return titleMatchScore(withoutYear ?: parsed, keys)
    }

    fun rank(film: Film): Int = (sequenceOf(film.title) + film.searchNames.asSequence())
        .maxOf(::titleScore)

    fun related(film: Film): Boolean = film.id.isNotBlank() && film.title.isNotBlank() && rank(film) > 0

    fun displayable(film: Film): Boolean {
        val season = parseMatchTitle(film.title).season
        return related(film) && (season == null || work.id.kind == "tv" && season == 1)
    }

    fun mayVerify(film: Film): Boolean = displayable(film)

    fun verifies(film: Film, detail: FilmDetail): Boolean = playableDetail(film, detail) != null

    fun playableDetail(film: Film, detail: FilmDetail): FilmDetail? {
        // The search result title is the identity selected by the user.
        // Detail responses may use a different title or normalized ID.
        if (!mayVerify(film)) return null
        val seasons = listOfNotNull(parseMatchTitle(film.title).season, parseMatchTitle(detail.sourceTitle).season)
        if (seasons.any { work.id.kind != "tv" || it != 1 }) return null
        val lines = detail.lines.filter { it.episodes.isNotEmpty() }
        if (lines.isEmpty()) return null
        if (work.id.kind == "movie") return detail.copy(lines = lines)
        val first = lines.mapNotNull { line ->
            val marked = line.episodes.filter { episodeSeason(it.title) == 1 }
            val episodes = if (marked.isNotEmpty()) marked else line.episodes.filter { episodeSeason(it.title) == null }
            line.copy(episodes = episodes).takeIf { it.episodes.isNotEmpty() }
        }
        return detail.copy(lines = first).takeIf { first.isNotEmpty() }
    }
}
