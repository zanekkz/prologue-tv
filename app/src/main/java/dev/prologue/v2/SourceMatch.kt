package dev.prologue.v2

import android.util.Log
import android.os.SystemClock
import dev.prologue.v2.model.Film
import dev.prologue.v2.model.FilmDetail
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.CancellationException

internal fun Film.matchesSearch(query: String): Boolean = title.contains(query.trim(), ignoreCase = true)

internal sealed interface SourceMatch {
    data class Found(val film: Film, val detail: FilmDetail, val verifiedYear: Boolean = false) : SourceMatch
    data class Choices(val matches: List<Found>) : SourceMatch
    object SearchFailed : SourceMatch
    object NoResults : SourceMatch
    object NoReliableMatch : SourceMatch
}

internal class SourceMatcher(private val work: TmdbWork, private val adapter: SourceAdapter, private val siteName: String) {
    private val queryPunctuation = Regex("[·・：:：–—_-]+")
    private val queryWhitespace = Regex("""\s+""")
    private val titles = linkedMapOf<String, String>()
    private val searched = mutableSetOf<String>()
    private val candidates = linkedMapOf<String, Film>()
    private val details = mutableMapOf<String, FilmDetail>()
    private val evaluated = mutableMapOf<String, Pair<Int, SourceMatch.Found>?>()
    private val titleKeys = linkedSetOf<String>()
    private val failedDetails = mutableSetOf<String>()
    private var requestFailed = false
    private var detailFailed = false
    val hasDetailFailure get() = detailFailed
    private var choices = emptyList<SourceMatch.Found>()

    fun addTitle(name: String, origin: String) {
        val title = name.trim()
        val parsed = parseMatchTitle(title)
        if (parsed.key.isBlank() || parsed.season != null) return
        if (titleKeys.add(parsed.key)) evaluated.clear()
        titles.putIfAbsent(parsed.base, origin)
        val simplified = simplifiedTitle(parsed.base)
        if (simplified != parsed.base) titles.putIfAbsent(simplified, origin)
    }

    fun addAliases(names: List<String>) = names.forEach { addTitle(it, "alias") }

    fun validateCached(film: Film): SourceMatch.Found? {
        val result = evaluate(film)?.second
        trace("cache=${if (result == null) "invalid" else "validated"} candidate=${film.title}")
        return result?.takeIf { it.verifiedYear }
    }

    fun matchLoaded(films: List<Film>): SourceMatch.Found? {
        remember(films.filter { film ->
            val parsed = parseMatchTitle(film.title)
            parsed.key in titleKeys || taggedYear(parsed) != null
        })
        return bestMatch()?.takeIf { it.verifiedYear }
    }

    fun search(): SourceMatch? {
        bestMatch()?.takeIf { it.verifiedYear }?.let { return it }
        confirmedChoices()?.let { return it }
        for ((name, origin) in titles.entries.map { it.key to it.value } + titles.entries.map { (name, origin) ->
            name.replace(queryPunctuation, " ").replace(queryWhitespace, " ").trim() to origin
        }) {
            if (searched.size >= 7) break
            // Keep different spellings as queries: a source may distinguish punctuation or spaces.
            val key = Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            if (key.isBlank() || !searched.add(key)) continue
            val started = SystemClock.elapsedRealtime()
            val result = try {
                adapter.search(name)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                requestFailed = true
                trace("query=$name origin=$origin elapsed=${SystemClock.elapsedRealtime() - started}ms failed=${error.javaClass.simpleName}")
                continue
            }
            trace("query=$name origin=$origin elapsed=${SystemClock.elapsedRealtime() - started}ms count=${result.size} candidates=${result.take(8).map { it.title }}")
            remember(result)
            bestMatch()?.takeIf { it.verifiedYear }?.let { return it }
            confirmedChoices()?.let { return it }
        }
        return null
    }

    // Same-year ties already passed title, type and episode validation. The detail
    // page can display their lines immediately instead of querying every alias.
    private fun confirmedChoices(): SourceMatch.Choices? =
        if (choices.size > 1 && choices.all { it.verifiedYear }) SourceMatch.Choices(choices) else null

    fun failure(): SourceMatch = confirmedChoices() ?: when {
        requestFailed || detailFailed -> SourceMatch.SearchFailed
        choices.size == 1 && choices.single().verifiedYear -> choices.single()
        candidates.isEmpty() -> SourceMatch.NoResults
        else -> SourceMatch.NoReliableMatch
    }

    private fun remember(films: List<Film>) {
        for (film in films) if (film.id.isNotBlank()) candidates.putIfAbsent(film.id, film)
    }

    private fun taggedYear(title: MatchTitle): Int? =
        title.taggedYear ?: title.key.takeLast(4).toIntOrNull()?.takeIf {
            it in 1900..2099 && title.key.dropLast(4) in titleKeys
        }

    private fun evaluate(film: Film): Pair<Int, SourceMatch.Found>? {
        val expectedYear = matchYear.find(work.film.year)?.value?.toInt()
        val title = parseMatchTitle(film.title)
        val explicitYear = taggedYear(title)
        val taggedTitle = explicitYear != null && title.key.dropLast(4) in titleKeys
        if ((title.key !in titleKeys && !taggedTitle) ||
            (title.season != null && (work.id.kind != "tv" || title.season != 1))) {
            return null
        }
        if (explicitYear != null && expectedYear != null && explicitYear != expectedYear) {
            trace("candidate=${film.title} rejected=tagged_year year=$explicitYear")
            return null
        }
        val listYear = matchYear.find(film.year)?.value?.toInt()
        if (listYear != null && expectedYear != null && listYear != expectedYear) {
            trace("candidate=${film.title} rejected=list_year year=$listYear")
            return null
        }
        if (film.id in failedDetails) return null
        val started = SystemClock.elapsedRealtime()
        val detail = details[film.id] ?: try {
            adapter.filmDetail(film.id).also {
                details[film.id] = it
                trace("detail candidate=${film.title} elapsed=${SystemClock.elapsedRealtime() - started}ms lines=${it.lines.size}")
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            failedDetails.add(film.id)
            detailFailed = true
            trace("candidate=${film.title} detail_failed=${error.javaClass.simpleName} elapsed=${SystemClock.elapsedRealtime() - started}ms")
            return null
        }
        val detailYear = matchYear.find(detail.year)?.value?.toInt()
        val year = detailYear ?: listYear ?: explicitYear
        val kind = sourceKind(detail.category) ?: sourceKind(film.category)
        val difference = if (year != null && expectedYear != null) kotlin.math.abs(year - expectedYear) else null
        val returnedTitle = parseMatchTitle(detail.sourceTitle)
        val season = title.season ?: returnedTitle.season
        val rejected = when {
            detail.sourceId.isNotBlank() && detail.sourceId != film.id -> "detail_id"
            returnedTitle.key.isNotEmpty() && returnedTitle.key != title.key &&
                returnedTitle.key !in titleKeys -> "detail_title"
            season != null && (work.id.kind != "tv" || season != 1 || difference != 0) -> "season"
            returnedTitle.season != null && returnedTitle.season != season -> "detail_season"
            taggedYear(returnedTitle)?.let { expectedYear != null && it != expectedYear } == true -> "detail_year_tag"
            sourceKind(film.category)?.let { it != work.id.kind } == true -> "list_type"
            kind != null && kind != work.id.kind -> "type"
            listYear != null && detailYear != null && listYear != detailYear -> "conflicting_year"
            explicitYear != null && year != explicitYear -> "conflicting_title_year"
            difference != null && difference != 0 -> "year"
            detail.lines.none { it.episodes.isNotEmpty() } -> "no_episodes"
            else -> null
        }
        if (rejected != null) {
            trace("candidate=${film.title} rejected=$rejected year=$year type=$kind")
            return null
        }
        val score = (if (difference == 0) 4 else 0) +
            (if (kind == work.id.kind) 2 else 0) - (if (season != null) 1 else 0)
        return score to SourceMatch.Found(film, detail, verifiedYear = difference == 0)
    }

    private fun bestMatch(): SourceMatch.Found? {
        val ranked = candidates.values.mapNotNull { film ->
            if (film.id in evaluated) evaluated[film.id]
            else evaluate(film).also { evaluated[film.id] = it }
        }
        val best = ranked.maxOfOrNull { it.first }
        if (best == null) {
            choices = emptyList()
            return null
        }
        val top = ranked.filter { it.first == best }
        choices = top.map { it.second }
        if (choices.size > 1) trace("ambiguous count=${choices.size}")
        return top.singleOrNull()?.second?.also { match ->
            val year = match.detail.year.ifBlank { match.film.year }
            val kind = sourceKind(match.detail.category) ?: sourceKind(match.film.category)
            trace("selected=${match.film.title} sourceYear=$year tmdbYear=${work.film.year} sourceType=$kind episodes=${match.detail.lines.sumOf { it.episodes.size }}")
        }
    }

    private fun trace(message: String) {
        if (BuildConfig.DEBUG) Log.d("V2SourceMatch", "${work.id.kind}:${work.id.id} site=$siteName $message")
    }
}
