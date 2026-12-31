package dev.prologue.ui

import dev.prologue.model.Film
import dev.prologue.matchYear
import dev.prologue.parseMatchTitle
import dev.prologue.sourceSearchTerms
import dev.prologue.titleMatchScore
import java.text.Normalizer

private val trailingSearchYear = Regex("""\s+((?:19|20)[0-9]{2})$""")

internal class SearchQuery(input: String, aliases: List<String> = emptyList()) {
    private val normalized = Normalizer.normalize(input.trim(), Normalizer.Form.NFKC)
        .replace(Regex("""\s+"""), " ")
    private val trailingYear = trailingSearchYear.find(normalized)
    private val title = parseMatchTitle(trailingYear?.let { normalized.substring(0, it.range.first) } ?: normalized)
    val year = trailingYear?.groupValues?.get(1)?.toIntOrNull() ?: title.taggedYear
    private val canonical = title.key
    private val aliasKeys = aliases.map { parseMatchTitle(it).key }.filter(String::isNotBlank).toSet()
    private val seasonTitle = if (title.season != null) {
        trailingYear?.let { normalized.substring(0, it.range.first) }
            ?: normalized.replace(Regex("""\s*[\[(](?:19|20)[0-9]{2}[\])]$"""), "")
    } else ""
    val requests = sourceSearchTerms(listOf(seasonTitle, title.base) + aliases)

    fun satisfies(film: Film): Boolean = aliasKeys.isEmpty() && film.id.isNotBlank() && film.title.isNotBlank() &&
        parseMatchTitle(film.title).let { found ->
            found.key == canonical && (title.season == null || found.season == title.season) &&
                (year == null || (matchYear.find(film.year)?.value?.toIntOrNull() ?: found.taggedYear) == year)
        }

    // Each station arrival reorders the accumulated list for this query.
    private data class Rank(val score: Int, val title: String, val season: Int?, val year: Int?)
    private val scores = java.util.IdentityHashMap<Film, Rank>()

    fun rank(results: List<SourceSearchResult>): List<SourceSearchResult> = results
        .asSequence()
        .filter { it.film.id.isNotBlank() && it.film.title.isNotBlank() }
        .distinctBy { it.sourceKey }
        .map { result ->
            result to scores.getOrPut(result.film) { score(result.film) }
        }
        // Keep equivalent versions adjacent while retaining station priority within each group.
        .groupBy({ it.second }, { it.first })
        .entries.sortedByDescending { it.key.score }
        .flatMap { it.value }
        .map { result -> result.copy(groupKey = groupKeys.getOrPut(result.film) {
            searchWorkKey(result.film.title, result.film.year, result.film.category)
        }) }
        .groupBy { it.key }
        .values.map { matches -> matches.first().copy(alternates = matches.drop(1)) }

    private val groupKeys = java.util.IdentityHashMap<Film, String?>()

    private fun score(film: Film): Rank {
        val parsed = parseMatchTitle(film.title)
        val resultYear = matchYear.find(film.year)?.value?.toIntOrNull() ?: parsed.taggedYear
        val relevance = (sequenceOf(parsed.key) + film.searchNames.asSequence().map { parseMatchTitle(it).key })
            .maxOf { key ->
                titleMatchScore(key, aliasKeys + canonical)
            }
        val yearScore = if (year == null) 0 else when (resultYear) { year -> 30; null -> 0; else -> -30 }
        val seasonScore = if (title.season == null) 0 else when (parsed.season) {
            title.season -> 35
            null -> 0
            else -> -35
        }
        return Rank(relevance + yearScore + seasonScore, parsed.key, parsed.season, resultYear)
    }
}
