package dev.prologue.v2.ui

import dev.prologue.v2.model.Film
import dev.prologue.v2.matchYear
import dev.prologue.v2.parseMatchTitle
import dev.prologue.v2.simplifiedTitle
import java.text.Normalizer

private val trailingSearchYear = Regex("""\s+((?:19|20)[0-9]{2})$""")

internal class SearchQuery(input: String) {
    private val normalized = Normalizer.normalize(input.trim(), Normalizer.Form.NFKC)
        .replace(Regex("""\s+"""), " ")
    private val trailingYear = trailingSearchYear.find(normalized)
    private val title = parseMatchTitle(trailingYear?.let { normalized.substring(0, it.range.first) } ?: normalized)
    val year = trailingYear?.groupValues?.get(1)?.toIntOrNull() ?: title.taggedYear
    private val canonical = title.key
    private val seasonTitle = if (title.season != null) {
        trailingYear?.let { normalized.substring(0, it.range.first) }
            ?: normalized.replace(Regex("""\s*[\[(](?:19|20)[0-9]{2}[\])]$"""), "")
    } else ""
    val requests = listOf(seasonTitle, title.base, simplifiedTitle(title.base))
        .filter(String::isNotBlank).distinct()

    fun satisfies(film: Film): Boolean = film.id.isNotBlank() && film.title.isNotBlank() &&
        (title.season == null || parseMatchTitle(film.title).season == title.season)

    // Each station arrival reorders the accumulated list for this query.
    private val scores = java.util.IdentityHashMap<Film, Int>()

    fun rank(results: List<SourceSearchResult>): List<SourceSearchResult> = results
        .asSequence()
        .filter { it.film.id.isNotBlank() && it.film.title.isNotBlank() }
        .distinctBy { it.key }
        .map { result ->
            result to scores.getOrPut(result.film) { score(result.film) }
        }
        .sortedByDescending { it.second }
        .map { it.first }
        .toList()

    private fun score(film: Film): Int {
        val parsed = parseMatchTitle(film.title)
        val resultYear = matchYear.find(film.year)?.value?.toIntOrNull() ?: parsed.taggedYear
        val relevance = (sequenceOf(parsed.key) + film.searchNames.asSequence().map { parseMatchTitle(it).key })
            .maxOf { key ->
                when {
                    canonical.isEmpty() -> 0
                    key == canonical -> 100
                    key.startsWith(canonical) -> 65
                    canonical in key -> 45
                    else -> 0 // Keep provider results for pinyin and aliases missing from its metadata.
                }
            }
        val yearScore = if (year == null) 0 else when (resultYear) { year -> 30; null -> 0; else -> -30 }
        val seasonScore = if (title.season == null) 0 else when (parsed.season) {
            title.season -> 35
            null -> 0
            else -> -35
        }
        return relevance + yearScore + seasonScore
    }
}
