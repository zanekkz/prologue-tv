package dev.prologue.ui

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.prologue.TmdbImage
import dev.prologue.TmdbImageSize
import dev.prologue.BuildConfig
import dev.prologue.TmdbArtwork
import dev.prologue.TmdbWork
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import dev.prologue.artworkQuery
import dev.prologue.simplifiedTitle
import dev.prologue.model.Film
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class ArtworkOrigin { Tmdb, Source, Poster }
internal data class HeroImage(
    val bitmap: Bitmap, val origin: ArtworkOrigin, val mayContainText: Boolean = false,
    val tmdbImage: TmdbImage? = null,
)
internal data class HomeSlide(
    val film: Film,
    val image: HeroImage? = null,
    val logo: Bitmap? = null,
    val slot: Int = 0,
    val count: Int = 1,
    val work: TmdbWork? = null,
    val displayTitle: String = film.title,
)

private suspend fun prepareSlide(film: Film, work: TmdbWork?, tmdb: TmdbArtwork): HomeSlide = coroutineScope {
    val artwork = async { withTimeoutOrNull(5_500) {
        if (work == null) tmdb.images(film.artworkQuery) else tmdb.images(work, home = true)
    } }
    val image = async {
        val source = if (work == null) withTimeoutOrNull(3_000) {
            ArtworkCache.load(film.backdrop, 1280, landscape = true)
        } else null
        if (source != null) return@async HeroImage(source, ArtworkOrigin.Source)
        val cached = work?.backdrop?.let { path ->
            val bitmap = ArtworkCache.memory(path, 1280)
                ?: ArtworkCache.load(path.directUrl, 1280, landscape = true, diskOnly = true)
                ?: ArtworkCache.load(path.proxyUrl, 1280, landscape = true, diskOnly = true)
            bitmap?.let { HeroImage(it, ArtworkOrigin.Tmdb, tmdbImage = path) }
        }
        if (cached != null) return@async cached
        val candidates = (if (work == null) artwork.await() else withTimeoutOrNull(1200) { artwork.await() })
            ?.heroes.orEmpty()
        val backdrop = withTimeoutOrNull(8_000) {
            for (hero in candidates.sortedBy { it.mayContainText }.take(3)) {
                val bitmap = ArtworkCache.loadTmdb(hero.image, 1280, home = true) ?: continue
                return@withTimeoutOrNull HeroImage(bitmap, ArtworkOrigin.Tmdb, hero.mayContainText, hero.image)
            }
            work?.backdrop?.let { image ->
                ArtworkCache.loadTmdb(image, 1280, home = true)?.let { HeroImage(it, ArtworkOrigin.Tmdb, tmdbImage = image) }
            }
        }
        backdrop ?: if (work == null) withTimeoutOrNull(3_000) {
            ArtworkCache.load(film.poster, 640)?.let { HeroImage(it, ArtworkOrigin.Poster) }
        } else null
    }
    val background = image.await()
    artwork.cancel()
    val title = work?.let { tmdb.cachedDetailMetadata(it.id)?.title }?.takeIf { it.isNotBlank() } ?: film.title
    val displayTitle = if (work?.originalLanguage == "ja" && title == work.originalTitle) title
        else withContext(Dispatchers.Default) { simplifiedTitle(title) }
    HomeSlide(film, background, work = work, displayTitle = displayTitle)
}

internal suspend fun prepareHeroFirst(work: TmdbWork, tmdb: TmdbArtwork): Boolean =
    prepareSlide(work.film, work, tmdb).image != null

/** Holds the visible slide while preparing the next candidate. */
@Composable
internal fun rememberHomeSlide(films: List<Film>, tmdb: TmdbArtwork, visible: Boolean, ready: Boolean, works: Map<String, TmdbWork>, limit: Int, allowBackground: Boolean = true): Pair<HomeSlide?, (Int) -> Unit> {
    val backgroundAllowed = androidx.compose.runtime.rememberUpdatedState(allowBackground)
    val candidates = remember(films, limit) { films.asSequence().filter { it.id.isNotBlank() && it.title.isNotBlank() }
        .distinctBy { it.id }.take(limit).toList() }
    var current by remember { mutableStateOf(candidates.firstOrNull()?.let { HomeSlide(it, count = candidates.size) }) }
    var initialized by remember(candidates) { mutableStateOf(false) }
    var nextIndex by remember(candidates) { mutableIntStateOf(if (candidates.size > 1) 1 else 0) }
    var requestedSlot by remember(candidates) { mutableStateOf<Int?>(null) }
    var requestVersion by remember(candidates) { mutableIntStateOf(0) }
    val prepared = remember(candidates, works, tmdb.credentialRevision) { mutableMapOf<Int, HomeSlide>() }
    suspend fun prepare(slot: Int): HomeSlide = prepared[slot] ?: prepareSlide(
        candidates[slot], works[candidates[slot].id], tmdb,
    ).copy(slot = slot, count = candidates.size).also { prepared[slot] = it }
    LaunchedEffect(candidates, works, tmdb.credentialRevision, visible, ready, requestVersion) {
        if (candidates.isEmpty()) {
            current = null
            return@LaunchedEffect
        }
        if (!visible || !ready) {
            prepared.clear()
            return@LaunchedEffect
        }
        val requested = requestedSlot
        if (!initialized || requested != null && requested != current?.slot) {
            val slot = requested ?: 0
            val slide = prepare(slot)
            if (slide.image != null || current?.image == null) current = slide
            nextIndex = (slot + 1) % candidates.size
            prepared.keys.retainAll(setOf(slot, nextIndex, (slot - 1 + candidates.size) % candidates.size))
            initialized = true
            if (BuildConfig.DEBUG) Log.d("PrologueHero", "shown id=${slide.film.id} art=${slide.image?.origin}")
        }
        requestedSlot = null
        if (candidates.size < 2) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { backgroundAllowed.value }.first { it }
        while (true) {
            val started = SystemClock.elapsedRealtime()
            val next = prepare(nextIndex)
            if (BuildConfig.DEBUG) Log.d("PrologueHero", "prepared id=${next.film.id} art=${next.image?.origin}")
            delay((9_000 - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(0))
            nextIndex = (nextIndex + 1) % candidates.size
            val oldSlot = current?.slot
            prepared.keys.retainAll(setOf(next.slot, nextIndex, oldSlot))
            if (next.film.id == current?.film?.id || (next.image == null && current?.image != null)) continue
            current = next
            if (BuildConfig.DEBUG) Log.d("PrologueHero", "shown id=${next.film.id} art=${next.image?.origin}")
        }
    }
    val screenWidth = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    // Reserve high-resolution decoding for the displayed slide, keeping preloads at w1280.
    val target = ((screenWidth + 127) / 128 * 128).coerceAtMost(1920)
    val preview = current?.image
    val original = preview?.tmdbImage?.copy(size = TmdbImageSize.HeroOriginal)
    val highResolution by androidx.compose.runtime.key(preview, target) {
        produceState<HeroImage?>(null, visible, allowBackground) {
        if (allowBackground && value == null && visible && preview != null && original != null && target > 1280 && target > preview.bitmap.width) {
            val started = SystemClock.elapsedRealtime()
            val upgraded = withTimeoutOrNull(8_000) { ArtworkCache.loadTmdb(original, target, home = true) }
            if (upgraded != null && upgraded.width > preview.bitmap.width && upgraded.height >= preview.bitmap.height) {
                value = preview.copy(bitmap = upgraded)
                if (BuildConfig.DEBUG) Log.d("PrologueHeroHD",
                    "id=${current?.film?.id} path=${original.path} " +
                        "${preview.bitmap.width}x${preview.bitmap.height} -> ${upgraded.width}x${upgraded.height} " +
                        "bytes=${upgraded.allocationByteCount} elapsed=${SystemClock.elapsedRealtime() - started}ms")
            }
        }
    }
        }
    val active = current
    // The backdrop can come straight from disk while logo metadata or pixels
    // still need the network. Tie the load to the visible film, not the backdrop.
    val logo by key(active?.film?.id, active?.work?.id, tmdb.credentialRevision) {
        produceState<Bitmap?>(null, visible, ready) {
            if (!visible || !ready || active == null || value != null) return@produceState
            val started = SystemClock.elapsedRealtime()
            val artwork = withTimeoutOrNull(5_500) {
                val work = active.work
                if (work == null) tmdb.images(active.film.artworkQuery, home = true)
                else tmdb.images(work, home = true)
            }
            for (candidate in artwork?.heroLogos.orEmpty()) {
                val bitmap = ArtworkCache.loadTmdb(candidate, 500, home = true) ?: continue
                value = bitmap
                if (BuildConfig.DEBUG) Log.d("PrologueHeroLogo",
                    "shown id=${active.film.id} path=${candidate.path} elapsed=${SystemClock.elapsedRealtime() - started}ms")
                break
            }
            if (BuildConfig.DEBUG && value == null) Log.d("PrologueHeroLogo", "text id=${active.film.id}")
        }
    }
    val displayed = active?.let { slide ->
        val upgrade = highResolution?.takeIf { it.tmdbImage == slide.image?.tmdbImage }
        slide.copy(image = upgrade ?: slide.image, logo = logo)
    }
    return (displayed ?: candidates.firstOrNull()?.let {
        HomeSlide(it, count = candidates.size, work = works[it.id])
    }) to { direction ->
        if (visible && ready && candidates.size > 1) {
            val from = (requestedSlot ?: current?.slot ?: 0).coerceIn(candidates.indices)
            requestedSlot = (from + direction + candidates.size) % candidates.size
            requestVersion++
        }
    }
}
