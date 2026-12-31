package dev.prologue

import androidx.compose.runtime.*
import dev.prologue.model.Film
import dev.prologue.model.FilmDetail
import dev.prologue.model.Site
import dev.prologue.playback.SourceSnapshot
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SeasonWork(
    val title: String, val work: TmdbWork?, val sourceYear: String, val number: Int?,
    val tmdb: TmdbId? = work?.id, val seasonName: String = "",
    val expectedEpisodes: Int = 0, val aliases: List<String> = emptyList(),
) {
    private val seriesKeys by lazy {
        (listOf(title, work?.film?.title.orEmpty(), work?.originalTitle.orEmpty()) + aliases)
            .map { parseMatchTitle(it).key }.filter(String::isNotBlank).toSet()
    }
    fun rank(film: Film): Int = titleMatchScore(parseMatchTitle(film.title).key, seriesKeys).let { score ->
        val chapter = matchTitleKey(seasonName)
        if (chapter.isNotBlank() && seriesKeys.any { parseMatchTitle(film.title).key == it + chapter }) 100 else score
    }

    fun related(film: Film): Boolean = film.id.isNotBlank() &&
        seasonTitle(film.title, seriesKeys, number, seasonName) != null

    fun displayableFromListing(film: Film): Boolean = related(film) &&
        (number == null || number == 1 || seasonTitle(film.title, seriesKeys, number, seasonName)?.season == number)

    fun accepts(film: Film, detail: FilmDetail?): Boolean =
        if (detail == null) related(film) else resolve(film, detail)?.confirmed == true

    fun resolve(film: Film, detail: FilmDetail): SeasonResolution? {
        if (!related(film)) return null
        val listed = seasonTitle(film.title, seriesKeys, number, seasonName) ?: return null
        val actualRaw = parseMatchTitle(detail.sourceTitle)
        if (actualRaw.season != null && actualRaw.season != number) return null
        val actual = seasonTitle(detail.sourceTitle, seriesKeys, number, seasonName) ?: parseMatchTitle("")
        val lines = detail.lines.filter { it.episodes.isNotEmpty() }
        if (lines.isEmpty()) return null
        if (number != null && lines.any { line -> line.episodes.any { episodeSeason(it.title) != null } }) {
            val marked = lines.mapNotNull { line ->
                val episodes = line.episodes.filter { episodeSeason(it.title) == number }
                line.copy(episodes = episodes).takeIf { it.episodes.isNotEmpty() }
            }
            if (marked.isEmpty()) return null
            return SeasonResolution(detail.copy(lines = marked), true)
        }
        // Do not infer a later season from a bare title. Explicit season names
        // or labelled episode titles suffice regardless of provider metadata.
        return SeasonResolution(detail.copy(lines = lines), seasonMatches(number, listed, actual))
    }

    val key: String get() = (tmdb?.let { "${it.kind}:${it.id}" } ?: matchTitleKey(title)) +
        "/season/$number"
}

internal data class SeasonResolution(val detail: FilmDetail, val confirmed: Boolean)
internal data class SeasonResource(val site: Site, val snapshot: SourceSnapshot, val film: Film,
    val confirmed: Boolean = true, val aliases: List<String> = emptyList(), val ready: Boolean = true,
    val playable: FilmDetail? = null, val titleScore: Int = 100) {
    val key get() = snapshot.id to film.id
    val priority get() = stationPlaybackPriority(titleScore, playable)
}

internal class SeasonDiscovery {
    val positions = mutableMapOf<Pair<String, String>, Pair<String, String>>()
    var resources by mutableStateOf(emptyList<SeasonResource>())
        private set
    private val finished = mutableSetOf<String>()
    var pendingRanks by mutableStateOf(emptySet<Int>())
        private set
    private val searchLock = Mutex()
    var attempt by mutableIntStateOf(0)
        private set
    var searched by mutableStateOf(false)
        private set
    var running by mutableStateOf(false)
        private set
    var incomplete by mutableStateOf(false)
        private set

    fun include(items: List<SeasonResource>) {
        val ordered = resources.associateByTo(linkedMapOf(), SeasonResource::key)
        for (item in items) {
            val previous = ordered[item.key]
            if (previous == null || item.ready && !previous.ready ||
                item.ready == previous.ready && (!previous.confirmed || item.confirmed)) ordered[item.key] = item
        }
        resources = ordered.values.sortedWith(compareByDescending<SeasonResource> { it.priority }.thenBy { it.site.index })
    }

    fun retry() {
        searched = false
        attempt++
    }

    suspend fun discover(
        sites: List<Pair<Site, SourceSnapshot>>,
        search: suspend (Site, SourceSnapshot, (SeasonResource) -> Unit) -> Boolean,
    ) = searchLock.withLock {
        val targets = sites.filter { (_, snapshot) -> snapshot.id !in finished }
        if (targets.isEmpty()) {
            searched = true
            return@withLock
        }
        running = true
        pendingRanks = targets.map { it.first.index }.toSet()
        incomplete = false
        try {
            coroutineScope {
                targets.map { (site, snapshot) ->
                    launch {
                        val complete = try { search(site, snapshot) { include(listOf(it)) } }
                        catch (error: CancellationException) { throw error }
                        catch (_: Exception) { false }
                        if (complete) finished.add(snapshot.id) else incomplete = true
                        pendingRanks = pendingRanks - site.index
                    }
                }.joinAll()
            }
            searched = true
        } finally {
            running = false
            pendingRanks = emptySet()
        }
    }
}
