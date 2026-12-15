package dev.prologue

import androidx.compose.runtime.*
import dev.prologue.model.Film
import dev.prologue.model.Site
import dev.prologue.playback.SourceSnapshot
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class SeasonWork(val title: String, val work: TmdbWork?, val sourceYear: String)
internal data class SeasonResource(val site: Site, val snapshot: SourceSnapshot, val film: Film) {
    val key get() = snapshot.id to film.id
    val section: String
        get() {
            val parsed = parseMatchTitle(film.title)
            val year = parsed.taggedYear?.toString() ?: matchYear.find(film.year)?.value
            return listOfNotNull(parsed.season?.let { "第${it}季" } ?: "未标注季数", year).joinToString(" · ")
        }
}

internal class SeasonDiscovery {
    private companion object {
        const val BatchSize = 8
    }

    val positions = mutableMapOf<Pair<String, String>, Pair<String, String>>()
    var resources by mutableStateOf(emptyList<SeasonResource>())
        private set
    private val finished = mutableStateMapOf<String, Boolean>()
    var limit by mutableIntStateOf(BatchSize)
        private set
    var running by mutableStateOf(false)
        private set
    val completed get() = finished.size
    val failures get() = finished.values.count { !it }

    fun include(items: List<SeasonResource>) {
        resources = (resources + items).distinctBy { it.key }
    }

    fun more(total: Int) {
        limit = (limit + BatchSize).coerceAtMost(total)
    }

    suspend fun discover(
        work: SeasonWork,
        sites: List<Pair<Site, SourceSnapshot>>,
        getAliases: suspend (TmdbWork) -> List<String>,
        search: suspend (SourceSnapshot, List<String>) -> List<Film>,
    ) {
        val targets = sites.take(limit).filter { (_, snapshot) -> snapshot.id !in finished }
        if (targets.isEmpty()) return
        running = true
        try {
            val aliases = work.work?.let {
                try {
                    withTimeoutOrNull(2_500) { getAliases(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }.orEmpty()
            val titles = (listOf(work.title, work.work?.originalTitle.orEmpty()) + aliases)
                .map { parseMatchTitle(it).base }.filter(String::isNotBlank).distinct()
            val keys = titles.map(::matchTitleKey).toSet()
            val queries = (titles.take(3) + aliases.take(2)).distinct().take(4)
            if (queries.isEmpty()) return
            val permits = Semaphore(2)
            coroutineScope {
                targets.map { (site, snapshot) ->
                    launch {
                        permits.withPermit {
                            val films = try {
                                withTimeoutOrNull(10_000) { search(snapshot, queries) }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (films != null) include(films.filter { film ->
                                val parsed = parseMatchTitle(film.title)
                                parsed.key in keys && sourceKind(film.category) != "movie"
                            }.map { SeasonResource(site, snapshot, it) })
                            finished[snapshot.id] = films != null
                        }
                    }
                }.joinAll()
            }
        } finally {
            running = false
        }
    }
}
