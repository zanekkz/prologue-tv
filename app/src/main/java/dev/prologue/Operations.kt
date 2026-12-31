package dev.prologue

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.prologue.model.Film
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

private const val MaxManifestBytes = 384 * 1024
private const val MaxAssetBytes = 512 * 1024
private const val RefreshPeriod = 60_000L
private const val OriginDeadline = 90_000L
private const val MaxRetryDelay = 120_000L
private const val MaxCampaignDuration = 45L * 24 * 60 * 60 * 1000
private val assetDigest = Regex("[a-f0-9]{64}")
private val artworkPath = Regex("/[A-Za-z0-9_-]+\\.(jpg|png|webp)")
private val dayFormat = Regex("\\d{4}-\\d{2}-\\d{2}")
private val knownZones by lazy { TimeZone.getAvailableIDs().toHashSet() }

internal data class OperationsDay(val date: String, val title: String, val works: List<TmdbWork>, val hero: List<TmdbWork>)

internal class OperationsCampaign(
    val name: String,
    val zone: TimeZone,
    val startsAt: Long,
    val endsAt: Long,
    val fade: Boolean,
    val days: List<OperationsDay>,
    val assets: Map<String, String>,
    val scene: HolidayScene? = null,
    val theme: ThemePackage? = null,
    val homeBackground: String? = null,
    val backgroundAsset: String? = null,
    val fullBrandDecoration: Boolean = false,
) {
    fun at(time: Long): Boolean = time >= startsAt && time < endsAt
    fun activeDate(time: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = zone }.format(time)

    fun nextBoundary(time: Long): Long {
        if (time < startsAt) return startsAt
        if (!at(time)) return Long.MAX_VALUE
        val midnight = Calendar.getInstance(zone).apply {
            timeInMillis = time
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DATE, 1)
        }.timeInMillis
        return minOf(endsAt, midnight)
    }
}

internal data class OperationsSnapshot(
    val revision: Long,
    val campaign: OperationsCampaign?,
    val bitmaps: Map<String, Bitmap> = emptyMap(),
    val serverOffset: Long = 0L,
    val holidayImages: Map<String, Bitmap> = emptyMap(),
    val themeArtwork: ThemeArtwork? = null,
    val generation: Long = revision,
    val background: Bitmap? = null,
) {
    fun now(): Long = System.currentTimeMillis() + serverOffset
}

private fun backgroundEntries(value: JSONArray): List<BackgroundEntry> =
    value.objects(6).map { item ->
        BackgroundEntry(item.getString("name").also { require(it.isNotBlank() && it.length <= 40) },
            item.getString("digest").also { require(assetDigest.matches(it)) },
            if (item.has("isDefault")) item.get("isDefault") as Boolean else false)
    }.also {
        require(it.distinctBy(BackgroundEntry::digest).size == it.size)
        require(it.count(BackgroundEntry::isDefault) <= 1)
    }

internal data class ScheduledOperations(val generation: Long, val at: Long, val snapshot: OperationsSnapshot)
internal data class ScheduledActivation(val revision: Long,val at: Long)

internal fun selectedOperations(current: OperationsSnapshot?, scheduled: ScheduledOperations?, now: Long): OperationsSnapshot? {
    val selected = if (OperationsSchedulePolicy.select(current?.revision,scheduled?.snapshot?.revision,scheduled?.at,now)) scheduled?.snapshot else current
    return selected?.takeIf { it.campaign?.at(now) == true }
}

internal fun nextOperationsBoundary(current: OperationsSnapshot?, scheduled: ScheduledOperations?, now: Long): Long {
    if (OperationsSchedulePolicy.select(current?.revision,scheduled?.snapshot?.revision,scheduled?.at,now)) return scheduled?.snapshot?.campaign?.nextBoundary(now) ?: Long.MAX_VALUE
    return minOf(current?.campaign?.nextBoundary(now) ?: Long.MAX_VALUE, scheduled?.at ?: Long.MAX_VALUE)
}

internal data class ActiveOperations(val snapshot: OperationsSnapshot, val date: String) {
    val campaign get() = checkNotNull(snapshot.campaign)
    val today get() = campaign.days.firstOrNull { it.date == date }
}

@Composable
internal fun rememberActiveOperations(repository: OperationsRepository, foreground: Boolean, opening: Boolean,
                                      restoredSnapshot: kotlinx.coroutines.Deferred<OperationsSnapshot?>): ActiveOperations? {
    if (!repository.enabled) return null
    val scheduled by repository.scheduled.collectAsState()
    val activation by repository.activation.collectAsState()
    LaunchedEffect(repository) { repository.prefetchScheduled() }
    LaunchedEffect(repository) { repository.prefetchBackgrounds() }
    var snapshot by remember(repository) { mutableStateOf<OperationsSnapshot?>(null) }
    var restored by remember(repository) { mutableStateOf(false) }
    LaunchedEffect(repository) {
        snapshot = restoredSnapshot.await()
        restored = true
    }
    LaunchedEffect(repository, foreground, restored, opening) {
        if (!foreground || !restored || opening) return@LaunchedEffect
        while (true) {
            val (fresh, next) = repository.refresh()
            snapshot = fresh
            delay(next)
        }
    }
    val active by produceState<ActiveOperations?>(null, snapshot, scheduled, activation, foreground) {
        while (true) {
            val now = System.currentTimeMillis() + (snapshot?.serverOffset ?: scheduled?.snapshot?.serverOffset ?: 0L)
            val loaded = if((scheduled?.snapshot?.revision ?: 0L) < (activation?.revision ?: 0L) && OperationsSchedulePolicy.hideSuperseded(snapshot?.revision,activation?.revision,activation?.at,now))
                null else selectedOperations(snapshot, scheduled, now)
            val campaign = loaded?.campaign
            value = if (loaded != null && campaign != null) ActiveOperations(loaded, campaign.activeDate(now)) else null
            val activationBoundary=activation?.at?.takeIf { it>now } ?: Long.MAX_VALUE
            delay((minOf(nextOperationsBoundary(snapshot, scheduled, now),activationBoundary) - now).coerceIn(100, RefreshPeriod))
        }
    }
    return active
}

private fun JSONArray.objects(max: Int): List<JSONObject> {
    require(length() <= max)
    return (0 until length()).map(::getJSONObject)
}

private fun matchesClientVersion(body: JSONObject?): Boolean =
    body?.optJSONArray("clientVersions")?.let { versions ->
        (0 until versions.length()).any { versions.getString(it) == BuildConfig.VERSION_NAME }
    } ?: true

internal fun readOperations(value: JSONObject): OperationsSnapshot {
    val schema = value.getInt("schema").also { require(it in 1..3) }
    val revision = value.getLong("revision").also { require(it >= 0) }
    val generation = value.optLong("generation", revision).also { require(it >= revision) }
    val observedAt = value.optLong("observedAt")
    val serverOffset = if (observedAt > 0) value.optLong("serverNow", observedAt) - observedAt else 0L
    require(value.has("campaign"))
    if (value.isNull("campaign")) return OperationsSnapshot(revision, null, serverOffset = serverOffset, generation = generation)
    require(revision > 0)
    val body = value.getJSONObject("campaign")
    if (!matchesClientVersion(body)) return OperationsSnapshot(revision, null, serverOffset = serverOffset, generation = generation)
    val name = body.getString("name").also { require(it.isNotBlank() && it.length <= 60) }
    val zoneId = body.getString("zone").also { require(it in knownZones) }
    val start = body.getLong("startsAt")
    val end = body.getLong("endsAt")
    require(start > 0 && end > start && end - start <= MaxCampaignDuration)
    val template = body.getString("template").also { require(it == "静态" || it == "淡入") }
    val assetFields = body.getJSONObject("assets")
    require(assetFields.keys().asSequence().all { it in setOf("splash", "logo", "decoration") })
    val assets = assetFields.keys().asSequence().associateWith { slot ->
        assetFields.getString(slot).also { require(assetDigest.matches(it)) }
    }
    val dates = mutableSetOf<String>()
    val days = body.getJSONArray("days").objects(14).map { day ->
        val date = day.getString("date").also { require(dayFormat.matches(it) && dates.add(it)) }
        val title = day.getString("title").also { require(it.isNotBlank() && it.length <= 42) }
        val films = day.getJSONArray("films").objects(12)
        val works = films.map(::operationsWork)
        require(works.distinctBy { it.id }.size == works.size)
        val heroes = works.filterIndexed { i, _ -> films[i].optBoolean("hero") }
        require(heroes.isEmpty() || heroes.size in 2..3)
        OperationsDay(date, title, works, heroes)
    }.sortedBy(OperationsDay::date)
    return OperationsSnapshot(revision, OperationsCampaign(name, TimeZone.getTimeZone(zoneId), start, end,
        template == "淡入", days, assets,
        if (schema >= 2) {
            body.optJSONObject("brandScene")?.let { holidayScene(it, fullBrand = true) }
                ?: body.optJSONObject("scene")?.let { holidayScene(it) }
        } else null,
        body.optJSONObject("theme")?.takeIf { schema == 3 }?.let { readThemePackage(it, BuildConfig.VERSION_CODE) },
        homeBackground = body.optString("homeBackground").takeIf { it == "graphite" || it == "navy" },
        backgroundAsset = body.takeUnless { it.isNull("backgroundAsset") }?.getString("backgroundAsset")
            ?.also { require(assetDigest.matches(it)) },
        fullBrandDecoration = body.optString("brandDecoration") == "full"),
        serverOffset = serverOffset, generation = generation)
}

private fun nextMetadata(value: JSONObject, current: OperationsSnapshot): Pair<Long, OperationsSnapshot>? {
    if (value.isNull("next")) return null
    val next = value.getJSONObject("next")
    val revision = next.getLong("revision").also { require(it > current.revision && it <= current.generation) }
    val at = next.getLong("at")
    val candidate = JSONObject().put("schema", value.getInt("schema")).put("revision", revision)
        .put("generation", current.generation).put("campaign", next.getJSONObject("campaign"))
        .put("observedAt", value.optLong("observedAt"))
    if (value.has("serverNow")) candidate.put("serverNow", value.getLong("serverNow"))
    val parsed = readOperations(candidate)
    val campaign = checkNotNull(parsed.campaign)
    require(at >= campaign.startsAt && at < campaign.endsAt)
    return at to parsed
}


private fun operationsWork(raw: JSONObject): TmdbWork {
    val type = raw.getString("kind").also { require(it == "movie" || it == "tv") }
    val id = raw.getInt("id").also { require(it > 0) }
    val title = raw.getString("title").also { require(it.isNotBlank() && it.length <= 200) }
    fun image(key: String, size: TmdbImageSize): TmdbImage? =
        raw.optString(key).takeIf(artworkPath::matches)?.let { TmdbImage(it, size) }
    val film = Film("tmdb:$type:$id", title, "", "", raw.optString("summary").take(460),
        raw.optString("year").take(4), "", if (type == "movie") "电影" else "电视剧")
    return TmdbWork(TmdbId(type, id), film, title, image("poster", TmdbImageSize.Poster),
        image("backdrop", TmdbImageSize.Backdrop), emptySet())
}

/** Public declarations and verified local rasters. No playback links or executable assets. */
internal class OperationsRepository(context: Context, endpoint: String, fallback: String = "", mirrorEndpoint: String = "") {
    private val testChannel = BuildConfig.APPLICATION_ID.endsWith(".test")
    private val manifestPath = if (testChannel) "/v1/operations-test" else "/v1/operations"

    private fun origin(value: String) = HttpUrl.parse(value)?.takeIf {
        (it.isHttps || (testChannel && it.host() == "127.0.0.1" && it.scheme() == "http")) &&
            it.encodedPath() == manifestPath && it.query() == null && it.fragment() == null &&
            it.username().isEmpty() && it.password().isEmpty()
    }

    private val primary = origin(endpoint)
    private val mirrorChannel = if (testChannel) "test" else "production"
    private val mirror = HttpUrl.parse(mirrorEndpoint)?.takeIf {
        it.toString() == "https://gitee.com/zanekkz/prologue-operations-assets/raw/master/$mirrorChannel/manifest.json"
    }
    private val origins = listOfNotNull(primary, origin(fallback), mirror).distinct()
    val enabled get() = primary != null
    private val directory by lazy {
        // Keep the existing cache namespace when adding a fallback.
        val folder = if (testChannel) {
            "operations-test-" + hashBytes(checkNotNull(primary).toString().encodeToByteArray()).take(16)
        } else "operations-v1"
        File(context.noBackupFilesDir, folder).apply { mkdirs() }
    }
    private val snapshotFile by lazy { AtomicFile(directory.resolve("snapshot.json")) }
    private val candidateDirectory by lazy { directory.resolve("scheduled").apply { mkdirs() } }
    private val candidateFile by lazy { AtomicFile(candidateDirectory.resolve("candidate.json")) }
    private val gateFile by lazy { AtomicFile(directory.resolve("schedule-gate.json")) }
    private data class Gate(val generation: Long, val nextRevision: Long?, val promotedRevision: Long?=null,val nextAt:Long?=null)
    private data class Pending(val gate: Gate, val at: Long, val snapshot: OperationsSnapshot, val json: String, val root: HttpUrl)
    @Volatile private var gate = Gate(0L, null)
    private val pending = MutableStateFlow<Pending?>(null)
    private val verifiedScheduled = MutableStateFlow<ScheduledOperations?>(null)
    val scheduled = verifiedScheduled.asStateFlow()
    private data class BackgroundRequest(val generation: Long, val entries: List<BackgroundEntry>, val root: HttpUrl)
    private val backgroundDirectory by lazy { directory.resolve("backgrounds").apply { mkdirs() } }
    private val backgroundFile by lazy { AtomicFile(backgroundDirectory.resolve("catalog.json")) }
    @Volatile private var backgroundGeneration = -1L
    private val backgroundPending = MutableStateFlow<BackgroundRequest?>(null)
    private val backgroundCatalog = MutableStateFlow<List<BackgroundEntry>>(emptyList())
    val backgrounds = backgroundCatalog.asStateFlow()

    private fun verifyBackground(bytes: ByteArray) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        check(bounds.outWidth in 1..1920 && bounds.outHeight in 1..1080)
        check(bounds.outMimeType in setOf("image/png", "image/jpeg"))
    }

    private suspend fun restoreBackgrounds() {
        try {
            val json = JSONObject(backgroundFile.readFully().decodeToString())
            val entries = backgroundEntries(json.getJSONArray("backgrounds"))
            for (entry in entries) raster(null, entry.digest, null,
                targetDirectory = backgroundDirectory, validate = ::verifyBackground)
            backgroundGeneration = json.getLong("generation")
            backgroundCatalog.value = entries
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { /* independent cache, never block startup */ }
    }

    /** Download independently of the active/next campaign; only expose a fully verified catalog. */
    suspend fun prefetchBackgrounds() = withContext(Dispatchers.IO) {
        backgroundPending.collectLatest { request ->
            if (request == null) return@collectLatest
            var retry = 5_000L
            while (true) {
                currentCoroutineContext().ensureActive()
                try {
                    if (request.generation < backgroundGeneration) return@collectLatest
                    for (entry in request.entries) {
                        var ready = false
                        for (root in (listOf(request.root) + origins).distinct()) {
                            try {
                                raster(root, entry.digest, null, targetDirectory = backgroundDirectory,
                                    validate = ::verifyBackground)
                                ready = true
                                break
                            } catch (error: CancellationException) { throw error }
                            catch (_: Exception) { currentCoroutineContext().ensureActive() }
                        }
                        check(ready)
                    }
                    currentCoroutineContext().ensureActive()
                    val json = JSONObject().put("generation", request.generation)
                        .put("backgrounds", JSONArray(request.entries.map {
                            JSONObject().put("name", it.name).put("digest", it.digest).put("isDefault", it.isDefault)
                        }))
                    write(backgroundFile, json.toString().encodeToByteArray())
                    backgroundGeneration = request.generation
                    backgroundCatalog.value = request.entries
                    val keep = request.entries.map { it.digest }.toSet()
                    backgroundDirectory.listFiles()?.filter { assetDigest.matches(it.name) && it.name !in keep }?.forEach(File::delete)
                    return@collectLatest
                } catch (error: CancellationException) { throw error }
                catch (_: Exception) { delay(retry); retry = (retry * 2).coerceAtMost(MaxRetryDelay) }
            }
        }
    }

    /** Verified disk-only preview, sized for a 16:9 card. */
    suspend fun backgroundThumbnail(digest: String, activity: Boolean): Bitmap? = withContext(Dispatchers.IO) {
        if (!assetDigest.matches(digest)) return@withContext null
        val folders = if (activity) listOf(directory, candidateDirectory) else listOf(backgroundDirectory)
        for (folder in folders) {
            try {
                return@withContext raster(null, digest, null, targetDirectory = folder) { bytes ->
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    check(options.outWidth in 1..1920 && options.outHeight in 1..1080)
                    options.inSampleSize = 1
                    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 384) options.inSampleSize *= 2
                    options.inJustDecodeBounds = false
                    checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { /* A pending or withdrawn image may no longer be cached. */ }
        }
        null
    }

    /** Only the selected background is decoded into memory. */
    suspend fun backgroundBitmap(entry: BackgroundEntry): Bitmap? = withContext(Dispatchers.IO) {
        if (entry !in backgroundCatalog.value) return@withContext null
        try {
            raster(null, entry.digest, null, targetDirectory = backgroundDirectory) { decode(it, 1920) }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { null }
    }

    private val expectedActivation=MutableStateFlow<ScheduledActivation?>(null)
    val activation=expectedActivation.asStateFlow()
    private val lock = Mutex()
    private var cached: OperationsSnapshot? = null
    private var cachedPayload: String? = null
    private var failures = 0
    private val syncStatus = MutableStateFlow("等待同步")
    val status = syncStatus.asStateFlow()
    private val client = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    suspend fun restore(): OperationsSnapshot? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!enabled) return@withLock null
            restoreBackgrounds()
            try {
                val json = JSONObject(snapshotFile.readFully().decodeToString())
                cached = hydrate(readOperations(json), null)
                cachedPayload = json.get("campaign").toString()
                gate = Gate(cached?.generation ?: 0L, null)
                syncStatus.value = "已读取缓存 · 修订 ${cached?.revision}"
            } catch (error: CancellationException) {
                throw error
            } catch (_: java.io.FileNotFoundException) {
                syncStatus.value = "暂无本地活动"
            } catch (_: Exception) {
                syncStatus.value = "本地活动校验失败 · 等待同步"
            }
            // The independently persisted gate is authoritative even when a new
            // current campaign could not hydrate. Older candidates cannot revive.
            runCatching {
                val value=JSONObject(gateFile.readFully().decodeToString())
                val stored=Gate(value.getLong("generation"), if(value.isNull("nextRevision")) null else value.getLong("nextRevision"),
                    if(value.isNull("promotedRevision")) null else value.getLong("promotedRevision"),
                    if(value.isNull("nextAt")) null else value.getLong("nextAt"))
                if (stored.generation >= gate.generation) {
                    gate = if (value.optString("clientVersion", BuildConfig.VERSION_NAME) == BuildConfig.VERSION_NAME) stored
                    else Gate(stored.generation, null)
                }
            }
            expectedActivation.value=gate.nextRevision?.let { revision->gate.nextAt?.let { at->ScheduledActivation(revision,at) } }
            if(gate.nextRevision!=null || gate.promotedRevision!=null) {
                try {
                    val value=JSONObject(candidateFile.readFully().decodeToString())
                    val item=readOperations(value)
                    val at=value.getLong("at")
                    if((item.generation==gate.generation && item.revision==gate.nextRevision || item.revision==gate.promotedRevision) &&
                        item.campaign?.let { at>=it.startsAt && at<it.endsAt && it.endsAt>item.now() }==true) {
                        val verified=hydrate(item,null,candidateDirectory,directory)
                        verifiedScheduled.value=ScheduledOperations(item.generation,at,verified)
                    }
                } catch(error: CancellationException) { throw error }
                catch(_: Exception) { /* independent cache: current stays usable */ }
            }
            cached
        }
    }

    fun activeFromCache(current: OperationsSnapshot?): OperationsSnapshot? {
        val future=verifiedScheduled.value
        val expected=expectedActivation.value
        val now=System.currentTimeMillis()+(current?.serverOffset ?: future?.snapshot?.serverOffset ?: 0L)
        return if((future?.snapshot?.revision ?: 0L) < (expected?.revision ?: 0L) && OperationsSchedulePolicy.hideSuperseded(current?.revision,expected?.revision,expected?.at,now)) null
        else selectedOperations(current,future,now)
    }

    private fun authorizeCandidate(nextGate: Gate) {
        if(nextGate==gate) return
        val value=JSONObject().put("generation",nextGate.generation).put("nextRevision",nextGate.nextRevision ?: JSONObject.NULL)
            .put("promotedRevision",nextGate.promotedRevision ?: JSONObject.NULL)
            .put("nextAt",nextGate.nextAt ?: JSONObject.NULL)
            .put("clientVersion", BuildConfig.VERSION_NAME)
        write(gateFile,value.toString().encodeToByteArray())
        gate=nextGate
        expectedActivation.value=gate.nextRevision?.let { revision->gate.nextAt?.let { at->ScheduledActivation(revision,at) } }
        pending.value=null
        if(verifiedScheduled.value?.let { (it.generation==gate.generation && it.snapshot.revision==gate.nextRevision) || it.snapshot.revision==gate.promotedRevision }!=true) {
            verifiedScheduled.value=null
            candidateFile.delete()
        }
    }

    suspend fun prefetchScheduled() = withContext(Dispatchers.IO) {
        pending.collectLatest { request ->
            if(request==null) return@collectLatest
            var failures=0
            while(true) {
                if(gate!=request.gate || request.snapshot.campaign?.endsAt?.let { it<=request.snapshot.now() }!=false) return@collectLatest
                try {
                    pruneCandidate(digests(request.snapshot)+digests(verifiedScheduled.value?.snapshot))
                    val roots=listOf(request.root)+origins.filter { it!=request.root }
                    var verified: OperationsSnapshot?=null
                    for(root in roots) {
                        try {
                            verified=withTimeout(OriginDeadline) { hydrate(request.snapshot,root,candidateDirectory,directory) }
                            break
                        } catch(error: TimeoutCancellationException) { currentCoroutineContext().ensureActive() }
                        catch(error: CancellationException) { throw error }
                        catch(_: Exception) { currentCoroutineContext().ensureActive() }
                    }
                    if(verified!=null && verified.campaign!=null) {
                        lock.withLock {
                            if(gate!=request.gate) return@withLock
                            write(candidateFile,request.json.encodeToByteArray())
                            verifiedScheduled.value=ScheduledOperations(request.gate.generation,request.at,verified)
                            syncStatus.value=syncStatus.value.substringBefore(" · 下期素材准备中")+" · 下期活动已缓存"
                        }
                        return@collectLatest
                    }
                } catch(error: CancellationException) { throw error }
                catch(_: Exception) { /* retry separately; never block current refresh */ }
                delay((5_000L shl failures).coerceAtMost(MaxRetryDelay))
                failures=(failures+1).coerceAtMost(5)
            }
        }
    }

    suspend fun refresh(): Pair<OperationsSnapshot?, Long> = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!enabled) return@withLock cached to RefreshPeriod
            val problems = mutableListOf<String>()
            var minimumRevision = cached?.revision ?: 0L
            for ((index, root) in origins.withIndex()) {
                val label = if (root == mirror) "Gitee 备用入口" else if (index == 0) "主入口" else "备用入口"
                var stage = "清单"
                try {
                    val next = withTimeout(OriginDeadline) {
                        val url = if (root == mirror) root else root.newBuilder().addQueryParameter("schema", "3")
                            .addQueryParameter("build", BuildConfig.VERSION_CODE.toString())
                            .addQueryParameter("version", BuildConfig.VERSION_NAME).build()
                        val json = JSONObject(get(url, MaxManifestBytes).decodeToString())
                        val receivedAt = System.currentTimeMillis()
                        if (root == mirror) {
                            val metadata = json.getJSONObject("mirror")
                            require(metadata.getString("channel") == mirrorChannel && metadata.getInt("version") == 1)
                            // A static mirror must not reuse an old server timestamp as a clock.
                            json.remove("serverNow")
                            cached?.serverOffset?.let { json.put("serverNow", receivedAt + it) }
                            json.remove("refreshAt")
                            (json.remove("versionedCampaign") as? JSONObject)?.takeIf(::matchesClientVersion)?.let {
                                json.put("campaign", it)
                            }
                            (json.remove("versionedNext") as? JSONObject)?.takeIf { matchesClientVersion(it.optJSONObject("campaign")) }?.let {
                                json.put("next", it)
                            }
                            listOfNotNull(json.optJSONObject("campaign"), json.optJSONObject("next")?.optJSONObject("campaign")).forEach { body ->
                                (body.remove("partialTheme") as? JSONObject)?.let { body.put("theme", it) }
                                for (field in listOf("scene", "brandScene", "theme")) body.optJSONObject(field)?.let {
                                    if (BuildConfig.VERSION_CODE !in it.getInt("minBuild")..it.getInt("maxBuild")) body.remove(field)
                                }
                            }
                        }
                        json.put("observedAt", receivedAt)
                        val snapshot = readOperations(json)
                        val previous = cached
                        val payload = json.get("campaign").toString()
                        val serverNow = receivedAt + snapshot.serverOffset
                        require(snapshot.revision >= minimumRevision)
                        minimumRevision = snapshot.revision
                        require(snapshot.campaign != null || previous?.campaign == null ||
                            snapshot.revision > previous.revision || serverNow >= previous.campaign.endsAt)
                        val candidate = nextMetadata(json, snapshot)
                        require(OperationsSchedulePolicy.acceptsGeneration(gate.generation,gate.nextRevision,
                            snapshot.generation,candidate?.second?.revision,snapshot.revision))
                        val promoted=verifiedScheduled.value?.snapshot?.revision?.takeIf { it==snapshot.revision && snapshot.campaign!=null }
                            ?: gate.promotedRevision?.takeIf { it==snapshot.revision && snapshot.campaign!=null }
                        val nextGate=Gate(snapshot.generation,candidate?.second?.revision,promoted,candidate?.first)
                        authorizeCandidate(nextGate)
                        json.optJSONArray("backgrounds")?.let { list ->
                            val entries = backgroundEntries(list)
                            if (entries != backgroundCatalog.value || snapshot.generation > backgroundGeneration) {
                                val previousRequest = backgroundPending.value
                                if (previousRequest?.generation != snapshot.generation || previousRequest.entries != entries) {
                                    backgroundPending.value = BackgroundRequest(snapshot.generation, entries, root)
                                }
                            }
                        }
                        val queued = if(candidate!=null && verifiedScheduled.value?.snapshot?.revision!=candidate.second.revision && pending.value?.gate!=nextGate) {
                            val body=json.getJSONObject("next").getJSONObject("campaign")
                            val metadata=JSONObject().put("schema",json.getInt("schema")).put("revision",candidate.second.revision)
                                .put("generation",snapshot.generation).put("at",candidate.first).put("campaign",body)
                                .put("observedAt",receivedAt)
                            if(json.has("serverNow")) metadata.put("serverNow",json.getLong("serverNow"))
                            Pending(nextGate,candidate.first,candidate.second,metadata.toString(),root)
                        } else null
                        // Start preparing the authenticated future revision even when
                        // the current revision is still downloading or an asset fails.
                        if (queued != null) pending.value = queued
                        // Keep current and future manifest files independent.
                        json.remove("next")
                        if (previous == null || snapshot.revision != previous.revision || snapshot.generation != previous.generation ||
                            cachedPayload != payload || (snapshot.campaign != null && previous.campaign == null)) {
                            stage = "素材"
                            prune(digests(previous) + digests(snapshot))
                            val verified = hydrate(snapshot, root, directory, candidateDirectory)
                            currentCoroutineContext().ensureActive()
                            stage = "缓存"
                            write(snapshotFile, json.toString().encodeToByteArray())
                            cached = verified
                            cachedPayload = payload
                            prune(digests(verified))
                        } else if (kotlin.math.abs(snapshot.serverOffset - previous.serverOffset) > 1000) {
                            stage = "缓存"
                            currentCoroutineContext().ensureActive()
                            write(snapshotFile, json.toString().encodeToByteArray())
                            cached = previous.copy(serverOffset = snapshot.serverOffset)
                        }
                        (json.optLong("refreshAt", serverNow + RefreshPeriod) - serverNow)
                            .coerceIn(1000, RefreshPeriod)
                    }
                    failures = 0
                    val state = if (cached?.let { it.campaign?.at(it.now()) } == true) "活动已就绪" else "当前无生效活动"
                    val nextState=if(verifiedScheduled.value?.let { it.snapshot.revision==gate.nextRevision }==true) " · 下期活动已缓存" else if(gate.nextRevision!=null) " · 下期素材准备中" else ""
                    syncStatus.value = "$label · $state · 修订 ${cached?.revision}$nextState"
                    return@withLock cached to next
                } catch (_: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    problems += "$label $stage 超时"
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    val reason = when (error) {
                        is UnknownHostException -> "DNS 解析失败"
                        is SocketTimeoutException -> "连接或读取超时"
                        is SSLException -> "TLS 校验失败"
                        is OperationsHttpError -> "HTTP ${error.code}"
                        is IOException -> if (stage == "缓存") "写入失败" else "连接或读取失败"
                        else -> "数据校验失败"
                    }
                    problems += "$label $stage $reason"
                }
            }
            val retry = (5_000L shl failures).coerceAtMost(MaxRetryDelay)
            failures = (failures + 1).coerceAtMost(5)
            val retained = cached?.let { "保留缓存修订 ${it.revision}" } ?: "暂无可用缓存"
            syncStatus.value = "${problems.joinToString("；")} · $retained · ${retry / 1000} 秒后重试"
            Log.w("PrologueOperations", syncStatus.value)
            cached to retry
        }
    }

    private fun digests(snapshot: OperationsSnapshot?): Set<String> = snapshot?.campaign?.let { campaign ->
        (campaign.assets.values + campaign.scene?.files.orEmpty().keys +
            campaign.theme?.files.orEmpty().map { it.digest } + listOfNotNull(campaign.backgroundAsset)).toSet()
    }.orEmpty()

    private fun pruneCandidate(keep: Set<String>) {
        candidateDirectory.listFiles()?.filter { assetDigest.matches(it.name) && it.name !in keep }?.forEach(File::delete)
    }

    private fun prune(keep: Set<String>) {
        directory.listFiles()?.filter { assetDigest.matches(it.name) && it.name !in keep }?.forEach(File::delete)
    }

    private suspend fun hydrate(snapshot: OperationsSnapshot, root: HttpUrl?, targetDirectory: File = directory, reuseDirectory: File? = null): OperationsSnapshot {
        val campaign = snapshot.campaign ?: return snapshot
        if (campaign.endsAt <= snapshot.now()) return snapshot.copy(campaign = null)
        val files = campaign.scene?.files.orEmpty()
        val loaded = (campaign.assets.values + files.keys).distinct().associateWith { digest ->
            val displayWidth = campaign.scene?.layers.orEmpty().filter { digest in it.images }.maxOfOrNull { it.width }
                ?.let { (it * 4).coerceIn(64, 1280) } ?: 1280
            val requirePng = campaign.scene?.let { scene ->
                scene.fullBrand && scene.layers.any { !it.opening && digest in it.images }
            } == true
            raster(root, digest, files[digest]?.size, files[digest]?.path, targetDirectory, reuseDirectory) {
                decode(it, displayWidth, requirePng)
            }
        }
        val artwork = campaign.theme?.let { theme ->
            for (asset in theme.files.distinctBy { it.digest }) {
                raster(root, asset.digest, asset.bytes, null,targetDirectory,reuseDirectory) { bytes ->
                    val limits = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, limits)
                    check(limits.outWidth == asset.width && limits.outHeight == asset.height)
                    check(limits.outMimeType in setOf("image/png", "image/jpeg"))
                }
            }
            ThemeArtwork(theme, targetDirectory)
        }
        val background = campaign.backgroundAsset?.let { digest ->
            raster(root, digest, null, null, targetDirectory, reuseDirectory) { decode(it, 1920) }
        }
        val bitmaps = campaign.assets.mapValues { (_, digest) -> loaded.getValue(digest) }
        return snapshot.copy(bitmaps = bitmaps, holidayImages = loaded.filterKeys(files::containsKey), themeArtwork = artwork, background = background)
    }

    private suspend fun <T> raster(
        root: HttpUrl?, digest: String, expectedSize: Int?, declaredPath: String? = null,
        targetDirectory: File = directory, reuseDirectory: File? = null,
        validate: (ByteArray) -> T,
    ): T {
        currentCoroutineContext().ensureActive()
        val path = "$manifestPath-asset/$digest"
        require(declaredPath == null || declaredPath == path)
        val file = targetDirectory.resolve(digest)
        fun verified(bytes: ByteArray) = (expectedSize == null || bytes.size == expectedSize) && matchesDigest(bytes, digest)
        val stored = runCatching { file.takeIf { it.length() in 1..MaxAssetBytes.toLong() }?.readBytes() }.getOrNull()
        if (stored != null && verified(stored)) return validate(stored)
        val reused=runCatching { reuseDirectory?.resolve(digest)?.takeIf { it.length() in 1..MaxAssetBytes.toLong() }?.readBytes() }.getOrNull()
        if(reused!=null && verified(reused)) {
            val value=validate(reused)
            write(AtomicFile(file),reused)
            return value
        }

        val endpoint = checkNotNull(root) { "Missing verified local asset" }
        val assetUrl = if (endpoint == mirror) endpoint.resolve("assets/$digest") else endpoint.resolve(path)
        val bytes = get(checkNotNull(assetUrl), MaxAssetBytes)
        check(verified(bytes))
        val value = validate(bytes)
        currentCoroutineContext().ensureActive()
        write(AtomicFile(file), bytes)
        return value
    }

    private class OperationsHttpError(val code: Int) : IOException()

    private suspend fun get(url: HttpUrl, limit: Int): ByteArray = suspendCancellableCoroutine { continuation ->
        val target = if (url.host() == "gitee.com" && url.encodedPath().startsWith(
            "/zanekkz/prologue-operations-assets/raw/master/$mirrorChannel/")) {
            url.newBuilder().host("raw.giteeusercontent.com").build()
        } else url
        val call = client.newCall(Request.Builder().url(target).build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                try {
                    val bytes = response.use {
                        if (!it.isSuccessful) throw OperationsHttpError(it.code())
                        val body = it.body() ?: error("Missing operations response")
                        check(body.contentLength() <= limit)
                        body.byteStream().use { input ->
                            val output = ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                check(output.size() + count <= limit)
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        }
                    }
                    continuation.resume(bytes)
                } catch (error: Exception) {
                    continuation.resumeWithException(error)
                }
            }
        })
    }

    private fun decode(bytes: ByteArray, displayWidth: Int, requirePng: Boolean = false): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        check(options.outWidth in 1..1920 && options.outHeight in 1..1080)
        check(options.outMimeType in setOf("image/png", "image/jpeg"))
        check(!requirePng || options.outMimeType == "image/png")
        var sample = if (displayWidth <= 1280 && (options.outWidth > 1280 || options.outHeight > 720)) 2 else 1
        while (options.outWidth / (sample * 2) >= displayWidth) sample *= 2
        options.inSampleSize = sample
        options.inJustDecodeBounds = false
        return checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
    }

    private fun matchesDigest(bytes: ByteArray, expected: String): Boolean = hashBytes(bytes) == expected

    private fun hashBytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            String.format(Locale.ROOT, "%02x", it.toInt() and 0xff)
        }

    private fun write(file: AtomicFile, bytes: ByteArray) {
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (failure: IOException) {
            file.failWrite(output)
            throw failure
        }
    }
}
