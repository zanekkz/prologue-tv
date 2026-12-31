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
import kotlinx.coroutines.flow.first
import dev.prologue.model.Film
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import dev.prologue.BuildConfig
import dev.prologue.TmdbImage
import dev.prologue.TmdbId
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

    @Volatile private var logoDisk: LogoDisk? = null
    private val logoEpoch = java.util.concurrent.atomic.AtomicInteger()

    @Synchronized fun configure(context: android.content.Context) {
        if (diskClient != null) return
        logoDisk = LogoDisk(java.io.File(context.noBackupFilesDir, "tmdb-wordmarks-v1"))
        val manager = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val heapMiB = manager?.memoryClass ?: 128
        val total = android.app.ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }.totalMem
        lowMemoryDevice = manager?.isLowRamDevice == true || total in 1L..(1152L * 1024 * 1024)
        val budget = if (lowMemoryDevice) (heapMiB / 8).coerceIn(4, 8) else (heapMiB / 5).coerceIn(12, when {
            constrainedProcess -> 40
            else -> 72
        })
        bitmaps.resize(budget * 1024 * 1024)
        val analytics = dev.prologue.analytics.UsageAnalytics.get(context)
        val measureTmdb = analytics.networkMeasurement(image = true)
        diskClient = client.newBuilder()
            .addNetworkInterceptor { chain ->
                if (chain.request().url().host() == "image.tmdb.org") {
                    measureTmdb.intercept(chain)
                } else chain.proceed(chain.request())
            }
            .cache(okhttp3.Cache(java.io.File(context.cacheDir, "home-artwork"), 128L * 1024 * 1024))
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                val url = chain.request().url()
                val cacheControl = response.header("Cache-Control")
                val publicTmdb = url.host() == "image.tmdb.org"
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

    @Volatile var lowMemoryDevice = false
        private set
    internal val constrainedProcess get() = lowMemoryDevice || TvMotion.compact
    private val singleSlot = Semaphore(1)
    private val normalSlots = Semaphore(if (TvMotion.compact) 2 else 3)
    private val slots get() = if (lowMemoryDevice) singleSlot else normalSlots
    private val tmdbLocks = List(8) { Mutex() }
    private val sourceLocks = List(32) { Mutex() }
    private val prefetchSlot = Semaphore(1)
    private val failures = LruCache<String, Long>(64)
    private val bitmaps = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    fun trimMemory(critical: Boolean = false) {
        if (critical || lowMemoryDevice) bitmaps.evictAll()
        else bitmaps.trimToSize(bitmaps.maxSize() / 3)
    }

    fun diskBytes(): Long = (diskClient?.cache()?.size() ?: 0L) + (logoDisk?.bytes() ?: 0L)

    private val indexLock = Mutex()
    @Volatile private var indexedAt = -1L
    private val logoPaths = LruCache<TmdbId, String>(256)
    private val cachedAddresses = LruCache<String, String>(1024)

    // Resolve opaque poster references against the existing public HTTP cache.
    // Never replay an expired, signed URL on the network.
    private suspend fun cachedAddress(id: String): String? = withContext(Dispatchers.IO) {
        indexLock.withLock {
            cachedAddresses.get(id)?.let { return@withLock it }
            val now = SystemClock.elapsedRealtime()
            if (indexedAt < 0L || now - indexedAt >= 60_000L) {
                val iterator = diskClient?.cache()?.urls() ?: return@withLock null
                try {
                    while (iterator.hasNext()) {
                        val address = iterator.next()
                        cachedAddresses.put(dev.prologue.playback.digest(address), address)
                    }
                    indexedAt = now
                } catch (_: IOException) { return@withLock null }
            }
            cachedAddresses.get(id)
        }
    }

    fun clear() {
        logoEpoch.incrementAndGet()
        logoPaths.evictAll()
        logoDisk?.clear()
        cachedAddresses.evictAll()
        indexedAt = -1L
        diskClient?.cache()?.evictAll()
        bitmaps.evictAll()
        failures.evictAll()
    }

    fun memory(url: String, size: Int): Bitmap? = bitmaps.get("$size:false:$url")
    fun memory(image: TmdbImage, size: Int): Bitmap? =
        bitmaps.get("tmdb:${image.directUrl}:$size")

    suspend fun cachedLogo(id: TmdbId): Bitmap? = withContext(Dispatchers.IO) {
        val epoch = logoEpoch.get()
        logoPaths.get(id)?.let { path ->
            memory(TmdbImage(path, TmdbImageSize.Logo), 500)?.let { return@withContext it }
        }
        val (path, bytes) = logoDisk?.read(id) ?: return@withContext null
        if (epoch != logoEpoch.get()) return@withContext null
        logoPaths.put(id, path)
        val image = TmdbImage(path, TmdbImageSize.Logo)
        memory(image, 500)?.let { return@withContext it }
        slots.withPermit {
            memory(image, 500)?.let { return@withPermit it }
            val bitmap = decode(bytes, 500, false)?.let(::trimLogoPadding) ?: return@withPermit null
            if (epoch != logoEpoch.get()) return@withPermit null
            bitmaps.put("tmdb:${image.directUrl}:500", bitmap)
            if (BuildConfig.DEBUG) Log.d("PrologueLogo", "disk + decode ${id.kind}/${id.id} bytes=${bytes.size}")
            bitmap
        }
    }

    suspend fun loadTmdb(image: TmdbImage, size: Int, owner: TmdbId? = null): Bitmap? {
        val key = "tmdb:${image.directUrl}:$size"
        return tmdbLocks[(key.hashCode() and Int.MAX_VALUE) % tmdbLocks.size].withLock {
            memory(image, size)?.let { return@withLock it }
            val landscape = image.size.landscape
            val epoch = logoEpoch.get()
            var raw: ByteArray? = null
            val capture: ((ByteArray) -> Unit)? = if (owner != null && image.size == TmdbImageSize.Logo)
                { data -> raw = data } else null
            val bitmap = load(image.directUrl, size, landscape, diskOnly = true, cacheDecoded = false, capture = capture)
                ?: load(image.directUrl, size, landscape, cacheDecoded = false, capture = capture)
            val result = if (image.size == TmdbImageSize.Logo && bitmap != null) {
                withContext(Dispatchers.Default) { trimLogoPadding(bitmap) }
            } else bitmap
            if (result != null && owner != null && raw != null) withContext(Dispatchers.IO) {
                if (epoch == logoEpoch.get()) {
                    logoDisk?.put(owner, image.path, checkNotNull(raw))
                    logoPaths.put(owner, image.path)
                }
            }
            result?.also { if (epoch == logoEpoch.get()) bitmaps.put(key, it) }
        }
    }

    suspend fun prefetchPoster(film: Film, size: Int, preferred: TmdbImage?) {
        if (lowMemoryDevice) return
        prefetchSlot.withPermit {
            if (slots.availablePermits < 2) return@withPermit
            if (preferred == null || loadTmdb(preferred, size) == null) {
                load(film.poster, size)
            }
        }
    }

    suspend fun load(url: String, size: Int, landscape: Boolean = false,
        diskOnly: Boolean = false, cacheDecoded: Boolean = true, capture: ((ByteArray) -> Unit)? = null): Bitmap? {
        if (url.startsWith("catalog-art:")) {
            val address = cachedAddress(url.substringAfter(':')) ?: return null
            return load(address, size, landscape, diskOnly = true, cacheDecoded = cacheDecoded)
        }
        val key = "$size:$landscape:$url"
        bitmaps.get(key)?.let { return it }
        if (url.isBlank() || !diskOnly && (failures.get(key) ?: 0L) > SystemClock.elapsedRealtime()) return null
        val tags = headerTag.findAll(url).toList()
        val rawAddress = url.substring(0, tags.firstOrNull()?.range?.first ?: url.length)
        val address = HttpUrl.parse(if (rawAddress.startsWith("//")) "https:$rawAddress" else rawAddress)
            ?: return null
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
                if (diskOnly) request.cacheControl(okhttp3.CacheControl.FORCE_CACHE)
                val transport = if (tags.isEmpty() && address.username().isEmpty() && address.password().isEmpty()) diskClient ?: client else client
                if (diskOnly && transport.cache() == null) return@withPermit null
                val call = transport.newCall(request.build())
                val bytes = call.readOrNull { response ->
                    if (response.cacheResponse() != null && response.networkResponse() == null && BuildConfig.DEBUG) {
                        Log.d("PrologueHomeCache", "disk ${address.host()}${address.encodedPath()}")
                    }
                    val body = response.body() ?: return@readOrNull null
                    val source = body.source()
                    if (body.contentLength() > limit || source.request(limit + 1)) null else source.readByteArray().also { data ->
                        if (capture != null && !response.cacheControl().noStore() && !response.cacheControl().isPrivate() &&
                            response.header("Set-Cookie") == null) {
                            capture(data)
                            if (BuildConfig.DEBUG) Log.d("PrologueLogo", if (response.networkResponse() == null)
                                "shared disk + decode" else "network + decode")
                        }
                    }
                }
                val bitmap = bytes?.let { withContext(Dispatchers.IO) {
                    android.os.Trace.beginSection("PROLOGUE artwork decode")
                    try { decode(it, size, landscape) } finally { android.os.Trace.endSection() }
                } }
                if (BuildConfig.DEBUG && bitmap != null) {
                    Log.d("PrologueArtwork", "host=${address.host()} target=$size decoded=${bitmap.width}x${bitmap.height} bytes=${bitmap.allocationByteCount}")
                }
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
        val target = if (lowMemoryDevice) size.coerceAtMost(960) else size
        var sample = 1
        while (longest / (sample * 2) >= target) sample *= 2
        // Limit temporary full-size pixels before the final scale.
        if (lowMemoryDevice) {
            while (longest / sample > target * 3 / 2) sample *= 2
        }
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val actual = maxOf(decoded.width, decoded.height)
        if (actual <= target) return decoded
        val scaled = Bitmap.createScaledBitmap(decoded,
            (decoded.width.toLong() * target / actual).toInt().coerceAtLeast(1),
            (decoded.height.toLong() * target / actual).toInt().coerceAtLeast(1), true)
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
            if (grid.isScrollInProgress) return@snapshotFlow null
            val visible = grid.layoutInfo.visibleItemsInfo
            val first = visible.firstOrNull { it.index < count } ?: return@snapshotFlow null
            first.index..visible.last { it.index < count }.index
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
            if (navigation.value) snapshotFlow { navigation.value }.first { !it }
            value = ArtworkCache.loadTmdb(preferred, preferredSize)
        }.value
    }
    val source = if (tmdb != null || url.isBlank()) null else key(url, size) {
        val cached = remember(allowLoad) { ArtworkCache.memory(url, size) }
        if (!allowLoad || cached != null) cached else produceState<Bitmap?>(null, preferred) {
            if (navigation.value) snapshotFlow { navigation.value }.first { !it } else if (preferred != null) delay(100)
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
            if (cached == null) value = image?.let { ArtworkCache.loadTmdb(it, 500) }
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
