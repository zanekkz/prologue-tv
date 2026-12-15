package dev.prologue.analytics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.prologue.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

internal enum class PlaybackMode(val event: String) {
    Formal("formal"), Preview("preview"), Resume("resume")
}

internal enum class PlaybackResult(val event: String) {
    Success("success"), Cancelled("cancelled"), ResolveFailed("resolve_failed"),
    ResolveTimeout("resolve_timeout"), Network("network_error"), Decoder("decoder_error"),
    PlayerError("player_error"), ResumeMissed("resume_missed")
}

private data class RebufferSample(val millis: Long, val count: Int)

internal enum class UsageMeasure(val event: String) {
    ColdStart("cold_start_ms"), HotStart("hot_start_ms"), HomeReady("home_ready_ms"),
    DetailReady("detail_ready_ms"), SearchFirst("search_first_ms"), EpisodeFrame("episode_first_frame_ms"),
    SourceInit("source_init_ms"), TmdbMetadata("tmdb_metadata_ms"), TmdbImage("tmdb_image_ms"),
    DisplayWidth("display_width_px"), DisplayHeight("display_height_px"),
    RenderWidth("render_width_px"), RenderHeight("render_height_px"), RefreshRate("refresh_millihz"),
    MemoryPss("memory_pss_kib")
}

internal enum class UsageAction(val event: String) {
    Home("home_view"), Catalog("catalog_view"), Detail("detail_view"), Settings("settings_view"),
    Search("search_submit"), LowMemory("low_memory"), Launch("app_launch"), Play("playback_attempt"),
    ResolveFailed("playback_resolve_failed"), ResolveTimeout("playback_resolve_timeout"),
    PlayerError("playback_player_error"), Cancel("playback_cancelled"),
    EpisodeSwitch("episode_switch"), LineSwitch("line_switch"), Preview("preview_attempt"),
    Resume("resume_attempt"), Seasons("seasons_open"), SourceAdd("source_add_open"),
    UpdateAvailable("update_available"), UpdateCurrent("update_current"), UpdateFailed("update_failed"),
    UpdateCheck("update_check"), UpdateDownload("update_download"),
    UpdateDownloadOk("update_download_ok"), UpdateDownloadFailed("update_download_failed"),
    UpdateInstall("update_install_requested"), UpdateConfirmed("update_confirmed_launch"),
    VersionAdvanced("version_advanced_launch"), SourceManual("source_manual"),
    SourceQr("source_qr"), SourceAdded("source_added"), SourceFailed("source_failed"),
    TmdbConfigured("tmdb_configured"), TmdbUnconfigured("tmdb_unconfigured"),
    TmdbMetadataOk("tmdb_metadata_ok"), TmdbMetadataFailed("tmdb_metadata_failed"),
    TmdbImageOk("tmdb_image_ok"), TmdbImageFailed("tmdb_image_failed"),
    PlayerSettings("player_settings"), AbiArm64("abi_arm64"), AbiArm("abi_arm"),
    AbiX64("abi_x86_64"), AbiX86("abi_x86"), AbiUnknown("abi_unknown"),
    SourceFile("source_file"), UpdateDownloadCancelled("update_download_cancelled"),
    UpdateInstallCancelled("update_install_cancelled"), ExitCrash("exit_crash_managed"),
    ExitNativeCrash("exit_crash_native"), ExitAnr("exit_anr")
}

/** Collects only typed events. Call lifecycle and preference methods on the main thread. */
internal class UsageAnalytics private constructor(context: Context) {
    private val app = context.applicationContext
    private val endpoint = app.getString(R.string.analytics_endpoint)
    val available = endpoint.isNotEmpty()
    private val preferences by lazy { app.getSharedPreferences("usage-analytics", Context.MODE_PRIVATE) }
    private val prefs by lazy {
        app.getSharedPreferences("usage-analytics-" + commitment(endpoint).take(24), Context.MODE_PRIVATE)
    }
    private var launched = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commands = Channel<() -> Unit>(Channel.UNLIMITED)
    private val lock = Any()
    private val device by lazy {
        val memory = ActivityManager.MemoryInfo()
        (app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memory)
        val gib = 1L shl 30
        val bucket = when (memory.totalMem) {
            0L -> "unknown"
            in 1L until 2 * gib -> "<2 GiB"
            in 2 * gib until 4 * gib -> "2–4 GiB"
            in 4 * gib until 8 * gib -> "4–8 GiB"
            else -> "8+ GiB"
        }
        val abi = if (Build.VERSION.SDK_INT >= 23) {
            if (android.os.Process.is64Bit()) "64-bit" else "32-bit"
        } else "unknown"
        val type = when {
            Build.HARDWARE in setOf("ranchu", "goldfish") -> "emulator"
            app.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) -> "tv"
            else -> "unknown"
        }
        val language = Locale.getDefault().language.takeIf { it.matches(Regex("[a-z]{2,3}")) } ?: "und"
        val standard = Regex("[A-Za-z0-9][A-Za-z0-9 ._()+-]{0,47}")
        JSONObject().put("brand", Build.BRAND.takeIf(standard::matches) ?: "unknown")
            .put("model", Build.MODEL.takeIf(standard::matches) ?: "unknown")
            .put("api_level", Build.VERSION.SDK_INT).put("runtime_abi", abi)
            .put("memory_bucket", bucket).put("device_type", type).put("language", language)
    }
    private val http by lazy {
        OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
    }

    @Volatile private var permitted = false
    @Volatile private var generation = 0L
    private var request: Call? = null
    @Volatile private var session: String? = null
    private var lastCheckpoint = 0L
    private var heartbeat: Job? = null

    var ready by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(false)
        private set
    var deleting by mutableStateOf(false)
        private set
    var needsNotice by mutableStateOf(false)
        private set

    init {
        if (available) {
            scope.launch {
                synchronized(lock) {
                    if (!prefs.contains("deletion_secret") && prefs.contains("installation_id")) {
                        prefs.edit().remove("installation_id").remove("events").commit()
                    }
                }
                if (preferences.contains("events") || preferences.contains("installation_id")) {
                    preferences.edit().remove("events").remove("installation_id").remove("deletion_secret").apply()
                }
                val saved = preferences.getBoolean("enabled", true)
                val notice = !preferences.getBoolean("notice_seen", false)
                launch(Dispatchers.Main) {
                    enabled = saved
                    needsNotice = notice
                    ready = true
                }
                for (command in commands) runCatching(command)
            }
            scope.launch {
                var pause = 30_000L
                while (true) {
                    delay(pause)
                    pause = if (runCatching { upload() }.getOrDefault(false)) {
                        30_000L
                    } else {
                        (pause * 2).coerceAtMost(600_000L)
                    }
                }
            }
        }
    }

    fun acknowledgeNotice() {
        needsNotice = false
        commands.trySend { preferences.edit().putBoolean("notice_seen", true).apply() }
    }

    fun choose(value: Boolean) {
        if (!ready || deleting) return
        enabled = value
        needsNotice = false
        synchronized(lock) {
            if (permitted != value) {
                generation++
                permitted = value
                request?.cancel()
            }
        }
        preferences.edit().putBoolean("enabled", value).putBoolean("notice_seen", true).apply()
        if (!value) endForeground()
        commands.trySend {
            if (!value) prefs.edit().remove("events").remove("exit_checked_at").remove("requested_update").apply()
        }
    }

    fun deleteInstallation(onResult: (Boolean) -> Unit) {
        if (!ready || deleting) return
        choose(false)
        deleting = true
        commands.trySend {
            val removed = runCatching {
                val id = prefs.getString("installation_id", null)
                val secret = prefs.getString("deletion_secret", null)
                if (id == null || secret == null) true
                else {
                    val payload = JSONObject().put("application_id", "dev.prologue")
                        .put("installation_id", id).put("deletion_secret", secret)
                    val url = endpoint.substringBeforeLast('/') + "/delete-installation"
                    http.newCall(Request.Builder().url(url).post(jsonBody(payload)).build())
                        .execute().use { it.isSuccessful }
                }
            }.getOrDefault(false)
            if (removed) prefs.edit().clear().commit()
            scope.launch(Dispatchers.Main) {
                deleting = false
                onResult(removed)
            }
        }
    }

    private fun identity(secret: String): String {
        val hash = commitment(secret)
        val variant = ((hash[16].digitToInt(16) and 3) or 8).toString(16)
        return "${hash.substring(0, 8)}-${hash.substring(8, 12)}-4${hash.substring(13, 16)}-" +
            "$variant${hash.substring(17, 20)}-${hash.substring(20, 32)}"
    }

    private fun commitment(secret: String): String =
        MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.US_ASCII)).hex()

    private fun ByteArray.hex(): String = joinToString("") { byte ->
        (byte.toInt() and 255).toString(16).padStart(2, '0')
    }

    private fun jsonBody(payload: JSONObject): RequestBody =
        RequestBody.create(MediaType.parse("application/json"), payload.toString())

    fun beginForeground() {
        if (!ready || !enabled || session != null) return
        permitted = true
        session = UUID.randomUUID().toString()
        lastCheckpoint = SystemClock.elapsedRealtime()
        enqueue("session_start")
        if (!launched) {
            launched = true
            action(UsageAction.Launch)
            observeLaunch()
        }
        heartbeat = scope.launch(Dispatchers.Main) {
            while (true) {
                delay(60_000L)
                checkpoint()
            }
        }
    }

    fun endForeground() {
        heartbeat?.cancel()
        heartbeat = null
        checkpoint()
        session = null
    }

    private fun checkpoint() {
        if (session == null || !permitted) return
        val elapsed = SystemClock.elapsedRealtime()
        val elapsedSinceCheckpoint = (elapsed - lastCheckpoint).coerceIn(0L, DAY)
        lastCheckpoint = elapsed
        val end = System.currentTimeMillis()
        var start = end - elapsedSinceCheckpoint
        while (start < end) {
            val midnight = ((start + UTC8) / DAY + 1) * DAY - UTC8
            val until = minOf(end, midnight)
            enqueue("session_slice", until - start, start)
            start = until
        }
    }

    fun action(action: UsageAction) = enqueue(action.event)

    fun measure(metric: UsageMeasure, value: Long) = enqueue(metric.event, value)

    fun installRequested(version: Long) {
        if (activeSession() == null) return
        prefs.edit().putLong("requested_update", version).apply()
        action(UsageAction.UpdateInstall)
    }

    fun installCancelled() {
        prefs.edit().remove("requested_update").apply()
        action(UsageAction.UpdateInstallCancelled)
    }

    private fun observeLaunch() {
        val owner = activeSession() ?: return
        commands.trySend {
            if (owner != activeSession()) return@trySend
            val version = app.packageManager.getPackageInfo(app.packageName, 0)
            @Suppress("DEPRECATION")
            val code = version.versionCode.toLong()
            val previous = prefs.getLong("last_active_version", 0L)
            val requested = prefs.getLong("requested_update", 0L)
            if (previous in 1L until code && requested == code) action(UsageAction.UpdateConfirmed)
            if (previous in 1L until code) action(UsageAction.VersionAdvanced)
            val edit = prefs.edit().putLong("last_active_version", code)
            if (requested in 1L..code) edit.remove("requested_update")
            edit.apply()
            val now = System.currentTimeMillis()
            val prior = prefs.getLong("exit_checked_at", now)
            if (Build.VERSION.SDK_INT >= 30) observeSystemExits(prior, now, owner)
            val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (owner == activeSession()) {
                manager?.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))?.firstOrNull()?.totalPss
                    ?.takeIf { it > 0 }?.let { measure(UsageMeasure.MemoryPss, it.toLong()) }
            }
            prefs.edit().putLong("exit_checked_at", now).apply()
        }
    }

    @androidx.annotation.RequiresApi(30)
    private fun observeSystemExits(after: Long, through: Long, owner: String) {
        val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val entries = manager.getHistoricalProcessExitReasons(app.packageName, 0, 12)
        for (entry in entries) {
            if (owner != activeSession() || entry.timestamp !in (after + 1)..through) continue
            val category = when (entry.reason) {
                ApplicationExitInfo.REASON_CRASH -> UsageAction.ExitCrash
                ApplicationExitInfo.REASON_CRASH_NATIVE -> UsageAction.ExitNativeCrash
                ApplicationExitInfo.REASON_ANR -> UsageAction.ExitAnr
                else -> null
            }
            if (category != null) enqueue(category.event, timestamp = entry.timestamp)
        }
    }

    fun networkMeasurement(image: Boolean): okhttp3.Interceptor = okhttp3.Interceptor { chain ->
        val owner = activeSession()
        val start = SystemClock.elapsedRealtime()
        fun record(ok: Boolean) {
            if (owner == null || owner != activeSession()) return
            measure(if (image) UsageMeasure.TmdbImage else UsageMeasure.TmdbMetadata,
                SystemClock.elapsedRealtime() - start)
            action(if (image) {
                if (ok) UsageAction.TmdbImageOk else UsageAction.TmdbImageFailed
            } else {
                if (ok) UsageAction.TmdbMetadataOk else UsageAction.TmdbMetadataFailed
            })
        }
        try {
            chain.proceed(chain.request()).also { record(it.isSuccessful) }
        } catch (error: java.io.IOException) {
            if (!chain.call().isCanceled()) record(false)
            throw error
        }
    }

    fun activeSession(): String? = session.takeIf { permitted }

    fun playbackOutcome(mode: PlaybackMode, result: PlaybackResult, owner: String?) {
        if (owner != null && owner == activeSession()) enqueue("outcome_${mode.event}_${result.event}")
    }

    fun playbackQuality(played: Long, buffered: Long, count: Int, owner: String?) {
        if (owner == null || owner != activeSession() || played <= 0) return
        enqueue("playback_quality", played,
            rebuffer = RebufferSample(buffered.coerceIn(0, DAY), count.coerceIn(0, 100_000)))
    }

    fun runtimeAbi() = action(when (System.getProperty("os.arch")?.lowercase(Locale.ROOT)) {
        "aarch64", "arm64" -> UsageAction.AbiArm64
        "arm", "armv7", "armv7l", "armv8l" -> UsageAction.AbiArm
        "x86_64", "amd64" -> UsageAction.AbiX64
        "x86", "i386", "i686" -> UsageAction.AbiX86
        else -> UsageAction.AbiUnknown
    })

    fun addressResolved(duration: Long) = enqueue("playback_resolve_ms", duration)

    fun playbackFirstFrame(duration: Long, preview: Boolean, resumed: Boolean) =
        enqueue(when {
            preview -> "preview_first_frame"
            resumed -> "resume_first_frame"
            else -> "playback_first_frame"
        }, duration)

    private fun enqueue(
        name: String, duration: Long? = null, timestamp: Long = System.currentTimeMillis(),
        rebuffer: RebufferSample? = null,
    ) {
        val currentSession = session ?: return
        if (!permitted) return
        val epoch = generation
        val eventId = UUID.randomUUID().toString()
        commands.trySend {
            synchronized(lock) {
                if (!permitted || generation != epoch) return@synchronized
                val secret = prefs.getString("deletion_secret", null)
                    ?: ByteArray(32).also { SecureRandom().nextBytes(it) }.hex()
                val id = prefs.getString("installation_id", null) ?: identity(secret)
                val info = app.packageManager.getPackageInfo(app.packageName, 0)
                @Suppress("DEPRECATION")
                val versionCode = info.versionCode
                val event = JSONObject().put("event_id", eventId).put("event_name", name)
                    .put("schema_version", 1).put("installation_id", id)
                    .put("session_id", currentSession).put("event_timestamp", timestamp)
                    .put("app_version", info.versionName).put("version_code", versionCode)
                if (duration != null) event.put("duration_ms", duration.coerceIn(0L, DAY))
                if (rebuffer != null) {
                    event.put("rebuffer_ms", rebuffer.millis).put("rebuffer_count", rebuffer.count)
                }
                val queue = events().filter { it.getLong("event_timestamp") >= timestamp - MAX_AGE }.takeLast(199)
                prefs.edit().putString("installation_id", id).putString("deletion_secret", secret)
                    .putString("events", JSONArray(queue + event).toString()).apply()
            }
        }
    }

    private fun events(): List<JSONObject> {
        val rows = JSONArray(prefs.getString("events", "[]"))
        return List(rows.length(), rows::getJSONObject)
    }

    private fun upload(): Boolean {
        val call: Call
        val ids: Set<String>
        val epoch: Long
        synchronized(lock) {
            if (!permitted) return true
            val now = System.currentTimeMillis()
            val queue = events()
            val eligible = queue.filter { it.getLong("event_timestamp") in (now - MAX_AGE)..(now + 300_000L) }
            if (eligible.size != queue.size) {
                prefs.edit().putString("events", JSONArray(eligible).toString()).apply()
            }
            val batch = eligible.take(25)
            if (batch.isEmpty()) return true
            ids = batch.map { it.getString("event_id") }.toSet()
            epoch = generation
            val payload = JSONObject().put("application_id", "dev.prologue").put("events", JSONArray(batch))
            val secret = prefs.getString("deletion_secret", null) ?: return false
            payload.put("deletion_hash", commitment(secret)).put("device", device)
            call = http.newCall(Request.Builder().url(endpoint).post(jsonBody(payload)).build())
            request = call
        }
        return try {
            val accepted = call.execute().use { response ->
                if (dev.prologue.BuildConfig.DEBUG) {
                    val bytes = call.request().body()?.contentLength() ?: 0L
                    android.util.Log.i("PrologueUsageTransport",
                        "events=${ids.size} bytes=$bytes code=${response.code()}")
                }
                response.isSuccessful
            }
            if (accepted) synchronized(lock) {
                if (permitted && generation == epoch) {
                    val remaining = events().filterNot { it.getString("event_id") in ids }
                    prefs.edit().putString("events", JSONArray(remaining).toString()).apply()
                }
            }
            accepted
        } finally {
            synchronized(lock) { if (request === call) request = null }
        }
    }

    companion object {
        private var shared: UsageAnalytics? = null
        fun get(context: Context): UsageAnalytics =
            shared ?: UsageAnalytics(context).also { shared = it }

        private const val DAY = 86_400_000L
        private const val UTC8 = 28_800_000L
        private const val MAX_AGE = 7 * DAY
    }
}
