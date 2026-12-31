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
import kotlinx.coroutines.ensureActive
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
    val stack: List<StackCover>? = null,
)

private suspend fun prepareSlide(
    film: Film, work: TmdbWork?, tmdb: TmdbArtwork, manual: Boolean = false,
): HomeSlide = coroutineScope {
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
            bitmap?.let { HeroImage(it, ArtworkOrigin.Tmdb, tmdbImage = path) }
        }
        if (cached != null) return@async cached
        // For an explicit move we know this backdrop already. Do not queue it
        // behind multiple artwork metadata requests or a different film's image.
        if (manual && work?.backdrop != null) {
            val path = work.backdrop
            val bitmap = withTimeoutOrNull(3000) { ArtworkCache.loadTmdb(path, 1280) }
            if (bitmap != null) return@async HeroImage(bitmap, ArtworkOrigin.Tmdb, tmdbImage = path)
        }
        val candidates = (if (work == null) artwork.await() else withTimeoutOrNull(1200) { artwork.await() })
            ?.heroes.orEmpty()
        val backdrop = withTimeoutOrNull(8_000) {
            for (hero in candidates.sortedBy { it.mayContainText }.take(3)) {
                val bitmap = ArtworkCache.loadTmdb(hero.image, 1280) ?: continue
                return@withTimeoutOrNull HeroImage(bitmap, ArtworkOrigin.Tmdb, hero.mayContainText, hero.image)
            }
            work?.backdrop?.let { image ->
                ArtworkCache.loadTmdb(image, 1280)?.let { HeroImage(it, ArtworkOrigin.Tmdb, tmdbImage = image) }
            }
        }
        backdrop ?: if (work == null) withTimeoutOrNull(3_000) {
            ArtworkCache.load(film.poster, 640)?.let { HeroImage(it, ArtworkOrigin.Poster) }
        } else null
    }
    val background = image.await()
    artwork.cancel()
    val cached = work?.let { tmdb.cachedMainlandTitle(it.id) ?: tmdb.cachedDetailMetadata(it.id)?.title }
    val title = displayMovieTitle(cached, film.title, work?.originalTitle)
    val displayTitle = if (title == work?.originalTitle && work.originalLanguage != "zh") title
        else withContext(Dispatchers.Default) { simplifiedTitle(title) }
    HomeSlide(film, background, work = work, displayTitle = displayTitle)
}

internal suspend fun prepareHeroFirst(work: TmdbWork, tmdb: TmdbArtwork): Boolean =
    prepareSlide(work.film, work, tmdb).image != null

/** Holds the visible slide while preparing the next candidate. */
@Composable
internal fun rememberHomeSlide(films: List<Film>, tmdb: TmdbArtwork, visible: Boolean, ready: Boolean, works: Map<String, TmdbWork>, limit: Int, allowBackground: () -> Boolean): Pair<HomeSlide?, (Int) -> Unit> {
    val backgroundAllowed = androidx.compose.runtime.rememberUpdatedState(allowBackground)
    val candidates = remember(films, limit) { films.asSequence().filter { it.id.isNotBlank() && it.title.isNotBlank() }
        .distinctBy { it.id }.take(limit).toList() }
    fun immediate(slot: Int): HomeSlide {
        val film = candidates[slot]
        val work = works[film.id]
        val image = work?.backdrop?.let { path ->
            ArtworkCache.memory(path, 1280)?.let { HeroImage(it, ArtworkOrigin.Tmdb, tmdbImage = path) }
        }
        return HomeSlide(film, image = image, slot = slot, count = candidates.size, work = work)
    }
    var current by remember(candidates) { mutableStateOf(if (candidates.isEmpty()) null else immediate(0)) }
    var initialized by remember(candidates) { mutableStateOf(false) }
    var nextIndex by remember(candidates) { mutableIntStateOf(if (candidates.size > 1) 1 else 0) }
    var requestedSlot by remember(candidates) { mutableStateOf<Int?>(null) }
    var requestVersion by remember(candidates) { mutableIntStateOf(0) }
    val prepared = remember(candidates, works, tmdb.credentialRevision) { mutableMapOf<Int, HomeSlide>() }
    suspend fun prepare(slot: Int, manual: Boolean = false): HomeSlide = prepared[slot] ?: prepareSlide(
        candidates[slot], works[candidates[slot].id], tmdb, manual,
    ).copy(slot = slot, count = candidates.size).also {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (it.image != null) prepared[slot] = it
    }
    LaunchedEffect(candidates, works, tmdb.credentialRevision, visible, ready, requestVersion) {
        if (candidates.isEmpty()) {
            current = null
            return@LaunchedEffect
        }
        if (!visible || !ready) {
            prepared.keys.retainAll(listOfNotNull(current?.slot, nextIndex))
            return@LaunchedEffect
        }
        val requested = requestedSlot
        if (!initialized || requested != null || current?.image == null) {
            val slot = requested ?: current?.slot ?: 0
            val version = requestVersion
            val slide = prepare(slot, manual = requested != null)
            ensureActive()
            if (version != requestVersion) return@LaunchedEffect
            if (slide.image != null || current?.image == null || current?.slot != slot) current = slide
            nextIndex = (slot + 1) % candidates.size
            prepared.keys.retainAll(setOf(slot, nextIndex, (slot - 1 + candidates.size) % candidates.size))
            initialized = true
            if (BuildConfig.DEBUG) Log.d("PrologueHero", "shown id=${slide.film.id} art=${slide.image?.origin}")
        }
        requestedSlot = null
        if (candidates.size < 2) return@LaunchedEffect
        while (true) {
            androidx.compose.runtime.snapshotFlow { backgroundAllowed.value() }.first { it }
            val started = SystemClock.elapsedRealtime()
            val version = requestVersion
            val next = prepare(nextIndex)
            if (BuildConfig.DEBUG) Log.d("PrologueHero", "prepared id=${next.film.id} art=${next.image?.origin}")
            delay((9_000 - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(0))
            // Avoid starting a full-screen crossfade during a burst of remote input.
            snapshotFlow { backgroundAllowed.value() }.first { it }
            if (version != requestVersion) return@LaunchedEffect
            nextIndex = (nextIndex + 1) % candidates.size
            val oldSlot = current?.slot
            prepared.keys.retainAll(setOf(next.slot, nextIndex, oldSlot))
            if (next.film.id == current?.film?.id || (next.image == null && current?.image != null)) continue
            current = next
            if (BuildConfig.DEBUG) Log.d("PrologueHero", "shown id=${next.film.id} art=${next.image?.origin}")
        }
    }
    val screenWidth = androidx.compose.ui.platform.LocalContext.current.resources.displayMetrics.widthPixels
    // Reserve high-resolution decoding for the displayed slide, keeping preloads at w1280.
    val target = if (ArtworkCache.constrainedProcess) 1280 else ((screenWidth + 127) / 128 * 128).coerceAtMost(1920)
    val preview = current?.image
    val original = preview?.tmdbImage?.copy(size = TmdbImageSize.HeroOriginal)
    val highResolution by androidx.compose.runtime.key(preview, target) {
        produceState<HeroImage?>(null, visible) {
        if (value == null && visible && preview != null && original != null && target > 1280 && target > preview.bitmap.width) {
            snapshotFlow { backgroundAllowed.value() }.first { it }
            val started = SystemClock.elapsedRealtime()
            val upgraded = withTimeoutOrNull(8_000) { ArtworkCache.loadTmdb(original, target) }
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
    // Keep title artwork across rotations and start decoding the next wordmark
    // while the current film is on screen. Never clear a hit to start a new request.
    val logos = remember(tmdb.credentialRevision) { mutableStateMapOf<String, Bitmap?>() }
    LaunchedEffect(candidates) {
        logos.keys.retainAll(candidates.map { it.id }.toSet())
    }
    val slot = active?.slot ?: 0
    val activeId = active?.film?.id
    val following = candidates.getOrNull((slot + 1) % candidates.size.coerceAtLeast(1))?.id
    LaunchedEffect(activeId, following) {
        if (ArtworkCache.constrainedProcess) logos.keys.retainAll(setOfNotNull(activeId, following))
    }
    for (id in listOfNotNull(activeId, following).distinct()) key(id) {
        val work = works[id]
        LaunchedEffect(work, visible, ready, candidates, tmdb.credentialRevision) {
            if (!visible || !ready || work == null || logos.containsKey(id)) return@LaunchedEffect
            ArtworkCache.cachedLogo(work.id)?.let { logos[id] = it }
            val art = withTimeoutOrNull(5500) {
                tmdb.images(work, home = true)
            } ?: return@LaunchedEffect
            val candidatesForLogo = art.heroLogos
            if (candidatesForLogo.isEmpty()) logos[id] = null
            for (image in candidatesForLogo) {
                val bitmap = ArtworkCache.loadTmdb(image, 500, work.id) ?: continue
                logos[id] = bitmap
                break
            }
        }
    }
    // Crossfade the actual artwork even when the first download finishes late.
    val logo = activeId?.let { logos[it] }
    val visibleWork = active?.work
    val titleVisible by rememberUpdatedState(visible && ready)
    val mainland by key(visibleWork?.id, tmdb.credentialRevision) {
        produceState(visibleWork?.let { tmdb.cachedMainlandTitle(it.id) }) {
            if (visibleWork != null && value == null) {
                do {
                    snapshotFlow { titleVisible }.first { it }
                    delay(700)
                } while (!titleVisible)
                value = tmdb.heroTitle(visibleWork.id)
            }
        }
    }
    val displayed = active?.let { slide ->
        val upgrade = highResolution?.takeIf { it.tmdbImage == slide.image?.tmdbImage }
        slide.copy(displayTitle = mainland ?: slide.displayTitle, image = upgrade ?: slide.image, logo = logo)
    }
    return (displayed ?: candidates.firstOrNull()?.let {
        HomeSlide(it, count = candidates.size, work = works[it.id])
    }) to { direction ->
        if (visible && ready && candidates.size > 1) {
            val from = (requestedSlot ?: current?.slot ?: 0).coerceIn(candidates.indices)
            val slot = (from + direction + candidates.size) % candidates.size
            requestedSlot = slot
            current = prepared[slot] ?: immediate(slot)
            if (BuildConfig.DEBUG) Log.d("PrologueHero", "input slot=$slot cached=${prepared.containsKey(slot)}")
            requestVersion++
        }
    }
}
