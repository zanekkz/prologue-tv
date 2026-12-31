package dev.prologue

import android.os.SystemClock
import android.util.LruCache
import dev.prologue.model.Film
import dev.prologue.playback.SourceSnapshot
import dev.prologue.ui.StationSearchOutcome
import dev.prologue.ui.collectStationMatches
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.text.Normalizer
import java.util.Locale

/** The same request spelling, cache and station budget for all three entry points. */
internal fun sourceSearchTerms(titles: List<String>): List<String> {
    val original = titles.map(String::trim)
        .filter(String::isNotBlank)
    val variants = original.flatMap { title ->
        val normalized = Normalizer.normalize(title, Normalizer.Form.NFKC)
        listOf(normalized, simplifiedTitle(title),
            normalized.replace(Regex("[·・:–—_]+"), " ").replace(Regex("""\s+"""), " ").trim(),
            normalized.substringBefore(':').trim())
    }
    return (original + variants).filter { it.isNotBlank() }
        .distinctBy { it.lowercase(Locale.ROOT) }.take(12)
}

internal class StationCandidateSearch {
    private data class Key(val snapshot: SourceSnapshot, val term: String)
    private data class Response(val films: List<Film>, val at: Long)
    private val cache = LruCache<Key, Response>(192)
    private val permits = Semaphore(3)

    // The same station's recent raw search results can serve another season.
    // Keep all episode/season titles here; consumers filter for the selected work.
    fun cachedCandidates(snapshot: SourceSnapshot, related: (Film) -> Boolean): List<Film> =
        cache.snapshot().entries.asSequence()
            .filter { (key, response) -> key.snapshot == snapshot &&
                SystemClock.elapsedRealtime() - response.at in 0L until 300_000L }
            .flatMap { it.value.films.asSequence() }
            .filter(related).distinctBy(Film::id).toList()

    suspend fun find(
        snapshot: SourceSnapshot,
        terms: List<String>,
        force: Boolean,
        search: suspend (String) -> List<Film>,
        satisfies: (Film) -> Boolean,
        onMatches: suspend (List<Film>) -> Unit,
    ): StationSearchOutcome<Film> = permits.withPermit {
        collectStationMatches(terms, 18_000L, { term ->
            val key = Key(snapshot, term)
            val cached = cache.get(key)
            if (!force && cached != null && SystemClock.elapsedRealtime() - cached.at <
                if (cached.films.isEmpty()) 12_000L else 300_000L) cached.films
            else {
                search(term).also {
                    currentCoroutineContext().ensureActive()
                    cache.put(key, Response(it, SystemClock.elapsedRealtime()))
                }
            }
        }, satisfies, onMatches, requestBudgetMillis = 4_500L)
    }
}
