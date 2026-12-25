package dev.prologue.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.LazyListState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import dev.prologue.model.Film
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import dev.prologue.TMDB_IMAGE_PROXY_HOST
import dev.prologue.BuildConfig
import dev.prologue.TmdbImage
import dev.prologue.TmdbImageSize
import dev.prologue.readOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

internal object ArtworkCache {
    private val headerTag = Regex("@(Headers|Referer|User-Agent|Cookie)=", RegexOption.IGNORE_CASE)

    private val client = OkHttpClient.Builder().callTimeout(6, TimeUnit.SECONDS)
        .apply {
            if (BuildConfig.DEBUG) eventListener(object : EventListener() {
                override fun requestHeadersEnd(call: Call, request: Request) {
                    Log.d("PrologueTmdbImage", "request ${request.url().host()}")
                }

                override fun responseHeadersEnd(call: Call, response: okhttp3.Response) {
                    Log.d("PrologueTmdbImage", "HTTP ${response.code()} ${call.request().url().host()}")
                }

                override fun callFailed(call: Call, ioe: IOException) {
                    Log.d("PrologueTmdbImage", "failed ${call.request().url().host()}: ${ioe.javaClass.simpleName}")
                }
            })
        }.build()
    @Volatile private var diskClient: OkHttpClient? = null

    @Synchronized fun configure(context: android.content.Context) {
        if (diskClient != null) return
        val manager = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val heapMiB = manager?.memoryClass ?: 128
        bitmaps.resize((heapMiB / 5).coerceIn(12, when {
            manager?.isLowRamDevice == true -> 28
            constrainedProcess -> 40
            else -> 72
        }) * 1024 * 1024)
        val analytics = dev.prologue.analytics.UsageAnalytics.get(context)
        val measureTmdb = analytics.networkMeasurement(image = true)
        diskClient = client.newBuilder()
            .addNetworkInterceptor { chain ->
                if (chain.request().url().host() in setOf("image.tmdb.org", TMDB_IMAGE_PROXY_HOST)) {
                    measureTmdb.intercept(chain)
                } else chain.proceed(chain.request())
            }
            .cache(okhttp3.Cache(java.io.File(context.cacheDir, "home-artwork"), 128L * 1024 * 1024))
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                val url = chain.request().url()
                val cacheControl = response.header("Cache-Control")
                val publicTmdb = url.host() in setOf("image.tmdb.org", TMDB_IMAGE_PROXY_HOST)
                if (response.isSuccessful && !response.cacheControl().noStore() &&
                    !response.cacheControl().isPrivate() && response.header("Set-Cookie") == null &&
                    (publicTmdb || (cacheControl == null && response.header("Pragma") == null &&
                        response.header("Expires") == null && response.header("Content-Type").orEmpty()
                            .startsWith("image/", ignoreCase = true)))) {
                    response.newBuilder().removeHeader("Pragma")
                        .header("Cache-Control", "public, max-age=${if (publicTmdb) 604800 else 86400}").build()
                } else response
            }.build()
    }

    private val constrainedProcess = android.os.Build.VERSION.SDK_INT < 23 || !android.os.Process.is64Bit()
    private val slots = Semaphore(if (constrainedProcess) 2 else 3)
    private val tmdbLocks = List(8) { Mutex() }
    private val sourceLocks = List(32) { Mutex() }
    private val prefetchSlot = Semaphore(1)
    private val failures = LruCache<String, Long>(64)
    private val bitmaps = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun trimMemory() = bitmaps.trimToSize(bitmaps.maxSize() / 3)

    fun diskBytes(): Long? = diskClient?.cache()?.size()

    fun clear() {
        diskClient?.cache()?.evictAll()
        bitmaps.evictAll()
        failures.evictAll()
    }

    fun memory(url: String, size: Int): Bitmap? = bitmaps.get("$size:false:$url")
    fun memory(image: TmdbImage, size: Int): Bitmap? =
        bitmaps.get("tmdb:${image.directUrl}:$size")

    suspend fun loadTmdb(image: TmdbImage, size: Int, home: Boolean = false): Bitmap? {
        val key = "tmdb:${image.directUrl}:$size"
        return tmdbLocks[(key.hashCode() and Int.MAX_VALUE) % tmdbLocks.size].withLock {
            memory(image, size)?.let { return@withLock it }
            val landscape = image.size.landscape
            val urls = listOf(image.directUrl, image.proxyUrl) +
                if (landscape && (!home || image.size != TmdbImageSize.HeroOriginal)) listOf(image.optimizedUrl) else emptyList()
            val bitmap = urls.firstNotNullOfOrNull { url ->
                load(url, size, landscape, diskOnly = true, cacheDecoded = false)
            } ?: urls.firstNotNullOfOrNull { url -> load(url, size, landscape, cacheDecoded = false) }
            val result = if (image.size == TmdbImageSize.Logo && bitmap != null) {
                withContext(Dispatchers.Default) { trimLogoPadding(bitmap) }
            } else bitmap
            result?.also { bitmaps.put(key, it) }
        }
    }

    suspend fun prefetchPoster(film: Film, size: Int, preferred: TmdbImage?) {
        prefetchSlot.withPermit {
            if (slots.availablePermits < 2) return@withPermit
            if (preferred == null || loadTmdb(preferred, size, home = true) == null) {
                load(film.poster, size)
            }
        }
    }

    suspend fun load(url: String, size: Int, landscape: Boolean = false,
        diskOnly: Boolean = false, cacheDecoded: Boolean = true): Bitmap? {
        val tags = headerTag.findAll(url).toList()
        val rawAddress = url.substring(0, tags.firstOrNull()?.range?.first ?: url.length)
        val address = HttpUrl.parse(if (rawAddress.startsWith("//")) "https:$rawAddress" else rawAddress)
            ?: return null
        val key = "$size:$landscape:$url"
        bitmaps.get(key)?.let { return it }
        if (!diskOnly && (failures.get(key) ?: 0L) > SystemClock.elapsedRealtime()) return null
        return sourceLocks[(url.hashCode() and Int.MAX_VALUE) % sourceLocks.size].withLock requestLock@{
            bitmaps.get(key)?.let { return@requestLock it }
            if (!diskOnly && (failures.get(key) ?: 0L) > SystemClock.elapsedRealtime()) return@requestLock null
            slots.withPermit {
                bitmaps.get(key)?.let { return@withPermit it }
                val limit = 4L * 1024 * 1024
                val request = Request.Builder().url(address)
                tags.forEachIndexed { index, tag ->
                    val value = url.substring(tag.range.last + 1, tags.getOrNull(index + 1)?.range?.first ?: url.length)
                    val name = tag.groupValues[1]
                    if (name.equals("Headers", ignoreCase = true)) {
                        val headers = runCatching {
                            JSONObject(if (value.startsWith("{")) value else URLDecoder.decode(value, "UTF-8"))
                        }.getOrNull()
                        headers?.keys()?.forEach { key -> runCatching { request.header(key, headers.getString(key)) } }
                    } else {
                        runCatching { request.header(name, value) }
                    }
                }
                if (address.host() == TMDB_IMAGE_PROXY_HOST && address.encodedPath() == "/_vercel/image") {
                    request.header("Accept", "image/webp")
                }
                if (diskOnly) request.cacheControl(okhttp3.CacheControl.FORCE_CACHE)
                val transport = if (tags.isEmpty() && address.username().isEmpty() && address.password().isEmpty()) diskClient ?: client else client
                if (diskOnly && transport.cache() == null) return@withPermit null
                val call = transport.newCall(request.build())
                if (address.host() == TMDB_IMAGE_PROXY_HOST) {
                    call.timeout().timeout(15, TimeUnit.SECONDS)
                }
                val bytes = call.readOrNull { response ->
                    if (response.cacheResponse() != null && response.networkResponse() == null && BuildConfig.DEBUG) {
                        Log.d("PrologueHomeCache", "disk ${address.host()}${address.encodedPath()}")
                    }
                    val body = response.body() ?: return@readOrNull null
                    val source = body.source()
                    if (body.contentLength() > limit || source.request(limit + 1)) null else source.readByteArray()
                }
                val bitmap = bytes?.let { withContext(Dispatchers.IO) {
                    android.os.Trace.beginSection("PROLOGUE artwork decode")
                    try { decode(it, size, landscape) } finally { android.os.Trace.endSection() }
                } }
                if (BuildConfig.DEBUG && bitmap != null) {
                    Log.d("PrologueArtwork", "host=${address.host()} target=$size decoded=${bitmap.width}x${bitmap.height} bytes=${bitmap.allocationByteCount}")
                }
                // TMDB fallback URLs share a canonical entry owned by loadTmdb.
                // Direct poster requests still need a decoded entry, even on TMDB hosts.
                if (bitmap != null && cacheDecoded) bitmaps.put(key, bitmap)
                if (bitmap == null && !diskOnly) failures.put(key, SystemClock.elapsedRealtime() + 30_000)
                bitmap
            }
        }
    }

    private fun decode(bytes: ByteArray, size: Int, landscape: Boolean): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        if (landscape && options.outWidth.toLong() * 3 < options.outHeight.toLong() * 4) return null
        val longest = maxOf(options.outWidth, options.outHeight)
        var sample = 1
        while (longest / (sample * 2) >= size) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val actual = maxOf(decoded.width, decoded.height)
        if (actual <= size) return decoded
        val scaled = Bitmap.createScaledBitmap(decoded,
            (decoded.width.toLong() * size / actual).toInt().coerceAtLeast(1),
            (decoded.height.toLong() * size / actual).toInt().coerceAtLeast(1), true)
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }
}

internal val LocalRapidNavigation = staticCompositionLocalOf<State<Boolean>> { mutableStateOf(false) }
internal val LocalHomeArtworkRequests = compositionLocalOf { true }

@Composable
internal fun Artwork(
    url: String,
    size: Int,
    modifier: Modifier = Modifier,
    preferred: TmdbImage? = null,
    preferredSize: Int = size,
    home: Boolean = false,
    portraitOnly: Boolean = false,
    allowLoad: Boolean = true,
) {
    ArtworkImage(url, size, modifier, preferred, preferredSize, home, portraitOnly, allowLoad)
}

@Composable
internal fun posterDecodeSize(width: Dp): Int = with(LocalDensity.current) {
    val heightPixels = ((width / PrologueTokens.PosterRatio).roundToPx() + 2)
    ((heightPixels + 63) / 64 * 64).coerceIn(360, 896)
}

@Composable
internal fun PrefetchGridPosters(grid: LazyGridState, width: Dp, count: Int, columns: Int, decodeSize: Int? = null, filmAt: (Int) -> Film?) {
    if (LocalRapidNavigation.current.value) return
    val lookup by rememberUpdatedState(filmAt)
    val size = decodeSize ?: posterDecodeSize(width)
    LaunchedEffect(grid, size, columns, count) {
        snapshotFlow {
            grid.layoutInfo.visibleItemsInfo.map { it.index }.filter { it < count }.let { visible ->
                if (grid.isScrollInProgress || visible.isEmpty()) null else visible.first()..visible.last()
            }
        }.collectLatest { visible ->
            if (visible != null) {
                delay(160)
                val range = (visible.last + 1)..minOf(count - 1, visible.last + columns)
                for (index in range) lookup(index)?.let { ArtworkCache.prefetchPoster(it, size, null) }
                for (index in (visible.first - 1) downTo maxOf(0, visible.first - columns)) {
                    lookup(index)?.let { ArtworkCache.prefetchPoster(it, size, null) }
                }
            }
        }
    }
}

@Composable
internal fun PrefetchHomePosters(state: LazyListState, width: Dp, films: List<Film>, images: Map<String, dev.prologue.TmdbWork>) {
    val size = posterDecodeSize(width)
    val allowLoad = LocalHomeArtworkRequests.current && !LocalRapidNavigation.current.value
    LaunchedEffect(state, size, films, images, allowLoad) {
        if (!allowLoad) return@LaunchedEffect
        snapshotFlow {
            val visible = state.layoutInfo.visibleItemsInfo
            if (state.isScrollInProgress || visible.isEmpty()) null
            else visible.first().index..visible.last().index
        }.collectLatest { range ->
            if (range != null) {
                delay(300)
                for (index in listOf(range.last + 1, range.last + 2, range.first - 1)) {
                    val film = films.getOrNull(index) ?: continue
                    ArtworkCache.prefetchPoster(film, size, images[film.id]?.poster)
                }
            }
        }
    }
}

@Composable
private fun ArtworkImage(
    url: String, size: Int, modifier: Modifier, preferred: TmdbImage?,
    preferredSize: Int, home: Boolean, portraitOnly: Boolean, allowLoad: Boolean,
) {
    val navigation = LocalRapidNavigation.current
    // No loader jobs for cache hits, absent alternatives or off-screen shelves.
    val tmdb = if (preferred == null) null else key(preferred, preferredSize) {
        val cached = remember(allowLoad) { ArtworkCache.memory(preferred, preferredSize) }
        if (!allowLoad || cached != null) cached else produceState<Bitmap?>(null, home) {
            if (navigation.value) delay(140)
            value = ArtworkCache.loadTmdb(preferred, preferredSize, home = home)
        }.value
    }
    val source = if (tmdb != null || url.isBlank()) null else key(url, size) {
        val cached = remember(allowLoad) { ArtworkCache.memory(url, size) }
        if (!allowLoad || cached != null) cached else produceState<Bitmap?>(null, preferred) {
            if (navigation.value) delay(140) else if (preferred != null) delay(100)
            if (preferred == null || ArtworkCache.memory(preferred, preferredSize) == null) {
                value = ArtworkCache.load(url, size)
            }
        }.value
    }
    (tmdb ?: source)?.takeIf { !portraitOnly || it.height > it.width }?.let {
        Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
    }
}

@Composable
internal fun ClearLogo(
    image: TmdbImage?, title: String, readyLogo: Bitmap? = null,
    caption: @Composable () -> Unit = {}, fallback: @Composable () -> Unit,
) {
    val logo = readyLogo ?: key(image) {
        val cached = image?.let { ArtworkCache.memory(it, 500) }
        produceState(cached, image) {
            if (cached == null) value = image?.let { ArtworkCache.loadTmdb(it, 500, home = true) }
        }.value
    }
    if (logo == null) fallback()
    else {
        LogoArtwork(logo, title, maxHeight = 96.dp)
        caption()
    }
}

@Composable
internal fun LogoArtwork(bitmap: Bitmap, title: String?, maxHeight: Dp, home: Boolean = false) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val ratio = bitmap.width.toFloat() / bitmap.height
        // Give square and stacked artwork height, while keeping wordmarks on a wider measure.
        val target = logoWidth(ratio, maxWidth.value, maxHeight.value)
        val width = if (home) {
            // Target similar visible area across stacked titles and wide wordmarks.
            val height = (176f / kotlin.math.sqrt(ratio)).coerceAtLeast(82f)
            minOf(maxWidth * .97f, maxHeight * ratio, height.dp * ratio)
        } else target.dp
        Image(bitmap.asImageBitmap(), title, Modifier.size(width, width / ratio), contentScale = ContentScale.Fit)
    }
}
