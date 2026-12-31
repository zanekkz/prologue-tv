package dev.prologue

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import com.google.gson.Gson
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import dev.prologue.model.Film
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private fun networkFailure(error: IOException): String {
    val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
    return when {
        causes.any { it is UnknownHostException } -> "DNS 解析失败（${causes.first { it is UnknownHostException }.message.orEmpty()}）"
        causes.any { it is SSLException } -> "TLS 握手失败（${causes.first { it is SSLException }.javaClass.simpleName}）"
        causes.any { it is SocketTimeoutException || (it is InterruptedIOException && it.message.orEmpty().contains("timeout", true)) } -> "请求超时"
        causes.any { it is ConnectException } -> "连接失败（${causes.first { it is ConnectException }.message.orEmpty()}）"
        else -> "网络 I/O 失败（${causes.firstOrNull()?.javaClass?.simpleName ?: error.javaClass.simpleName}）"
    }
}

internal data class BackdropQuery(val title: String, val year: String, val category: String, val genre: String)
internal val Film.artworkQuery get() = BackdropQuery(title, year, category, genre)

internal const val TMDB_API_BASE_URL = "https://api.tmdb.org/3"
internal const val TMDB_IMAGE_BASE_URL = "https://image.tmdb.org/t/p"

internal enum class TmdbImageSize(val upstream: String, val landscape: Boolean = false) {
    Poster("w500"), Backdrop("w1280", landscape = true), HeroOriginal("original", landscape = true), Still("w500", landscape = true), Logo("w500")
}

internal data class TmdbImage(val path: String, val size: TmdbImageSize) {
    val directUrl get() = "$TMDB_IMAGE_BASE_URL/${size.upstream}$path"
}

internal data class TmdbHero(val image: TmdbImage, val mayContainText: Boolean)
internal data class TmdbArtworkSet(
    val backdrop: TmdbImage?,
    val logo: TmdbImage?,
    val heroes: List<TmdbHero>,
    val heroLogos: List<TmdbImage> = emptyList(),
)

internal data class DetailPerson(val id: Int, val name: String, val role: String, val profile: TmdbImage?)
internal data class DetailCredits(val cast: List<DetailPerson>, val directors: List<String>, val writers: List<String>)
internal data class DetailMetadata(
    val title: String, val originalTitle: String, val overview: String,
    val facts: List<Pair<String, String>>, val production: List<Pair<String, String>>,
    val seasons: List<TvSeason> = emptyList(),
    val mainlandTitle: String? = null,
)

private fun JSONObject.entries(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull(array::optJSONObject)
}

private fun JSONObject.field(key: String) = optString(key).trim().takeUnless { it == "null" }.orEmpty()


internal data class TmdbId(val kind: String, val id: Int)
internal data class TmdbWork(
    val id: TmdbId,
    val film: Film,
    val originalTitle: String,
    val poster: TmdbImage?,
    val backdrop: TmdbImage?,
    val genres: Set<Int>,
    val date: String = "",
    val votes: Int = 0,
    val popularity: Double = 0.0,
    val originalLanguage: String = "",
    val score: Double = 0.0,
)

private data class TmdbMatch(val id: TmdbId, val poster: TmdbImage?, val backdrop: TmdbImage?, val genres: Set<Int>)
private data class TmdbImages(val backdrop: TmdbImage?, val logo: TmdbImage?, val heroes: List<TmdbHero>, val gallery: List<TmdbImage>, val heroLogos: List<TmdbImage>)
private val rasterPath = Regex("/[A-Za-z0-9_.-]+\\.(jpg|jpeg|png|webp)")
private val alphaPath = Regex("/[A-Za-z0-9_.-]+\\.png")

private fun tmdbImage(path: String, size: TmdbImageSize): TmdbImage? =
    path.takeIf { (if (size == TmdbImageSize.Logo) alphaPath else rasterPath).matches(it) }
        ?.let { TmdbImage(it, size) }

private val TmdbV3ApiKey = Regex("[0-9a-fA-F]{32}")
private val TmdbReadToken = Regex("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")

internal fun validTmdbCredential(value: String): Boolean =
    TmdbV3ApiKey.matches(value) || TmdbReadToken.matches(value)

private const val MANUAL_MODE = "manual_mode"
private const val CUSTOM_CREDENTIAL = "read_token"
private const val USE_TMDB_SERVICE = "@prologue-server"
private const val HOME_FEED_MAX_AGE = 6 * 3_600_000L

internal fun tmdbRequest(url: HttpUrl.Builder, credential: String, serviceUrl: String = ""): Request {
    val request = Request.Builder()
    if (credential == USE_TMDB_SERVICE) {
        val service = requireNotNull(HttpUrl.parse(serviceUrl))
        val localFixture = BuildConfig.DEBUG && service.scheme() == "http" && service.host() == "127.0.0.1"
        require((service.scheme() == "https" || localFixture) && service.encodedPath() == "/3")
        // Preserve the /3 path and query, but never attach a key to the facade.
        return request.url(url.scheme(service.scheme()).host(service.host()).port(service.port()).build()).build()
    }
    if (TmdbV3ApiKey.matches(credential)) {
        url.addQueryParameter("api_key", credential)
    } else {
        request.header("Authorization", "Bearer $credential")
    }
    return request.url(url.build()).build()
}

internal class TmdbArtwork(context: Context) {
    private val serviceUrl = context.getString(R.string.tmdb_service_url).trim()
    private val defaultCredential = if (serviceUrl.isNotBlank()) USE_TMDB_SERVICE else ""
    private val preferences = context.getSharedPreferences("tmdb", Context.MODE_PRIVATE)
    private val homeCache = context.getSharedPreferences("tmdb_home", Context.MODE_PRIVATE)
    private val sourceMatches = WorkMatchCache(context, "tmdb-source-matches-v2")
    private val titles = WorkMatchCache(context, "tmdb-titles-zh-CN-v1")
    private fun TmdbId.titleKey() = "$kind:$id"
    private val homeLocks = List(4) { Mutex() }
    private val homeRequests = Semaphore(2)
    private val seriesCache = WorkMatchCache(context, "tmdb-tv-zh-CN-v1")
    private var recommendationAttemptAt: Long? = null
    private var recommendationSession: CredentialSession? = null
    private var refreshedRecommendations: HomeRecommendations? = null
    private val client = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false)
        .addNetworkInterceptor(dev.prologue.analytics.UsageAnalytics.get(context).networkMeasurement(image = false))
        .apply {
            if (BuildConfig.DEBUG) eventListener(object : EventListener() {
                override fun responseHeadersEnd(call: Call, response: okhttp3.Response) {
                    Log.d("PrologueTmdb", "${call.request().url().host()}${call.request().url().encodedPath()} HTTP ${response.code()}")
                }

                override fun callFailed(call: Call, ioe: IOException) {
                    val reason = if (ioe is java.io.InterruptedIOException) "timeout" else if (call.isCanceled()) "cancelled" else networkFailure(ioe)
                    Log.w("PrologueTmdb", "${call.request().url().encodedPath()} $reason")
                }
            })
        }.build()
    // Keep foreground metadata out of the recommendation queue. Same HTTPS endpoint and quotas.
    private val builtin by lazy {
        client.newBuilder().callTimeout(11, TimeUnit.SECONDS).connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS).build()
    }
    private data class Cached<T>(val value: T?, val expires: Long)
    private class CredentialSession(val credential: String) {
        val matches = LruCache<BackdropQuery, Cached<TmdbMatch>>(64)
        val images = LruCache<TmdbId, Cached<TmdbImages>>(64)
        val detailMetadata = LruCache<TmdbId, Cached<DetailMetadata>>(32)
        val credits = LruCache<TmdbId, Cached<DetailCredits>>(32)
        val searchLocks = List(4) { Mutex() }
        val metadataLocks = List(4) { Mutex() }
        val imageLocks = List(4) { Mutex() }
    }
    private val heroOverrides by lazy {
        runCatching {
            context.assets.open("tmdb-hero-overrides.json").bufferedReader().use { JSONObject(it.readText()) }
        }.getOrNull()
    }

    @Volatile private var custom = preferences.getString(CUSTOM_CREDENTIAL, null)
        ?.trim()?.takeIf { it.isNotEmpty() }
    @Volatile private var session = CredentialSession(
        if (custom != null && (!hasBuiltInCredential || preferences.getBoolean(MANUAL_MODE, true)))
            requireNotNull(custom) else defaultCredential
    )

    var credentialRevision by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    val customCredential: String? get() = custom
    val hasBuiltInCredential: Boolean get() = defaultCredential.isNotEmpty()

    val usesManualKey: Boolean get() = session.credential != USE_TMDB_SERVICE

    @Synchronized
    fun configure(credential: String?, manual: Boolean): Boolean {
        if (credential != null && !validTmdbCredential(credential)) return false
        if (manual && credential == null && hasBuiltInCredential || !manual && !hasBuiltInCredential) return false
        val editor = preferences.edit().putBoolean(MANUAL_MODE, manual)
        if (credential == null) editor.remove(CUSTOM_CREDENTIAL)
        else editor.putString(CUSTOM_CREDENTIAL, credential)
        if (!editor.commit()) return false
        custom = credential
        session = CredentialSession(if (manual) credential.orEmpty() else defaultCredential)
        credentialRevision++
        return true
    }

    suspend fun testApiConnection(manual: Boolean, candidate: String?): String {
        val credential = if (manual) candidate.orEmpty() else defaultCredential
        if (credential.isEmpty()) return "TMDB API：未配置服务或凭据"
        val url = HttpUrl.parse("$TMDB_API_BASE_URL/authentication")!!.newBuilder()
        return statusRequest(tmdbRequest(url, credential, serviceUrl), "TMDB API") { code, _ ->
            when (code) {
                in 200..299 -> "TMDB API：正常（HTTP $code）"
                401 -> "TMDB API：认证失败（HTTP 401）"
                403 -> "TMDB API：无权访问（HTTP 403）"
                429 -> "TMDB API：请求过于频繁（HTTP 429）"
                503 -> "TMDB API：服务暂不可用（HTTP 503）"
                else -> "TMDB API：HTTP $code"
            }
        }
    }

    private suspend fun statusRequest(
        request: Request,
        label: String,
        responseMessage: (Int, okhttp3.Response) -> String,
    ): String = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        call.timeout().timeout(15, TimeUnit.SECONDS)
        Log.i("PrologueTmdbStatus", "$label request ${request.url().host()}${request.url().encodedPath()}")
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: Call, error: IOException) {
                val reason = networkFailure(error)
                Log.w("PrologueTmdbStatus", "$label failed: $reason")
                if (continuation.isActive) continuation.resume("$label：$reason")
            }

            override fun onResponse(call: Call, response: okhttp3.Response) {
                response.use {
                    Log.i("PrologueTmdbStatus", "$label response HTTP ${it.code()} ${request.url().host()}${request.url().encodedPath()}")
                    if (continuation.isActive) continuation.resume(responseMessage(it.code(), it))
                }
            }
        })
    }

    suspend fun poster(query: BackdropQuery): TmdbImage? {
        val current = session
        return match(current, query)?.poster?.takeIf { current === session }
    }

    suspend fun images(query: BackdropQuery, home: Boolean = false): TmdbArtworkSet? {
        val current = session
        val match = match(current, query) ?: return null
        return images(current, match.id, match.backdrop, home)
    }

    suspend fun work(query: BackdropQuery, cacheKey: String? = null): TmdbWork? = withTimeoutOrNull(10_000) {
        val current = session
        if (current.credential.isBlank()) return@withTimeoutOrNull null
        val lockKey = cacheKey?.hashCode() ?: query.hashCode()
        current.searchLocks[(lockKey and Int.MAX_VALUE) % current.searchLocks.size].withLock {
            if (current !== session) return@withLock null
            val stored = cacheKey?.let { withContext(Dispatchers.IO) { sourceMatches.get("v3:$it") } }
            if (stored?.negative == true) return@withLock null
            stored?.let { entry ->
                runCatching {
                    heroGson.fromJson(entry.value, TmdbWork::class.java)
                        ?.takeIf { it.id.id > 0 && it.film.title.isNotBlank() }
                }.getOrNull()?.let { return@withLock it }
            }
            val (result, completed) = withContext(Dispatchers.Default) { findSourceWork(current, query) }
            if (current !== session) return@withLock null
            if (cacheKey != null && completed) withContext(Dispatchers.IO) {
                if (result == null) {
                    sourceMatches.put("v3:$cacheKey", WorkMatchCache.Entry("", negative = true), 120_000L)
                } else if (matchYear.containsMatchIn(query.year) || parseMatchTitle(query.title).taggedYear != null) {
                    sourceMatches.put("v3:$cacheKey", WorkMatchCache.Entry(heroGson.toJson(result), negative = false),
                        7 * 24 * 60 * 60_000L)
                }
            }
            result
        }
    }

    suspend fun searchResultPoster(query: BackdropQuery): TmdbImage? {
        val title = parseMatchTitle(query.title)
        val reportedYear = matchYear.find(query.year)?.value?.toInt()
        if (title.taggedYear != null && reportedYear != null && title.taggedYear != reportedYear) return null
        val year = title.taggedYear ?: reportedYear
        // A named season is independently verified by findSourceWork; a bare title needs a year.
        if (year == null && title.season == null) return null
        val current = session
        val work = work(query, "search-poster:${title.key}:${title.season}:$year:${sourceKind(query.category)}")
            ?: return null
        if (current !== session) return null
        val season = title.season ?: return work.poster
        if (work.id.kind != "tv") return null
        val data = requestJson("/tv/${work.id.id}/season/$season", current.credential, 1024 * 1024L) {
            addQueryParameter("language", "zh-CN")
        } ?: return null
        if (current !== session || data.optInt("season_number", -1) != season) return null
        return tmdbImage(data.field("poster_path"), TmdbImageSize.Poster)
    }

    private suspend fun findSourceWork(current: CredentialSession, query: BackdropQuery): Pair<TmdbWork?, Boolean> {
        val title = parseMatchTitle(query.title)
        if (title.key.isBlank() || title.season?.let { it !in 1..99 } == true) return null to true
        val reportedYear = matchYear.find(query.year)?.value?.toInt()
        val expectedYear = title.taggedYear ?: reportedYear
        if (title.taggedYear != null && reportedYear != null && title.taggedYear != reportedYear) return null to true
        val categoryKind = sourceKind(query.category)
        if (title.season != null && categoryKind == "movie") return null to true
        val expectedKind = if (title.season != null) "tv" else categoryKind
        suspend fun fetch(path: String, parameters: HttpUrl.Builder.() -> Unit): JSONObject? =
            requestJson(path, current.credential, 1024 * 1024L, parameters)

        val candidates = linkedMapOf<TmdbId, TmdbWork>()
        val terms = listOf(title.base, simplifiedTitle(title.base),
            title.base.replace(Regex("[·・:：–—_]+"), " ").trim()).distinct()
        var completed = true
        val searchPath = expectedKind?.let { "/search/$it" } ?: "/search/multi"
        for (term in terms) {
            val response = fetch(searchPath) {
                addQueryParameter("query", term)
                addQueryParameter("language", if (term.all { it.code < 128 }) "en-US" else "zh-CN")
                addQueryParameter("include_adult", "false")
                if (expectedYear != null && expectedKind != null && (title.season ?: 1) <= 1) {
                    val yearParameter = if (expectedKind == "tv" && (title.season ?: 1) <= 1)
                        "first_air_date_year" else "year"
                    addQueryParameter(yearParameter, expectedYear.toString())
                }
            }
            if (response == null) {
                completed = false
                continue
            }
            for (candidate in parseWorks(response, expectedKind)) {
                if (expectedKind != null && candidate.id.kind != expectedKind) continue
                val year = matchYear.find(candidate.film.year)?.value?.toInt()
                if (expectedYear != null && (title.season ?: 1) <= 1 && year != expectedYear) continue
                if (expectedYear != null && (title.season ?: 1) > 1 && year != null && year > expectedYear) continue
                candidates.getOrPut(candidate.id) { candidate }
            }
            if ((title.season ?: 1) <= 1 && candidates.values.any {
                    matchTitleKey(it.film.title) == title.key || matchTitleKey(it.originalTitle) == title.key
                }) break
        }
        val exact = candidates.values.filter {
            matchTitleKey(it.film.title) == title.key || matchTitleKey(it.originalTitle) == title.key
        }
        val checkingAliases = exact.isEmpty()
        val pool = if (!checkingAliases) exact else {
            // A search result returned for an alias needs independent year/type and title evidence.
            if (expectedYear == null) return null to true
            candidates.values.toList()
        }
        if (pool.isEmpty()) return null to completed
        if (pool.size > 3 || (title.season == null && !checkingAliases && pool.size > 1)) return null to true
        val matches = mutableListOf<TmdbWork>()
        for (candidate in pool) {
            val id = candidate.id
            val data = fetch("/${id.kind}/${id.id}") {
                addQueryParameter("language", "zh-CN")
                if (checkingAliases) addQueryParameter("append_to_response", "translations,alternative_titles")
                else if (id.kind != "tv") addQueryParameter("append_to_response", "translations")
            } ?: return null to false
            if (checkingAliases && title.key !in reverseTitleAliases(data, id.kind).map(::matchTitleKey)) continue
            if (title.season != null) {
                val season = data.entries("seasons").firstOrNull { it.optInt("season_number", -1) == title.season }
                    ?: continue
                val firstAir = matchYear.find(season.field("air_date"))?.value?.toInt()
                val seriesYear = matchYear.find(data.field("first_air_date"))?.value?.toInt()
                if (expectedYear != null && expectedYear != firstAir && expectedYear != seriesYear) continue
            }
            if (data.optInt("id") == id.id && current === session) {
                current.detailMetadata.put(id, cached(detailMetadataFrom(data, id.kind == "tv"), true))
            }
            val genres = data.entries("genres").mapNotNull { it.optInt("id").takeIf { value -> value > 0 } }
            data.put("genre_ids", org.json.JSONArray(genres))
            parseWorks(JSONObject().put("results", org.json.JSONArray().put(data)), id.kind)
                .firstOrNull()?.takeIf { it.id == id }?.let(matches::add)
        }
        return matches.singleOrNull() to completed
    }

    suspend fun detailCredits(id: TmdbId): DetailCredits? {
        val current = session
        if (current.credential.isBlank()) return null
        current.credits.get(id)?.takeIf { it.expires > SystemClock.elapsedRealtime() }?.let { return it.value }
        val data = requestJson("/${id.kind}/${id.id}/credits", current.credential, 512 * 1024L) {
            addQueryParameter("language", "zh-CN")
        }
        if (session !== current) return null
        val credits = data?.let { response ->
            val crew = response.entries("crew")
            val cast = response.entries("cast").mapNotNull { person ->
                val name = person.field("name")
                if (name.isEmpty()) null else DetailPerson(
                    person.optInt("id"), name, person.field("character"),
                    tmdbImage(person.field("profile_path"), TmdbImageSize.Poster),
                )
            }.distinctBy { it.id to it.name }.take(12)
            DetailCredits(
                cast,
                crew.filter { it.field("job") == "Director" }.map { it.field("name") }.filter(String::isNotEmpty).distinct(),
                crew.filter { it.field("department") == "Writing" }.map { it.field("name") }.filter(String::isNotEmpty).distinct(),
            )
        }
        current.credits.put(id, cached(credits, data != null))
        return credits
    }

    suspend fun detailGallery(id: TmdbId): List<TmdbImage> {
        val current = session
        if (current.credential.isBlank()) return emptyList()
        images(current, id, null)
        return if (current === session) current.images.get(id)?.value?.gallery.orEmpty() else emptyList()
    }

    fun cachedDetailMetadata(id: TmdbId): DetailMetadata? = session.detailMetadata.get(id)?.value

    fun cachedMainlandTitle(id: TmdbId): String? =
        cachedDetailMetadata(id)?.mainlandTitle ?: titles.get(id.titleKey())?.value?.takeIf(String::isNotBlank)

    suspend fun heroTitle(id: TmdbId): String? {
        titles.get(id.titleKey())?.let { return it.value.takeIf(String::isNotBlank) }
        return detailMetadata(id)?.mainlandTitle
    }

    suspend fun detailMetadata(id: TmdbId): DetailMetadata? {
        val current = session
        return current.metadataLocks[(id.hashCode() and Int.MAX_VALUE) % current.metadataLocks.size].withLock {
            if (session !== current) null else fetchMetadata(id)
        }
    }

    private suspend fun fetchMetadata(id: TmdbId): DetailMetadata? {
        val current = session
        if (current.credential.isBlank()) return null
        current.detailMetadata.get(id)?.takeIf { it.expires > SystemClock.elapsedRealtime() }?.let { return it.value }
        val lightweight = id.kind == "tv" && current.credential == USE_TMDB_SERVICE
        if (lightweight) {
            val stored = withContext(Dispatchers.IO) {
                seriesCache.get(id.titleKey())?.let { entry ->
                    runCatching { detailMetadataFrom(JSONObject(entry.value), true) }.getOrNull()
                }
            }
            if (stored != null && current === session) {
                current.detailMetadata.put(id, cached(stored, true))
                return stored
            }
        }
        val response = requestJson("/${id.kind}/${id.id}", current.credential, 1024 * 1024L) {
            addQueryParameter("language", "zh-CN")
            if (!lightweight) addQueryParameter("append_to_response", "translations")
        } ?: if (!lightweight && id.kind == "tv" && current === session) {
            // A large translations response can fail even though the smaller season catalogue is reachable.
            requestJson("/tv/${id.id}", current.credential, 512 * 1024L) {
                addQueryParameter("language", "zh-CN")
            }
        } else null
        if (current !== session) return null
        val result = response?.takeIf { it.optInt("id") == id.id }?.let {
            withContext(Dispatchers.Default) { detailMetadataFrom(it, id.kind == "tv") }
        }
        if (result != null) withContext(Dispatchers.IO) {
            if (lightweight && result.seasons.isNotEmpty() && response != null) {
                val raw = response.toString()
                if (raw.length < 32768) seriesCache.put(id.titleKey(), WorkMatchCache.Entry(raw, false), 6 * 3600_000L)
            }
            val title = result.mainlandTitle
            if (title != null || titles.get(id.titleKey()) == null) {
                titles.put(id.titleKey(), WorkMatchCache.Entry(title.orEmpty(), title == null),
                    if (title == null) 3_600_000L else 86_400_000L)
            }
        }
        current.detailMetadata.put(id, cached(result, result != null))
        return result
    }

    fun cachedDetailArtwork(work: TmdbWork): TmdbArtworkSet {
        val artwork = session.images.get(work.id)?.value
        return TmdbArtworkSet(artwork?.backdrop ?: work.backdrop, artwork?.logo, emptyList(), artwork?.heroLogos.orEmpty())
    }

    suspend fun images(work: TmdbWork, home: Boolean = false): TmdbArtworkSet? = images(session, work.id, work.backdrop, home)

    private suspend fun images(current: CredentialSession, id: TmdbId, backdrop: TmdbImage?, home: Boolean = false): TmdbArtworkSet? {
        val images = current.imageLocks[(id.hashCode() and Int.MAX_VALUE) % current.imageLocks.size].withLock {
            current.images.get(id)?.takeIf { it.expires > SystemClock.elapsedRealtime() }?.let {
                return@withLock it.value
            }
            if (current !== session) return@withLock null
            val key = "hero-art:${id.kind}:${id.id}"
            val stored = withContext(Dispatchers.Default) {
                homeCache.getString(key, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            }
            val fresh = System.currentTimeMillis() - homeCache.getLong("$key:time", 0) in 0 until 86_400_000L
            val json = if (stored != null && fresh) stored else requestJson(
                "/${id.kind}/${id.id}/images", current.credential, 2L * 1024 * 1024,
            ) {}?.also { response ->
                if (home && current === session) withContext(Dispatchers.IO) {
                    // Persist only the fields needed to re-run the existing artwork selection.
                    val edit = homeCache.edit().putString(key, response.toString())
                        .putLong("$key:time", System.currentTimeMillis())
                    homeCache.all.entries.filter { it.key.startsWith("hero-art:") &&
                        it.key.endsWith(":time") && it.key != "$key:time" }
                        .sortedByDescending { it.value as? Long ?: 0L }.drop(23).forEach {
                            edit.remove(it.key).remove(it.key.removeSuffix(":time"))
                        }
                    edit.apply()
                }
            } ?: stored
            val result = json?.let { withContext(Dispatchers.Default) { selectImages(it) } }
            current.images.put(id, cached(result, result != null))
            result
        }
        if (current !== session) return null
        val override = heroOverrides?.optJSONObject("${id.kind}:${id.id}")?.let {
            tmdbImage(it.optString("path"), TmdbImageSize.Backdrop)?.let { image ->
                TmdbHero(image, it.optBoolean("containsText", true))
            }
        }
        return TmdbArtworkSet(
            images?.backdrop ?: backdrop, images?.logo,
            (listOfNotNull(override) + images?.heroes.orEmpty() +
                listOfNotNull(backdrop?.let { TmdbHero(it, false) }))
                .distinctBy { it.image.path },
            heroLogos = images?.heroLogos.orEmpty(),
        )
    }

    private data class HomeFeed(
        val path: String, val kind: String?, val key: String = path,
        val filters: Map<String, String> = emptyMap(),
    )

    private val regionalLanguages = listOf("zh", "ko", "ja")
    private fun discover(kind: String, key: String, filters: Map<String, String>, regional: Boolean): List<HomeFeed> =
        (listOf("") + if (regional) regionalLanguages else emptyList()).map { language ->
            HomeFeed("/discover/$kind", kind, "$key:$kind:$language",
                filters + if (language.isEmpty()) emptyMap() else mapOf("with_original_language" to language))
        }

    private fun regionalPopular(kind: String) = discover(kind, "regional-popular",
        mapOf("sort_by" to "popularity.desc", "vote_count.gte" to "50"), true).drop(1)

    private val heroFeeds = listOf(
        HomeFeed("/trending/all/week", null, "hero:/trending/all/week"),
        HomeFeed("/movie/popular", "movie", "hero:/movie/popular"),
        HomeFeed("/tv/popular", "tv", "hero:/tv/popular"),
    ) + listOf("movie", "tv").flatMap(::regionalPopular)

    private data class HeroSelection(val window: Long, val count: Int, val works: List<TmdbWork>)
    private data class HeroHistory(val day: Long, val order: List<String>, val ids: List<String>)
    private data class HeroSchedule(val selection: HeroSelection, val history: List<HeroHistory>)

    private val heroGson = Gson()
    private val heroSelectionLock = Mutex()
    private val restoredHeroSchedule by lazy {
        homeCache.getString("hero:schedule", null)?.let {
            runCatching { heroGson.fromJson(it, HeroSchedule::class.java) }.getOrNull()
        }
    }
    @Volatile private var heroSchedule: HeroSchedule? = null
    private var heroFeedRetryAt = 0L
    private var heroFeedSession: CredentialSession? = null
    private var heroSelectionRetryAt = 0L
    private var preparationOffset = 0
    private var heroSelectionAttempt: Pair<Long, Int>? = null

    private suspend fun heroPool(count: Int): List<TmdbWork> = withContext(Dispatchers.Default) {
        val today = homeDates().today
        val eligible: (TmdbWork) -> Boolean = { it.backdrop != null && it.homeEligible(today) }
        (heroFeeds.flatMap { feed ->
            cachedHome(feed.key, feed.kind).filter(eligible)
        } + heroPageFeeds.flatMap { cachedHome(it.key, it.kind).filter(eligible) } +
            (recentFeeds(homeDates()) + ratedFeeds + trendingFeeds.filterNot { it in heroFeeds })
                .flatMap { cachedHome(it.key, it.kind).filter(eligible).take(count) }).distinctBy { it.id }
    }

    suspend fun cachedHero(): List<TmdbWork> = withContext(Dispatchers.Default) {
        val schedule = heroSchedule ?: restoredHeroSchedule
        if (schedule != null) {
            val today = homeDates().today
            return@withContext schedule.selection.works.filter { it.backdrop != null && it.homeEligible(today) }
        }
        val order = homeCache.getString("hero:order", null).orEmpty()
        if (order.isBlank()) return@withContext emptyList()
        val pool = heroPool(HeroCounts.last()).associateBy { it.film.id }
        order.split(",").mapNotNull(pool::get)
    }

    private val heroPageFeeds = heroFeeds.drop(1).take(2).map {
        it.copy(key = "${it.key}:page2", filters = mapOf("page" to "2"))
    }

    suspend fun refreshHeroFeeds(count: Int, networkRecovered: Boolean) {
        val current = session
        val remaining = heroFeedRetryAt - SystemClock.elapsedRealtime()
        if (heroFeedSession === current && remaining > 0) {
            if (!networkRecovered) return
            delay((remaining - 840_000L).coerceAtLeast(0))
        }
        if (session !== current) return
        heroFeedSession = current
        heroFeedRetryAt = SystemClock.elapsedRealtime() + 900_000L
        for (feed in heroFeeds) {
            if (session !== current) return
            home(feed.path, feed.kind, feed.key, HeroRefreshWindowMs, feed.filters)
        }
        for (feed in heroPageFeeds) {
            if (session !== current || heroPool(count).size >= count * 3) break
            home(feed.path, feed.kind, feed.key, HeroRefreshWindowMs, feed.filters)
        }
    }

    suspend fun selectHero(
        count: Int,
        networkRecovered: Boolean,
        prepareFirst: suspend (TmdbWork) -> Boolean,
    ): List<TmdbWork> = heroSelectionLock.withLock {
        val now = System.currentTimeMillis()
        val window = now / HeroRefreshWindowMs
        val day = (now + java.util.TimeZone.getDefault().getOffset(now)) / 86_400_000L
        val existing = cachedHero()
        val saved = heroSchedule ?: restoredHeroSchedule
        if (saved?.selection?.window == window && saved.selection.count == count && existing.isNotEmpty() &&
            saved.history.firstOrNull()?.day == day && existing.size == count) return@withLock existing
        val started = SystemClock.elapsedRealtime()
        val attempt = window to count
        if (!networkRecovered && heroSelectionAttempt == attempt && started < heroSelectionRetryAt) {
            return@withLock existing
        }
        if (heroSelectionAttempt != attempt || networkRecovered) preparationOffset = 0
        heroSelectionAttempt = attempt
        heroSelectionRetryAt = started + if (existing.isEmpty()) 15_000L else 120_000L
        val pool = heroPool(count)
        if (pool.isEmpty()) {
            heroSelectionAttempt = null
            return@withLock existing
        }
        val previousOrder = existing.map { it.film.id }
        val resizing = saved?.selection?.count != count && existing.isNotEmpty()
        if (!resizing && existing.isNotEmpty() && pool.none { it.film.id !in previousOrder }) {
            return@withLock existing
        }
        val history = saved?.history.orEmpty().filter { it.day in day - 3..day }
        val recent = history.flatMap { it.ids }.toSet()
        val todayDate = homeDates(now).today
        val scored = withContext(Dispatchers.Default) {
            pool.map { it to it.homeScore(todayDate) }.sortedByDescending { it.second }
        }
        // Sample only the strongest uncached candidates, with one per represented language first.
        val artworkTargets = (scored.distinctBy { it.first.originalLanguage } + scored)
            .distinctBy { it.first.id }.map { it.first }.filter {
                homeCache.getString("hero-art:${it.id.kind}:${it.id.id}", null) == null
            }.take(6)
        withTimeoutOrNull(2_500L) {
            coroutineScope { artworkTargets.map { work -> async { images(work, home = true) } }.awaitAll() }
        }
        val ranked = withContext(Dispatchers.Default) {
            val candidates = scored.map { (work, score) ->
                val cached = homeCache.getString("hero-art:${work.id.kind}:${work.id.id}", null)
                    ?.let { runCatching { JSONObject(it) }.getOrNull() }
                val visual = cached?.let { data ->
                    val hd = data.candidates("backdrops", TmdbImageSize.Backdrop).filter {
                        it.width >= 1280 && it.height >= 720 && kotlin.math.abs(it.ratio - 16.0 / 9) <= .08
                    }
                    val logo = data.candidates("logos", TmdbImageSize.Logo).any {
                        logoLanguageRank(it.logoLocale) != null
                    }
                    (if (hd.isNotEmpty()) 1.1 else -.9) + (if (hd.any { it.language.isEmpty() }) .4 else 0.0) +
                        (if (logo) .9 else 0.0)
                } ?: 0.0
                HeroCandidate(work, work.film.id, work.id.kind, work.originalLanguage, score + visual)
            }
            rotateHeroes(candidates, count, window, previousOrder, recent).map { it.work }
        }
        val works = withTimeoutOrNull(15_000L) {
            preparedHeroes(ranked, scored.map { it.first },
                if (resizing) emptySet() else previousOrder.toSet(), { it.film.id }, preparationOffset) { candidate ->
                preparationOffset++
                withTimeoutOrNull(4_000L) { prepareFirst(candidate) } == true
            }
        } ?: return@withLock existing
        coroutineContext.ensureActive()
        preparationOffset = 0
        val order = works.map { it.film.id }
        val today = HeroHistory(day, order, (history.firstOrNull { it.day == day }?.ids.orEmpty() + order).distinct())
        val schedule = HeroSchedule(HeroSelection(window, count, works), listOf(today) + history.filter { it.day < day }.take(3))
        homeCache.edit().putString("hero:schedule", heroGson.toJson(schedule)).apply()
        heroSchedule = schedule
        if (BuildConfig.DEBUG) Log.d("PrologueHeroSchedule", "window=$window count=$count selected=${order.joinToString()}")
        works
    }

    private fun recentFeeds(dates: HomeDates): List<HomeFeed> =
        listOf("movie" to "primary_release_date", "tv" to "first_air_date").flatMap { (kind, date) ->
            discover(kind, "recent", mapOf("$date.gte" to dates.recentStart, "$date.lte" to dates.today,
                "sort_by" to "$date.desc", "vote_count.gte" to "5"), true)
        }

    private val ratedFeeds = discover("movie", "high-rated",
        mapOf("sort_by" to "vote_average.desc", "vote_average.gte" to "7.5", "vote_count.gte" to "150"), true)
    private val tvFeeds = listOf(HomeFeed("/tv/popular", "tv")) + regionalPopular("tv")
    private val trendingFeeds = listOf(HomeFeed("/trending/all/week", null), HomeFeed("/movie/popular", "movie"),
        tvFeeds.first()) + regionalPopular("movie") + regionalPopular("tv") + listOf("movie", "tv").map { kind ->
        HomeFeed("/discover/$kind", kind, "animation:$kind",
            mapOf("with_genres" to "16", "sort_by" to "popularity.desc", "vote_count.gte" to "30"))
    }

    private suspend fun loadRecommendations(refresh: Boolean): HomeRecommendations {
        val dates = homeDates()
        val recent = recentFeeds(dates)
        val feeds = (trendingFeeds + recent + ratedFeeds + tvFeeds).distinctBy { it.key }
        val works = if (refresh) coroutineScope {
            feeds.map { feed -> async {
                feed.key to home(feed.path, feed.kind, feed.key, HOME_FEED_MAX_AGE, feed.filters)
            } }.awaitAll().toMap()
        } else withContext(Dispatchers.Default) {
            feeds.associate { it.key to cachedHome(it.key, it.kind) }
        }
        return withContext(Dispatchers.Default) {
            fun collect(rowFeeds: List<HomeFeed>) = rowFeeds.flatMap { works[it.key].orEmpty() }.distinctBy { it.id }
            curateHome(
                HomeRecommendations(collect(trendingFeeds), collect(recent), collect(ratedFeeds), collect(tvFeeds)),
                dates, works[trendingFeeds.first().key].orEmpty(),
            )
        }
    }

    suspend fun cachedHomeRecommendations(): HomeRecommendations =
        refreshedRecommendations ?: loadRecommendations(refresh = false)

    suspend fun refreshHomeRecommendations(force: Boolean): HomeRecommendations {
        val current = session
        val now = SystemClock.elapsedRealtime()
        val last = recommendationAttemptAt
        val existing = refreshedRecommendations
        val interval = if (force && existing?.isEmpty == true) 2_000L else if (force) 60_000L else 15 * 60_000L
        if (recommendationSession === current && last != null && now - last < interval && existing != null) return existing
        // Bound the entire default-service batch when the TV cannot reach the proxy.
        val next = if (current.credential == USE_TMDB_SERVICE) {
            withTimeoutOrNull(32_000L) { loadRecommendations(refresh = true) }
                ?: loadRecommendations(refresh = false)
        } else loadRecommendations(refresh = true)
        if (current !== session) return existing ?: HomeRecommendations()
        recommendationSession = current
        recommendationAttemptAt = SystemClock.elapsedRealtime()
        return next.also { refreshedRecommendations = it }
    }

    private val alternateNames = LruCache<TmdbId, List<String>>(64)

    suspend fun alternateTitles(work: TmdbWork): List<String> {
        alternateNames.get(work.id)?.let { return it }
        val current = session
        if (current.credential.isEmpty()) return emptyList()
        val movie = work.id.kind == "movie"
        val json = requestJson("/${work.id.kind}/${work.id.id}", current.credential, 512 * 1024L) {
            addQueryParameter("language", "en-US")
            addQueryParameter("append_to_response", "alternative_titles,translations")
        } ?: return emptyList()
        val list = json.optJSONObject("alternative_titles")?.optJSONArray(if (movie) "titles" else "results")
        val names = buildList {
            val titleField = if (movie) "title" else "name"
            val translations = json.optJSONObject("translations")?.entries("translations").orEmpty()
            for ((language, region) in listOf("zh" to "CN", "en" to "US", "en" to "GB", "zh" to "HK", "zh" to "TW")) {
                val translated = translations.firstOrNull {
                    it.field("iso_639_1") == language && it.field("iso_3166_1") == region
                }?.optJSONObject("data")?.field(titleField)
                if (!translated.isNullOrBlank()) add(translated)
            }
            add(json.optString(titleField))
            for (region in listOf("CN", "HK", "TW", "SG", "US", "GB")) {
                for (index in 0 until (list?.length() ?: 0)) {
                    val alias = list?.optJSONObject(index) ?: continue
                    if (alias.optString("iso_3166_1") == region) add(alias.optString("title"))
                }
            }
        }.filter { it.isNotBlank() }.distinct().take(12)
        alternateNames.put(work.id, names)
        return names
    }

    suspend fun popular(): List<TmdbWork> =
        (home("/movie/popular", "movie").take(4) + home("/tv/popular", "tv").take(4))

    suspend fun recommendations(queries: List<BackdropQuery>): List<TmdbWork> {
        val current = session
        val watched = queries.take(3).mapNotNull { match(current, it) }.distinctBy { it.id }
        val excluded = watched.map { it.id }.toSet()
        val titles = queries.map { normalized(it.title) }.toSet()
        return watched.flatMap { seed ->
            val id = seed.id
            home("/${id.kind}/${id.id}/recommendations", id.kind).filter { work ->
                seed.genres.isEmpty() || work.genres.isEmpty() || work.genres.any(seed.genres::contains)
            }
        }.filter { it.id !in excluded && normalized(it.film.title) !in titles &&
            normalized(it.originalTitle) !in titles }
            .distinctBy { it.id }.take(16)
    }

    private fun cachedHome(path: String, kind: String? = null): List<TmdbWork> =
        homeCache.getString(path, null)?.let { raw ->
            runCatching { parseWorks(JSONObject(raw), kind) }.getOrDefault(emptyList())
        }.orEmpty()

    private suspend fun home(path: String, kind: String? = null, cacheKey: String = path,
        maxAge: Long = 900_000L, filters: Map<String, String> = emptyMap()): List<TmdbWork> =
        homeLocks[((if (filters.isEmpty()) path else cacheKey).hashCode() and Int.MAX_VALUE) % homeLocks.size].withLock {
            val current = session
            val stored = withContext(Dispatchers.Default) { cachedHome(cacheKey, kind) }
            val age = System.currentTimeMillis() - homeCache.getLong("$cacheKey:time", 0)
            if (age in 0 until maxAge && (stored.isNotEmpty() ||
                    maxAge == HOME_FEED_MAX_AGE && homeCache.contains(cacheKey))) return@withLock stored
            if (current.credential.isEmpty()) return@withLock stored
            val heroFeed = cacheKey.startsWith("hero:") && filters.isEmpty()
            if (heroFeed && System.currentTimeMillis() - homeCache.getLong("$path:time", 0) in 0 until 900_000L) {
                val recent = withContext(Dispatchers.Default) { cachedHome(path, kind) }
                val raw = homeCache.getString(path, null)
                if (raw != null && recent.any { it.backdrop != null }) {
                    homeCache.edit().putString(cacheKey, raw)
                        .putLong("$cacheKey:time", System.currentTimeMillis()).apply()
                    return@withLock recent
                }
            }
            val result = homeRequests.withPermit {
                requestJson(path, current.credential, 512 * 1024L) {
                    addQueryParameter("language", "zh-CN")
                    filters.forEach { (name, value) -> addQueryParameter(name, value) }
                }
            } ?: return@withLock stored
            if (current !== session) return@withLock stored
            val (works, serialized) = withContext(Dispatchers.Default) {
                parseWorks(result, kind) to result.toString()
            }
            if (current !== session) return@withLock stored
            if (cacheKey.startsWith("hero:") && works.none { it.backdrop != null }) return@withLock stored
            if (maxAge >= HOME_FEED_MAX_AGE && works.isEmpty() && stored.isNotEmpty()) return@withLock stored
            val edit = homeCache.edit().putString(cacheKey, serialized)
                .putLong("$cacheKey:time", System.currentTimeMillis())
            if (heroFeed) edit.putString(path, serialized)
                .putLong("$path:time", System.currentTimeMillis())
            if (path.endsWith("/recommendations")) {
                homeCache.all.entries.filter { it.key.endsWith("/recommendations:time") && it.key != "$path:time" }
                    .sortedByDescending { it.value as? Long ?: 0L }.drop(15).forEach {
                        edit.remove(it.key).remove(it.key.removeSuffix(":time"))
                    }
            }
            edit.apply()
            works
        }

    private suspend fun match(current: CredentialSession, query: BackdropQuery): TmdbMatch? {
        if (current.credential.isEmpty() || normalized(query.title).isBlank()) return null
        return current.searchLocks[(query.hashCode() and Int.MAX_VALUE) % current.searchLocks.size].withLock {
            current.matches.get(query)?.takeIf { it.expires > SystemClock.elapsedRealtime() }?.let {
                return@withLock it.value
            }
            if (current !== session) return@withLock null
            val json = requestJson("/search/multi", current.credential, 512 * 1024L) {
                addQueryParameter("query", query.title)
                addQueryParameter("language", "zh-CN")
                addQueryParameter("include_adult", "false")
            }
            val match = json?.let { selectMatch(query, it) }
            current.matches.put(query, cached(match, json != null))
            if (BuildConfig.DEBUG) Log.d("PrologueTmdb", "lookup match: ${match != null}")
            match
        }
    }

    private fun <T> cached(value: T?, success: Boolean) =
        Cached(value, SystemClock.elapsedRealtime() + if (success) 3_600_000 else 30_000)

    private suspend fun requestJson(
        path: String, credential: String, limit: Long, parameters: HttpUrl.Builder.() -> Unit,
    ): JSONObject? {
        val url = HttpUrl.parse("$TMDB_API_BASE_URL$path")!!.newBuilder().apply(parameters)
        val request = tmdbRequest(url, credential, serviceUrl)
        val transport = if (credential == USE_TMDB_SERVICE) builtin else client
        val start = SystemClock.elapsedRealtime()
        return transport.newCall(request).readOrNull { response ->
            val body = response.body() ?: return@readOrNull null
            val source = body.source()
            if (source.request(limit + 1)) return@readOrNull null
            JSONObject(source.readUtf8()).also {
                if (BuildConfig.DEBUG) Log.i("PrologueTmdb", "$path bodyMs=${SystemClock.elapsedRealtime() - start}")
            }
        }
    }
}

private val homeGenreNames = mapOf(
    28 to "动作", 12 to "冒险", 16 to "动画", 35 to "喜剧", 80 to "犯罪",
    99 to "纪录", 18 to "剧情", 10751 to "家庭", 14 to "奇幻", 36 to "历史",
    27 to "恐怖", 10402 to "音乐", 9648 to "悬疑", 10749 to "爱情", 878 to "科幻",
    53 to "惊悚", 10752 to "战争", 37 to "西部", 10759 to "动作冒险",
    10765 to "科幻奇幻", 10768 to "战争政治", 10762 to "儿童", 10764 to "真人秀",
)

private fun parseWorks(json: JSONObject, kind: String?): List<TmdbWork> {
    val results = json.optJSONArray("results") ?: return emptyList()
    return (0 until results.length()).mapNotNull { index ->
        val item = results.optJSONObject(index) ?: return@mapNotNull null
        val media = item.optString("media_type", kind.orEmpty())
        if (media != "movie" && media != "tv" || item.optBoolean("adult")) return@mapNotNull null
        val id = item.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
        val movie = media == "movie"
        val title = item.optString(if (movie) "title" else "name").takeIf { it.isNotBlank() }
            ?: return@mapNotNull null
        val original = item.optString(if (movie) "original_title" else "original_name")
        val date = item.optString(if (movie) "release_date" else "first_air_date")
        val year = date.take(4)
        val genres = item.optJSONArray("genre_ids")
        val ids = (0 until (genres?.length() ?: 0)).map { genres!!.optInt(it) }.toSet()
        val rating = item.optDouble("vote_average").takeIf { it.isFinite() && it > 0 }
            ?.let { String.format(Locale.ROOT, "%.1f", it) }.orEmpty()
        TmdbWork(
            TmdbId(media, id),
            Film("tmdb:$media:$id", title, "", "", item.optString("overview"), year,
                ids.mapNotNull(homeGenreNames::get).take(3).joinToString(" / "),
                if (movie) "电影" else "电视剧", rating),
            original, tmdbImage(item.optString("poster_path"), TmdbImageSize.Poster),
            tmdbImage(item.optString("backdrop_path"), TmdbImageSize.Backdrop), ids,
            date, item.optInt("vote_count"), item.optDouble("popularity", 0.0),
            item.optString("original_language"), item.optDouble("vote_average", 0.0),
        )
    }.distinctBy { it.id }
}

internal fun sourceKind(category: String): String? {
    val value = category.lowercase(Locale.ROOT)
    return when {
        listOf("电影", "電影", "movie", "film").any(value::contains) -> "movie"
        listOf("电视剧", "连续剧", "国产剧", "欧美剧", "日韩剧", "港剧", "韩剧", "日剧", "短剧", "综艺", "綜藝", "連續劇", "series", "tv").any(value::contains) -> "tv"
        listOf("动作片", "喜剧片", "爱情片", "科幻片", "剧情片", "恐怖片", "战争片").any(value::endsWith) -> "movie"
        else -> null
    }
}

private fun reverseTitleAliases(data: JSONObject, kind: String): List<String> {
    val title = if (kind == "movie") "title" else "name"
    val original = if (kind == "movie") "original_title" else "original_name"
    val aliases = data.optJSONObject("alternative_titles")
        ?.entries(if (kind == "movie") "titles" else "results").orEmpty()
    val translations = data.optJSONObject("translations")?.entries("translations").orEmpty()
    return listOf(data.field(title), data.field(original)) + aliases.map { it.field("title") } +
        translations.mapNotNull { it.optJSONObject("data")?.field(title) }
}

private fun normalized(title: String) =
    Normalizer.normalize(title, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        .filter { it.isLetterOrDigit() }

private fun selectMatch(query: BackdropQuery, response: JSONObject): TmdbMatch? {
    val results = response.optJSONArray("results") ?: return null
    val title = normalized(query.title)
    val year = Regex("(?<!\\d)(?:19|20)\\d{2}(?!\\d)").find(query.year)?.value
    val category = query.category.lowercase(Locale.ROOT)
    val kind = when {
        listOf("电影", "动作片", "喜剧片", "爱情片", "科幻片", "剧情片", "恐怖片", "movie", "film")
            .any { category.endsWith(it) } -> "movie"
        listOf("电视剧", "连续剧", "国产剧", "欧美剧", "日韩剧", "港剧", "韩剧", "日剧", "综艺", "tv", "series")
            .any { category.contains(it) } -> "tv"
        else -> null
    }
    val genreIds = mapOf("动作" to setOf(28, 10759), "冒险" to setOf(12, 10759),
        "动画" to setOf(16), "喜剧" to setOf(35), "犯罪" to setOf(80),
        "纪录" to setOf(99), "剧情" to setOf(18), "悬疑" to setOf(9648),
        "科幻" to setOf(878, 10765), "奇幻" to setOf(14, 10765))
        .filterKeys { query.genre.contains(it) }.values
    val matches = (0 until results.length()).mapNotNull { index ->
        val item = results.optJSONObject(index) ?: return@mapNotNull null
        val media = item.optString("media_type")
        if (media !in setOf("movie", "tv") || (kind != null && media != kind)) return@mapNotNull null
        val names = if (media == "movie") listOf("title", "original_title") else listOf("name", "original_name")
        if (names.none { normalized(item.optString(it)) == title }) return@mapNotNull null
        val date = item.optString(if (media == "movie") "release_date" else "first_air_date")
        if (year != null && !date.startsWith("$year-")) return@mapNotNull null
        val genres = item.optJSONArray("genre_ids")
        val ids = (0 until (genres?.length() ?: 0)).map { genres!!.optInt(it) }.toSet()
        val score = genreIds.count { group -> group.any(ids::contains) }
        if (genreIds.isNotEmpty() && ids.isNotEmpty() && score == 0) return@mapNotNull null
        score to item
    }
    val bestScore = matches.maxOfOrNull { it.first } ?: return null
    val match = matches.filter { it.first == bestScore }.singleOrNull()?.second ?: return null
    val id = match.optInt("id").takeIf { it > 0 } ?: return null
    return TmdbMatch(
        TmdbId(match.optString("media_type"), id),
        tmdbImage(match.optString("poster_path"), TmdbImageSize.Poster),
        tmdbImage(match.optString("backdrop_path"), TmdbImageSize.Backdrop),
        match.optJSONArray("genre_ids")?.let { ids ->
            (0 until ids.length()).map(ids::optInt).toSet()
        }.orEmpty(),
    )
}

private data class ImageCandidate(
    val image: TmdbImage, val language: String, val width: Int, val height: Int,
    val votes: Int, val rating: Double, val region: String,
) {
    val ratio get() = width.toDouble() / height
    val logoLocale get() = if (language in listOf("zh", "en") && region.isNotBlank()) "$language-$region" else language
    val languageRank get() = when (language) {
        "zh-cn", "zh-sg", "zh-hans" -> 0
        "zh-tw", "zh-hk", "zh-mo", "zh-hant" -> 1
        "zh" -> 2
        "en" -> 3
        else -> 4
    }
}

// A generic Chinese image tag cannot distinguish mainland and regional title artwork.
private fun logoLanguageRank(language: String): Int? = when {
    language in setOf("zh-cn", "zh-hans", "zh-hans-cn") -> 0
    language == "en-us" -> 1
    language == "en-gb" -> 2
    language == "en" || language.startsWith("en-") -> 3
    language in setOf("zh-hk", "zh-hant-hk") -> 4
    language in setOf("zh-tw", "zh-hant-tw") -> 5
    else -> null
}

private fun JSONObject.candidates(key: String, size: TmdbImageSize): List<ImageCandidate> {
    val images = optJSONArray(key) ?: return emptyList()
    return (0 until images.length()).mapNotNull { index ->
        val item = images.optJSONObject(index) ?: return@mapNotNull null
        val image = tmdbImage(item.optString("file_path"), size) ?: return@mapNotNull null
        val width = item.optInt("width")
        val height = item.optInt("height")
        if (width <= 0 || height <= 0) return@mapNotNull null
        val language = if (item.isNull("iso_639_1")) "" else item.optString("iso_639_1").lowercase(Locale.ROOT)
        val region = item.field("iso_3166_1").lowercase(Locale.ROOT)
        ImageCandidate(image, language, width, height, item.optInt("vote_count"), item.optDouble("vote_average", 0.0), region)
    }
}

private fun selectImages(json: JSONObject): TmdbImages {
    val quality = compareByDescending<ImageCandidate> { it.rating }
        .thenByDescending { it.votes }.thenByDescending { it.width }.thenBy { it.image.path }
    val backdrops = json.candidates("backdrops", TmdbImageSize.Backdrop).filter { it.ratio in 1.5..2.1 }
    val tvQuality = compareBy<ImageCandidate> { it.width < 1280 || it.height < 720 }
        .thenBy { kotlin.math.abs(it.ratio - 16.0 / 9) > .08 }
    // A language tag is a hint that the image may contain text, not a Key Art classification.
    val heroes = backdrops.sortedWith(tvQuality.thenBy { it.languageRank }.then(quality)).take(2)
        .map { TmdbHero(it.image, it.language.isNotEmpty()) }
    val backdrop = backdrops.minWithOrNull(tvQuality.thenBy { it.language.isNotEmpty() }.then(quality))
    val logos = json.candidates("logos", TmdbImageSize.Logo)
    val ranked = logos.sortedWith(compareBy<ImageCandidate> {
        when (it.logoLocale) {
            "zh-cn", "zh-hans-cn", "zh-hans" -> 0
            "zh", "zh-sg" -> 1
            else -> logoLanguageRank(it.logoLocale)?.plus(2) ?: 8
        }
    }.then(quality))
    val logo = ranked.firstOrNull()
    val gallery = backdrops.filter { it.width >= 1280 && it.height >= 720 }
        .sortedWith(tvQuality.thenBy { it.language.isNotEmpty() }.then(quality))
        .map { it.image }.distinctBy { it.path }.take(12)
    val heroLogos = ranked.distinctBy { it.logoLocale }.map { it.image }.distinct().take(4)
    return TmdbImages(backdrop?.image, logo?.image, heroes, gallery, heroLogos)
}


private fun detailMetadataFrom(data: JSONObject, tv: Boolean): DetailMetadata {
    val titleKey = if (tv) "name" else "title"
    val original = data.field(if (tv) "original_name" else "original_title")
    val language = data.field("original_language")
    val translations = data.optJSONObject("translations")?.entries("translations").orEmpty()
    fun translated(lang: String, region: String? = null) = translations.asSequence().filter {
        it.field("iso_639_1") == lang && (region == null || it.field("iso_3166_1") == region)
    }.mapNotNull { it.optJSONObject("data")?.field(titleKey)?.takeIf(String::isNotBlank) }.firstOrNull()
    val localized = data.field(titleKey)
    val mainland = translated("zh", "CN") ?: localized.takeIf {
        it.isNotBlank() && it != original && !data.has("translations")
    }
    val title = mainland
        ?: localized.takeIf { it.isNotBlank() && (it != original || language == "zh") }
        ?: translated("zh", "SG") ?: translated("zh", "TW") ?: translated("zh", "HK")
        ?: original.takeIf(String::isNotBlank) ?: localized.takeIf(String::isNotBlank)
        ?: translated("en")
    fun names(key: String) = data.entries(key).map { it.field("name") }.filter(String::isNotBlank).distinct().joinToString("、")
    fun positive(key: String) = data.optInt(key).takeIf { it > 0 }?.toString().orEmpty()
    val chinese = java.util.Locale.SIMPLIFIED_CHINESE
    fun countryName(code: String, original: String): String {
        val region = java.util.Locale("", code)
        val localized = region.getDisplayCountry(chinese)
        return localized.takeIf { it.isNotBlank() && it != code } ?: original.ifBlank { code }
    }
    val countries = data.entries("production_countries").map {
        countryName(it.field("iso_3166_1"), it.field("name"))
    }.filter(String::isNotBlank).distinct().joinToString("、").ifEmpty {
        val array = data.optJSONArray("origin_country")
        (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf(String::isNotBlank) }
            .joinToString("、") { countryName(it, it) }
    }
    val votes = data.optInt("vote_count")
    val rating = data.optDouble("vote_average").takeIf { votes > 0 && it.isFinite() }
        ?.let { String.format(java.util.Locale.ROOT, "%.1f · %,d 人评价", it, votes) }.orEmpty()
    val status = when (val value = data.field("status")) {
        "Returning Series" -> "更新中"
        "Ended" -> "已完结"
        "Canceled" -> "已取消"
        "In Production" -> "制作中"
        "Planned" -> "计划中"
        "Pilot" -> "试播"
        else -> value
    }
    val facts = listOf(
        (if (tv) "首播日期" else "上映日期") to data.field(if (tv) "first_air_date" else "release_date"),
        "类型" to names("genres"),
        "国家／地区" to countries, "原始语言" to language.takeIf(String::isNotBlank)
            ?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(chinese) }.orEmpty(),
        "TMDB 评分" to rating,
    ) + if (tv) listOf("季数" to positive("number_of_seasons"), "总集数" to positive("number_of_episodes"),
        "播出状态" to status) else emptyList()
    return DetailMetadata(
        title.orEmpty(), original, data.field("overview"), facts.filter { it.second.isNotBlank() },
        listOf("制作公司" to names("production_companies"), "播出平台" to names("networks"))
            .filter { it.second.isNotBlank() },
        if (!tv) emptyList() else regularSeasons(data.entries("seasons").map { season ->
            TvSeason(season.optInt("season_number", -1), season.field("name"),
                matchYear.find(season.field("air_date"))?.value.orEmpty(), season.optInt("episode_count"))
        }),
        mainlandTitle = mainland,
    )
}
