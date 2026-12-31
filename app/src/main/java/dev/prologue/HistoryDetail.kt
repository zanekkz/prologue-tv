package dev.prologue

import dev.prologue.model.Film
import dev.prologue.model.FilmDetail
import dev.prologue.playback.WatchRecord

private val storedIdentity = Regex("""(movie|tv):([1-9][0-9]*)(?::s([1-9][0-9]*))?""")

internal fun WatchRecord.historyWork(): TmdbWork? {
    val (kind, raw, season) = storedIdentity.matchEntire(tmdbKey)?.destructured ?: return null
    if (kind == "movie" && season.isNotEmpty()) return null
    val id = TmdbId(kind, raw.toIntOrNull() ?: return null)
    val name = if (kind == "tv") parseMatchTitle(title).base.ifBlank { title } else title
    val film = Film("tmdb:$kind:$raw", name, "", "", "", year, genre, category)
    return TmdbWork(id, film, name, null, null, emptySet())
}

// Never apply the saved offset to an ambiguous line, another film or another season.
internal fun WatchRecord.resumeSelection(data: FilmDetail): Pair<Int, Int>? {
    if (data.sourceId.isNotBlank() && data.sourceId != filmId) return null
    val season = tmdbKey.substringAfter(":s", "").toIntOrNull() ?: parseMatchTitle(title).season
    val actual = parseMatchTitle(data.sourceTitle).season
    if (actual != null && season != null && actual != season) return null
    val route = data.lines.indices.singleOrNull { data.lines[it].flag == line } ?: return null
    val items = data.lines[route].episodes
    val exact = items.indices.filter { episodeId.isNotBlank() && items[it].id == episodeId }
    val index = if (exact.isNotEmpty()) exact.singleOrNull()
        else items.indices.singleOrNull { episode.isNotBlank() && items[it].title == episode }
    return index?.let { route to it }
}
