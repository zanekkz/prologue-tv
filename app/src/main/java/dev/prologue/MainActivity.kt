package dev.prologue

import dev.prologue.analytics.UsageAction
import dev.prologue.analytics.UsageMeasure
import dev.prologue.analytics.PlaybackMode
import dev.prologue.analytics.PlaybackResult

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.method.PasswordTransformationMethod
import android.view.WindowManager
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.Button as NativeButton
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.focus.FocusRequester
import dev.prologue.ui.SettingsPanel
import dev.prologue.ui.SourceSettingsHome
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import dev.prologue.ui.ResourceSearch
import dev.prologue.ui.DetailScreen
import dev.prologue.ui.CatalogScreen
import dev.prologue.ui.CatalogState
import dev.prologue.ui.CatalogRequests
import dev.prologue.ui.catalogGridLayout
import dev.prologue.ui.catalogHeader
import dev.prologue.ui.posterDecodeSize
import androidx.compose.ui.platform.LocalConfiguration
import dev.prologue.ui.RunSourceSearch
import dev.prologue.ui.SourceSearchScreen
import dev.prologue.ui.SourceSearchState
import dev.prologue.ui.DetailBackdrop
import dev.prologue.ui.PlaybackVideo
import dev.prologue.ui.PlayerSubtitleInsets
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import dev.prologue.model.Film
import dev.prologue.model.FilmDetail
import dev.prologue.model.Line
import dev.prologue.model.Site
import dev.prologue.navigation.Page
import dev.prologue.navigation.TvNavigation
import dev.prologue.navigation.pageFocus
import dev.prologue.playback.PlaybackController
import dev.prologue.playback.WatchHistory
import dev.prologue.playback.WatchRecord
import dev.prologue.playback.SourceSnapshot
import dev.prologue.ui.BrandOpening
import dev.prologue.ui.traceMotion
import dev.prologue.ui.LocalHomeArtworkRequests
import dev.prologue.ui.motionPhase
import androidx.compose.ui.graphics.graphicsLayer
import dev.prologue.ui.HeroFlight
import dev.prologue.ui.SharedHeroBackdrop
import dev.prologue.ui.OutgoingHeroContent
import dev.prologue.ui.TvMotion
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.input.key.onPreviewKeyEvent
import dev.prologue.ui.HomeBackdrop
import dev.prologue.ui.HomeBackdropHeightFraction
import dev.prologue.ui.HOME_HISTORY_FOCUS
import dev.prologue.ui.capturePlaybackFrame
import dev.prologue.ui.HomeSlide
import dev.prologue.ui.rememberSourceStack
import dev.prologue.ui.rememberHomeSlide
import dev.prologue.ui.prepareHeroFirst
import dev.prologue.ui.showSourceConfiguration
import dev.prologue.ui.SpiderSettings
import dev.prologue.ui.SettingsGroup
import dev.prologue.ui.SettingsAction
import dev.prologue.ui.ArtworkCache
import dev.prologue.ui.SettingsNote
import dev.prologue.ui.SettingsScreen
import dev.prologue.ui.SettingsSection
import dev.prologue.ui.SettingsSitePicker
import dev.prologue.ui.SettingsPicker
import dev.prologue.ui.SettingsConfirmation
import androidx.media3.common.Player
import dev.prologue.ui.PlayerScreen
import dev.prologue.ui.HomeScreen
import dev.prologue.ui.HomeRow
import dev.prologue.ui.TopNavigation
import dev.prologue.ui.TopNavigationHeight
import dev.prologue.ui.navigationArrival
import dev.prologue.ui.PrologueTokens
import dev.prologue.ui.HomeExitHint

private fun isCloudLine(flag: String): Boolean =
    listOf("网盘", "夸克", "百度", "阿里云", "迅雷", "天翼", "UC盘", "115", "移动原画", "移动云盘", "和彩云", "139云盘", "quark", "baidu", "aliyun", "pan115")
        .any { flag.contains(it, ignoreCase = true) }

private data class SourceMetadataTarget(val source: String?, val filmId: String, val query: BackdropQuery) {
    val cacheKey get() = source?.let {
        dev.prologue.playback.digest(org.json.JSONArray(
            listOf(it, filmId, query.title, query.year, query.category, query.genre),
        ).toString())
    }
}

private fun Film.matchHint(): String = org.json.JSONObject().put("id", id).put("title", title)
    .put("year", year).put("category", category).toString()

private fun WorkMatchCache.Entry.hintedFilm(): Film? {
    if (negative) return null
    return runCatching {
        val item = org.json.JSONObject(value)
        Film(item.getString("id"), item.getString("title"), "", "", "", item.optString("year"),
            "", item.optString("category"))
    }.getOrNull()?.takeIf { it.id.isNotBlank() && it.title.isNotBlank() }
}

private const val MATCH_FRESH_MS = 5 * 60_000L
private const val NO_MATCH_FRESH_MS = 60_000L
private const val MATCH_MAX_AGE_MS = 30 * 60_000L

private const val INITIAL_MATCH_TIMEOUT_MS = 35_000L
private const val SITE_MATCH_TIMEOUT_MS = 9_000L
private const val ADDRESS_TIMEOUT_MS = 35_000L

private fun settingsLanguage(tag: String?): String {
    if (tag.isNullOrBlank() || tag == "und") return "自动"
    return java.util.Locale.forLanguageTag(tag).getDisplayLanguage(java.util.Locale.SIMPLIFIED_CHINESE)
        .ifBlank { tag }
}

private var openingShownInProcess = false
private const val IMPORTED_SOURCE_CONFIG = "imported-configuration"
private const val MAX_SOURCE_CONFIG_CHARS = 2_000_000
private const val BUILT_IN_CONFIG_ID = "built-in-configuration"

@OptIn(ExperimentalTvMaterial3Api::class)
class MainActivity : ComponentActivity() {
    private val navigation = TvNavigation()
    private var lastHomeBack by mutableStateOf<Long?>(null)
    private var homeBackHeld = false
    private var homeBackRepeated = false
    private var settingsKeyDownTime: Long? = null

    private fun confirmHomeExit() {
        val now = SystemClock.elapsedRealtime()
        if (lastHomeBack?.let { now - it <= 2_000 } == true) {
            lastHomeBack = null
            finish()
        } else {
            lastHomeBack = now
        }
    }

    // This override forwards Android framework key dispatch through ComponentActivity.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (BuildConfig.DEBUG && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            android.util.Log.d("PrologueRemote", "down code=${event.keyCode} name=${KeyEvent.keyCodeToString(event.keyCode)} " +
                "scan=${event.scanCode} source=0x${event.source.toString(16)} device=${event.deviceId} page=${navigation.page}")
        }
        if (event.keyCode == KeyEvent.KEYCODE_SETTINGS) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0) {
                        settingsKeyDownTime = event.downTime
                        lastHomeBack = null
                    }
                    return true
                }
                KeyEvent.ACTION_UP -> {
                    val pressedHere = settingsKeyDownTime == event.downTime
                    settingsKeyDownTime = null
                    if (!pressedHere || event.isCanceled) return true
                    try {
                        startActivity(Intent(Settings.ACTION_SETTINGS))
                        return true
                    } catch (error: ActivityNotFoundException) {
                        android.util.Log.w("PrologueRemote", "System settings activity unavailable", error)
                    } catch (error: SecurityException) {
                        android.util.Log.w("PrologueRemote", "System settings activity not accessible", error)
                    }
                }
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                homeBackHeld = navigation.page == Page.Home
                homeBackRepeated = false
            }
            if (homeBackHeld) {
                if (event.repeatCount > 0) {
                    homeBackRepeated = true
                    lastHomeBack = null
                }
                if (event.action == KeyEvent.ACTION_UP) {
                    homeBackHeld = false
                    if (!homeBackRepeated && !event.isCanceled && navigation.page == Page.Home) {
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
                return true
            }
        } else if (event.action == KeyEvent.ACTION_DOWN) {
            lastHomeBack = null
        }
        return super.dispatchKeyEvent(event)
    }

    private lateinit var adapter: SourceAdapter
    private lateinit var playback: PlaybackController
    private lateinit var tmdb: TmdbArtwork
    private lateinit var history: WatchHistory
    private val usageAnalytics by lazy { dev.prologue.analytics.UsageAnalytics.get(this) }
    private var foreground by mutableStateOf(false)
    private val sourceLock = Mutex()
    private val sourceCleanup = CoroutineScope(Dispatchers.Main)
    private var sessionAdapter: SourceAdapter? = null
    private val detailAdapters = mutableMapOf<String, SourceAdapter>()
    private var playingRecord: WatchRecord? = null
    private var rendered = false
    private var videoSurface: android.view.SurfaceView? = null
    private var captureInFlight = false
    private var captureAttempts = 0
    private var lastProgressWriteAt = 0L
    private val coverIo = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var captureSequence = 0L

    private fun checkpoint(capture: Boolean = false, refresh: Boolean = false, periodic: Boolean = false, done: () -> Unit = {}) {
        if (!checkpointFrame(capture, refresh, periodic, done)) done()
    }

    private fun checkpointFrame(capture: Boolean, refresh: Boolean, periodic: Boolean, done: () -> Unit): Boolean {
        val record = playingRecord ?: return false
        val player = playback.player ?: return false
        if (!rendered) return false
        if (player.playbackState == Player.STATE_ENDED) {
            history.complete(record)
            return false
        }
        if (!player.isCurrentMediaItemSeekable) return false
        val position = player.currentPosition.coerceAtLeast(0)
        val now = SystemClock.elapsedRealtime()
        val previous = history.episodeProgress(record)
        val saved = if (!periodic || previous == null ||
            now - lastProgressWriteAt >= 5_000 && kotlin.math.abs(position - previous.position) >= 1_000) {
            history.save(record.copy(position = position, duration = player.duration.coerceAtLeast(0)))
                ?.also { lastProgressWriteAt = now }
        } else previous
        if (saved == null) return false
        if (!capture || !refresh && (captureInFlight || captureAttempts >= 4 ||
            saved.position < 1_500 || history.cover(saved).isFile)) return false
        val surface = videoSurface ?: return false
        val sequence = ++captureSequence
        captureAttempts++
        captureInFlight = true
        capturePlaybackFrame(surface) { frame ->
            if (frame == null || sequence != captureSequence ||
                (playingRecord != null && playingRecord?.coverKey != saved.coverKey)) {
                frame?.recycle()
                if (sequence == captureSequence) captureInFlight = false
                done()
            } else {
                coverIo.launch {
                    val written = history.writeCover(saved, frame)
                    withContext(Dispatchers.Main) {
                        if (sequence == captureSequence) captureInFlight = false
                        if (written) {
                            history.coverChanged()
                            if (BuildConfig.DEBUG) android.util.Log.d("PrologueHistory", "cover saved film=${saved.filmId}")
                        }
                    }
                }
                done()
            }
        }
        return true
    }

    private fun detachSessionSources(): List<SourceAdapter> {
        val closing = (detailAdapters.values + listOfNotNull(sessionAdapter)).distinct()
        detailAdapters.clear()
        sessionAdapter = null
        return closing
    }

    private fun closeSessionSource() {
        closeSources(detachSessionSources())
    }

    private fun closeSources(sources: List<SourceAdapter>) {
        if (sources.isEmpty()) return
        sourceCleanup.launch(start = CoroutineStart.UNDISPATCHED) {
            sourceLock.withLock {
                withContext(Dispatchers.IO) {
                    for (source in sources) {
                        try {
                            source.close()
                        } catch (error: Exception) {
                            android.util.Log.w("PrologueSource", "source cleanup failed", error)
                        }
                    }
                }
            }
        }
    }
    private data class TvToast(val message: String, val expires: Long)
    private var tvToast by mutableStateOf<TvToast?>(null)

    private fun showTvToast(message: String) {
        if (foreground && hasWindowFocus()) {
            tvToast = TvToast(message, SystemClock.elapsedRealtime() + 2_000L)
        } else {
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private var importResult by mutableStateOf<String?>(null)
    private var tmdbApiStatus by mutableStateOf("尚未检测")
    private var tmdbProxyStatus by mutableStateOf("尚未检测")
    private val importer = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri != null) lifecycleImport(uri)
    }
    private var sourceDialog: android.app.AlertDialog? = null

    private fun showImportDialog(onClosed: () -> Unit) {
        val input = android.widget.EditText(android.view.ContextThemeWrapper(this, R.style.PrologueDialog)).apply {
            hint = "https://…"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        val phone = PhoneSource(applicationContext)
        val qr = android.widget.ImageView(this).apply { contentDescription = "手机扫码添加影视源" }
        val hint = android.widget.TextView(this).apply {
            text = "正在生成二维码…"
            setTextColor(android.graphics.Color.LTGRAY)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14f)
            gravity = android.view.Gravity.CENTER
        }
        val edge = (152 * resources.displayMetrics.density).toInt()
        val panel = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            addView(qr, edge, edge)
            addView(hint)
            addView(input, -1, -2)
        }
        val dialog = android.app.AlertDialog.Builder(this, R.style.PrologueDialog)
            .setTitle("添加影视源")
            .setView(panel)
            .setPositiveButton("添加", null)
            .setNeutralButton("选择文件") { _, _ ->
                usageAnalytics.action(UsageAction.SourceFile)
                importer.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        sourceDialog = dialog
        dialog.setOnDismissListener { phone.close(); sourceDialog = null; onClosed() }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        phone.open(qr, hint) { link ->
            if (dialog.isShowing) {
                usageAnalytics.action(UsageAction.SourceQr)
                importResult = link
                dialog.dismiss()
            }
        }
        dialog.show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val link = input.text.toString().trim()
            if (okhttp3.HttpUrl.parse(link) == null) {
                input.error = "请输入完整的 HTTP 或 HTTPS 链接"
                input.requestFocus()
            } else {
                usageAnalytics.action(UsageAction.SourceManual)
                importResult = link
                dialog.dismiss()
            }
        }
    }

    private fun showTmdbSettings() {
        val input = android.widget.EditText(android.view.ContextThemeWrapper(this, R.style.PrologueDialog)).apply {
            hint = "TMDB v3 API Key 或 API Read Access Token"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            }
        }
        val source = TextView(this)
        val apiFeedback = TextView(this).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            text = "TMDB API · $tmdbApiStatus"
        }
        val proxyFeedback = TextView(this).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            text = "图片代理 · $tmdbProxyStatus"
        }
        val scan = NativeButton(this).apply { text = "手机扫码添加 TMDB Key" }
        val testApi = NativeButton(this).apply { text = "检测 TMDB API" }
        val testProxy = NativeButton(this).apply { text = "检测图片代理" }
        val density = resources.displayMetrics.density
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((24 * density).toInt(), 0, (24 * density).toInt(), 0)
            addView(android.widget.ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.tmdb_attribution)
                contentDescription = "The Movie Database"
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }, (112 * density).toInt(), (24 * density).toInt())
            addView(source)
            addView(input)
            addView(scan)
            addView(testApi)
            addView(apiFeedback)
            addView(testProxy)
            addView(proxyFeedback)
        }
        val dialog = android.app.AlertDialog.Builder(this, R.style.PrologueDialog)
            .setTitle("TMDB 配置与连接")
            .setMessage("This product uses the TMDB API but is not endorsed or certified by TMDB.")
            .setView(android.widget.ScrollView(this).apply { addView(content) })
            .setPositiveButton("保存", null)
            .setNeutralButton("清除自定义", null)
            .setNegativeButton("返回", null)
            .create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.show()

        val scope = CoroutineScope(Dispatchers.Main)
        dialog.setOnDismissListener { scope.cancel() }
        var apiTesting: Job? = null
        var proxyTesting: Job? = null
        var saving = false

        fun refreshCredential() {
            val custom = tmdb.customCredential
            source.text = when {
                custom != null -> "当前凭据：自定义（••••${custom.takeLast(if (custom.length > 4) 4 else 0)}）"
                tmdb.hasBuiltInCredential -> "当前凭据：内置"
                else -> "当前凭据：未配置"
            }
            input.setText(custom.orEmpty())
            input.setSelection(input.length())
        }

        fun checkApi(candidate: String? = null, prefix: String = "") {
            apiTesting?.cancel()
            apiFeedback.text = prefix + "TMDB API · 检测中…"
            apiTesting = scope.launch {
                val result = tmdb.testApiConnection(candidate)
                apiFeedback.text = prefix + result
                if (candidate == null) tmdbApiStatus = result.substringAfter('：')
            }
        }

        fun persist(credential: String?) {
            if (saving) return
            apiTesting?.cancel()
            saving = true
            apiFeedback.text = if (credential == null) "正在清除…" else "正在保存…"
            scope.launch {
                val saved = withContext(Dispatchers.IO) { tmdb.configure(credential) }
                saving = false
                if (saved) {
                    refreshCredential()
                    tmdbApiStatus = "尚未检测"
                    checkApi(prefix = if (credential == null) "已恢复默认凭据 · " else "已保存 · ")
                } else {
                    apiFeedback.text = if (credential == null) "清除失败，请重试" else "保存失败，请重试"
                }
            }
        }

        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (saving) return@setOnClickListener
            val credential = input.text.toString().trim()
            if (!validTmdbCredential(credential)) {
                apiTesting?.cancel()
                proxyTesting?.cancel()
                apiFeedback.text = if (credential.isEmpty()) "请输入自定义凭据"
                else "格式无效，请输入 32 位十六进制 API Key 或完整 Read Access Token"
                input.requestFocus()
                return@setOnClickListener
            }
            persist(credential)
        }
        dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            if (saving) return@setOnClickListener
            if (tmdb.customCredential == null) {
                apiTesting?.cancel()
                proxyTesting?.cancel()
                apiFeedback.text = "当前没有自定义凭据"
            } else {
                persist(null)
            }
        }
        scan.setOnClickListener {
            if (saving || sourceDialog != null) return@setOnClickListener
            val phone = PhoneSource(applicationContext)
            val qr = android.widget.ImageView(this).apply { contentDescription = "手机扫码配置 TMDB" }
            val hint = TextView(this).apply {
                gravity = android.view.Gravity.CENTER
                text = "正在生成二维码…"
            }
            val edge = (180 * density).toInt()
            val panel = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                addView(qr, edge, edge)
                addView(hint)
            }
            val pairing = android.app.AlertDialog.Builder(this, R.style.PrologueDialog)
                .setTitle("扫码添加 TMDB Key")
                .setView(panel)
                .setNegativeButton("取消", null)
                .create()
            pairing.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            sourceDialog = pairing
            pairing.setOnDismissListener { phone.close(); sourceDialog = null }
            pairing.show()
            phone.open(qr, hint, tmdb = true) { credential ->
                if (pairing.isShowing && dialog.isShowing) {
                    pairing.dismiss()
                    input.setText(credential)
                    persist(credential)
                }
            }
        }
        testApi.setOnClickListener {
            if (saving || apiTesting?.isActive == true) return@setOnClickListener
            val draft = input.text.toString().trim()
            if (draft.isNotEmpty() && !validTmdbCredential(draft)) {
                input.error = "凭据格式无效"
                input.requestFocus()
            } else checkApi(draft.takeIf { it.isNotEmpty() && it != tmdb.customCredential })
        }
        testProxy.setOnClickListener {
            if (saving || proxyTesting?.isActive == true) return@setOnClickListener
            proxyFeedback.text = "图片代理：检测中…"
            proxyTesting = scope.launch {
                val result = tmdb.testImageProxy()
                proxyFeedback.text = result
                tmdbProxyStatus = result.substringAfter('：')
            }
        }
        refreshCredential()
        input.requestFocus()
    }

    private fun lifecycleImport(uri: android.net.Uri) {
        CoroutineScope(Dispatchers.Main).launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                        val buffer = CharArray(8192)
                        buildString {
                            while (true) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(length + count <= MAX_SOURCE_CONFIG_CHARS)
                                append(buffer, 0, count)
                            }
                        }.also { require(it.isNotBlank()) }
                    }
                }.getOrNull()
            }
            if (text != null) importResult = text else showTvToast("无法读取配置文件，请选择有效的 JSON 文件")
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        activityStartedAt = SystemClock.elapsedRealtime()
        foregroundStartedAt = if (nextForegroundCold && android.os.Build.VERSION.SDK_INT >= 24) {
            android.os.Process.getStartElapsedRealtime()
        } else SystemClock.elapsedRealtime()
        super.onCreate(savedInstanceState)
        suppressSpiderStartupBanner(window.decorView as android.view.ViewGroup)
        adapter = SourceAdapter(applicationContext)
        playback = PlaybackController(this)
        tmdb = TmdbArtwork(applicationContext)
        dev.prologue.ui.ArtworkCache.configure(applicationContext)
        history = WatchHistory(applicationContext)
        val managedSources = ManagedSources(applicationContext, getString(R.string.managed_source_directory))
        val customRefresh = CustomSourceRefresh(applicationContext)
        val homePreferences = getSharedPreferences("home", MODE_PRIVATE)
        val showOpening = savedInstanceState == null && !openingShownInProcess
        openingShownInProcess = true
        setContent {
            val analytics = usageAnalytics
            LaunchedEffect(analytics.ready, analytics.enabled, foreground) {
                if (analytics.ready && analytics.enabled && foreground) {
                    analytics.beginForeground()
                    if (analytics.activeSession() != null && foregroundStartedAt > 0) {
                        androidx.compose.runtime.withFrameNanos { }
                        val elapsed = SystemClock.elapsedRealtime() - foregroundStartedAt
                        analytics.measure(if (nextForegroundCold) UsageMeasure.ColdStart else UsageMeasure.HotStart, elapsed)
                        nextForegroundCold = false
                        foregroundStartedAt = 0
                        captureAnalyticsDisplay(analytics)
                    }
                }
            }
            LaunchedEffect(analytics.needsNotice, foreground) {
                if (!analytics.needsNotice || !foreground) return@LaunchedEffect
                showTvToast("使用情况统计默认开启，可在「关于 PROLOGUE · 隐私」关闭或删除数据。")
                analytics.acknowledgeNotice()
            }
            var opening by remember { mutableStateOf(showOpening) }
            val openingProgress = remember { Animatable(if (showOpening) 0f else 1f) }
            var heroCount by remember {
                mutableIntStateOf(homePreferences.getInt("hero_count", DefaultHeroCount)
                    .takeIf { it in HeroCounts } ?: DefaultHeroCount)
            }
            var sourceHome by remember(tmdb.credentialRevision) {
                val defaultSource = tmdb.customCredential.isNullOrBlank() && !tmdb.hasBuiltInCredential
                mutableStateOf(homePreferences.getBoolean("source_home", homePreferences.getBoolean("source_hero", defaultSource)))
            }
            val scope=rememberCoroutineScope()
            var managedState by remember { mutableStateOf(ManagedSources.State()) }
            var autoUpdateSources by remember { mutableStateOf(managedSources.enabled) }
            var syncingSources by remember { mutableStateOf(false) }
            var directoryFeedback by remember { mutableStateOf<String?>(null) }
            var importedConfiguration by remember { mutableStateOf<SourceSnapshot?>(null) }
            var verifiedSettingsSource by remember { mutableStateOf<String?>(null) }
            var customConfigurations by remember { mutableStateOf(emptyList<SourceSnapshot>()) }
            var status by remember { mutableStateOf("导入 TVBox JSON，或加载公开 Spider 配置") }
            var videos by remember { mutableStateOf(emptyList<Film>()) }
            var sites by remember { mutableStateOf(emptyList<Site>()) }
            var detail by remember { mutableStateOf<FilmDetail?>(null) }
            LaunchedEffect(navigation.page, foreground, usageAnalytics.enabled) {
                if (navigation.page != Page.Home) lastHomeBack = null
                if (!foreground || !usageAnalytics.enabled) return@LaunchedEffect
                val action = when (navigation.page) {
                    Page.Home -> UsageAction.Home
                    Page.Catalog -> UsageAction.Catalog
                    Page.Detail -> UsageAction.Detail
                    Page.Settings -> UsageAction.Settings
                    else -> null
                }
                action?.let(usageAnalytics::action)
            }
            var selectedSite by remember { mutableStateOf<Site?>(null) }
            var catalogConfigRevision by remember { mutableIntStateOf(0) }
            var subscriptionRevision by remember { mutableIntStateOf(0) }
            var subscriptionUrl by remember { mutableStateOf("") }
            var subscriptionFeedback by remember { mutableStateOf<String?>(null) }
            var subscriptionChecked by remember { mutableLongStateOf(0L) }
            var subscriptionBusy by remember { mutableStateOf(false) }
            var pendingSubscription by remember { mutableStateOf<CustomSourceRefresh.Plan?>(null) }
            val catalogCache = remember(catalogConfigRevision) { linkedMapOf<Int, CatalogState>() }
            val catalogState = remember(catalogCache, catalogConfigRevision, selectedSite) {
                val index = selectedSite?.index
                if (index == null) CatalogState() else {
                    val state = catalogCache.remove(index) ?: CatalogState()
                    catalogCache[index] = state
                    if (catalogCache.size > 4) catalogCache.remove(catalogCache.keys.first())
                    state
                }
            }
            var unavailableCatalogSites by remember(catalogConfigRevision) { mutableStateOf(emptySet<Int>()) }
            var settingsSection by remember { mutableStateOf(SettingsSection.Sources) }
            val searchState = remember(catalogConfigRevision, subscriptionRevision, sites, selectedSite) { SourceSearchState() }
            var searchMeasuredAt by remember { mutableLongStateOf(0L) }
            LaunchedEffect(searchState.results.isNotEmpty(), searchMeasuredAt) {
                if (searchMeasuredAt > 0 && searchState.results.isNotEmpty()) {
                    usageAnalytics.measure(UsageMeasure.SearchFirst, SystemClock.elapsedRealtime() - searchMeasuredAt)
                    searchMeasuredAt = 0L
                }
            }
            LaunchedEffect(foreground, usageAnalytics.ready, usageAnalytics.enabled, tmdb.credentialRevision) {
                if (foreground && usageAnalytics.activeSession() != null) {
                    usageAnalytics.action(if (tmdb.customCredential != null || tmdb.hasBuiltInCredential)
                        UsageAction.TmdbConfigured else UsageAction.TmdbUnconfigured)
                }
            }
            val settingsFocus = remember { FocusRequester() }
            val tabFocus = remember { Page.tabs.map { FocusRequester() } }
            val homeTabFocus = tabFocus.first()
            val homeContentFocus = remember { FocusRequester() }
            val homeRowState = rememberSaveableStateHolder()
            val homeScrollState = remember(selectedSite, sourceHome) { ScrollState(0) }
            var configurationSite by remember { mutableStateOf(false) }
            var selectedSource by remember { mutableStateOf<String?>(null) }
            val rowScroll = remember(selectedSite, selectedSource, sourceHome, tmdb.credentialRevision) { mutableMapOf<String, LazyListState>() }
            var sessionFilm by remember { mutableStateOf<Film?>(null) }
            var sessionSource by remember { mutableStateOf<String?>(null) }
            var sessionTmdbKey by remember { mutableStateOf("") }
            var resumeKey by remember { mutableStateOf<String?>(null) }
            // Only reuse recent carousel details within this source and home load.
            val recentDetails = remember(selectedSource, selectedSite, videos) {
                android.util.LruCache<String, Pair<Long, FilmDetail>>(3)
            }
            var loadError by remember { mutableStateOf(false) }

            var lookupJob by remember { mutableStateOf<Job?>(null) }
            var filmTitle by remember { mutableStateOf("") }
            var sourceMetadata by remember { mutableStateOf<SourceMetadataTarget?>(null) }
            var episodeIndex by remember { mutableIntStateOf(0) }
            var playFailure by remember { mutableStateOf<String?>(null) }
            var route by remember { mutableStateOf(0) }
            var busy by remember { mutableStateOf(false) }
            var active by remember { mutableStateOf<ExoPlayer?>(null) }
            var playerSubtitleInsets by remember { mutableStateOf(PlayerSubtitleInsets()) }
            var videoBounds by remember { mutableStateOf<Rect?>(null) }
            var hasFrame by remember { mutableStateOf(false) }
            var focusPreview by remember { mutableStateOf(true) }
            var fullscreenEpisodeKey by remember { mutableStateOf<String?>(null) }
            var resolvingSession by remember { mutableStateOf<Int?>(null) }
            var resolvingJob by remember { mutableStateOf<Job?>(null) }
            var stationJob by remember { mutableStateOf<Job?>(null) }
            var switchingStation by remember { mutableStateOf<String?>(null) }
            var failedStation by remember { mutableStateOf<String?>(null) }
            var detailSession by remember { mutableIntStateOf(0) }
            var restoreLine by remember(detailSession) { mutableStateOf(false) }
            var detailPresentedAt by remember { mutableLongStateOf(0L) }
            LaunchedEffect(detailSession, navigation.page) {
                if (detailPresentedAt > 0 && navigation.page == Page.Detail) {
                    androidx.compose.runtime.withFrameNanos { }
                    usageAnalytics.measure(UsageMeasure.DetailReady, SystemClock.elapsedRealtime() - detailPresentedAt)
                    detailPresentedAt = 0
                }
            }
            var homeReadyReported by remember { mutableStateOf(false) }
            LaunchedEffect(navigation.page, opening, foreground, analytics.enabled) {
                if (!homeReadyReported && !opening && foreground && navigation.page == Page.Home &&
                    analytics.activeSession() != null) {
                    androidx.compose.runtime.withFrameNanos { }
                    analytics.measure(UsageMeasure.HomeReady, SystemClock.elapsedRealtime() - activityStartedAt)
                    homeReadyReported = true
                }
            }
            val episodeGrid = remember(detailSession, route) { LazyGridState(episodeIndex) }
            val detailLineState = remember(detailSession) { LazyListState(route) }
            var pendingPlaybackOutcome by remember { mutableStateOf<(() -> Unit)?>(null) }
            fun stop(save: Boolean = true) {
                pendingPlaybackOutcome?.invoke()
                pendingPlaybackOutcome = null
                if (save) checkpoint(capture = true)
                playingRecord = null
                rendered = false
                active = null
                hasFrame = false
                playback.stop()
            }
            data class SearchHit(val site: Site, val snapshot: SourceSnapshot, val match: SourceMatch.Found)
            data class CachedMatch(val hits: List<SourceMatch.Found>, val validatedAt: Long, val rejected: Boolean = false)
            var validatingCache by remember { mutableStateOf(false) }
            var staleCache by remember { mutableStateOf(false) }
            var detailHero by remember { mutableStateOf<HomeSlide?>(null) }
            var heroFlight by remember { mutableStateOf<HeroFlight?>(null) }
            var heroReturning by remember { mutableStateOf(false) }
            val heroProgress = remember { Animatable(0f) }
            val flightProgress = heroProgress.asState()
            LaunchedEffect(navigation.page, heroFlight, heroReturning) {
                val flight = heroFlight ?: run {
                    heroProgress.snapTo(0f)
                    return@LaunchedEffect
                }
                when (navigation.page) {
                    Page.Detail -> {
                        android.util.Log.i("PrologueMotion", "hero detail start")
                        traceMotion("hero-enter") { heroProgress.animateTo(1f, TvMotion.heroFlight(1f - heroProgress.value)) }
                    }
                    Page.Home -> {
                        if (heroReturning) {
                            android.util.Log.i("PrologueMotion", "hero home start")
                            if (heroProgress.value > 0f) traceMotion("hero-return") {
                                heroProgress.animateTo(0f, TvMotion.heroFlight(heroProgress.value))
                            }
                            if (heroFlight === flight) heroFlight = null
                        }
                    }
                    Page.Player -> Unit
                    else -> {
                        heroProgress.snapTo(0f)
                        heroFlight = null
                    }
                }
            }
            var detailWork by remember { mutableStateOf<TmdbWork?>(null) }
            var detailSites by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
            var seasonBrowser by remember { mutableStateOf(false) }
            var seasonOrigin by remember { mutableStateOf<SeasonWork?>(null) }
            var seasonFailure by remember { mutableStateOf<String?>(null) }
            var restoreSeasonFocus by remember { mutableStateOf(false) }
            val seasonFocus = remember { FocusRequester() }
            val seasonList = remember(seasonOrigin) { LazyListState() }
            val seasonCache = remember(catalogConfigRevision, subscriptionRevision, sites) {
                android.util.LruCache<String, SeasonDiscovery>(4)
            }
            var activeDetailSite by remember { mutableStateOf<String?>(null) }
            var resourceSearch by remember { mutableStateOf(ResourceSearch.Idle) }
            var aggregating by remember { mutableStateOf(false) }
            var aggregationJob by remember { mutableStateOf<Job?>(null) }

            suspend fun <T> sourceIo(block: () -> T): T =
                sourceLock.withLock { runSourceRequest(block) }
            suspend fun homeDetail(id: String): FilmDetail = sourceIo {
                val cached = recentDetails.get(id)
                if (cached != null && android.os.SystemClock.elapsedRealtime() - cached.first < 30_000L) {
                    cached.second
                } else adapter.filmDetail(id).also {
                    recentDetails.put(id, android.os.SystemClock.elapsedRealtime() to it)
                }
            }
            var sourceTask by remember { mutableStateOf<Job?>(null) }
            var taskLabel by remember { mutableStateOf<String?>(null) }
            var canStopSource by remember { mutableStateOf(false) }
            var sourceSaved by remember { mutableStateOf(false) }
            var sourceRetry by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
            var operation by remember { mutableStateOf<String?>(null) }
            fun runTask(description: String? = null, task: suspend () -> Unit): Job? {
                if (busy) {
                    showTvToast(taskLabel ?: "上一步还在处理中，请稍候")
                    return null
                }
                sourceSaved = false
                operation = description
                busy = true
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        task()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        ensureActive()
                        if (resourceSearch == ResourceSearch.Searching) resourceSearch = ResourceSearch.Failed
                        status = "操作失败，请重试"
                        showTvToast(status)
                        android.util.Log.e("PrologueSource", "source operation failed: ${error.javaClass.simpleName}")
                    } finally {
                        if (sourceTask === coroutineContext.job) {
                            sourceTask = null
                            canStopSource = false
                            taskLabel = null
                            busy = false
                        }
                    }
                }
                sourceTask = job
                job.start()
                return job
            }
            fun cancelSourceTask(job: Job?) {
                job?.cancel()
                if (job != null && sourceTask === job) {
                    sourceTask = null
                    busy = false
                }
            }
            fun cancelConnection() {
                if (!canStopSource) return
                val saved = sourceSaved
                cancelSourceTask(sourceTask)
                taskLabel = null
                canStopSource = false
                showTvToast(if (saved) "已停止连接，影视源已保存" else "已取消")
            }
            LaunchedEffect(navigation.page) {
                if (navigation.page != Page.Settings) sourceRetry = null
            }
            var leavingPlayback by remember { mutableStateOf(false) }
            fun beforeLeavingPlayback(action: () -> Unit) {
                if (leavingPlayback) return
                leavingPlayback = true
                playback.pause()
                checkpoint(capture = true, refresh = true) {
                    action()
                    leavingPlayback = false
                }
            }
            fun closeSeasonBrowser() {
                seasonBrowser = false
                restoreSeasonFocus = true
            }
            LaunchedEffect(restoreSeasonFocus, seasonBrowser) {
                if (restoreSeasonFocus && !seasonBrowser) {
                    withFrameNanos { }
                    seasonFocus.requestFocus()
                    restoreSeasonFocus = false
                }
            }

            fun closeDetail() = beforeLeavingPlayback {
                seasonBrowser = false
                seasonOrigin = null
                seasonFailure = null
                heroReturning = heroFlight != null
                fullscreenEpisodeKey = null
                stationJob?.cancel()
                switchingStation = null
                failedStation = null
                detailSession++
                aggregationJob?.cancel()
                resourceSearch = ResourceSearch.Idle
                detailWork = null
                sourceMetadata = null
                detailHero = null
                detailSites = emptyList()
                activeDetailSite = null
                aggregating = false
                validatingCache = false
                staleCache = false
                stop(save = false)
                closeSessionSource()
                navigation.back()
            }
            BackHandler(enabled = navigation.page != Page.Player) {
                when {
                    canStopSource -> cancelConnection()
                    taskLabel != null -> showTvToast(taskLabel.orEmpty())
                    navigation.page == Page.Detail && seasonBrowser -> if (!busy || resolvingSession != null) {
                        closeSeasonBrowser()
                    } else showTvToast("正在切换剧集，请稍候")
                    navigation.page == Page.Detail && lookupJob?.isActive == true -> {
                        cancelSourceTask(lookupJob)
                        closeDetail()
                    }
                    navigation.page == Page.Detail -> if (!busy || resolvingSession != null) {
                        if (resolvingSession != null) cancelSourceTask(sourceTask)
                        closeDetail()
                    } else showTvToast("正在切换播放资源，请稍候")
                    lookupJob?.isActive == true -> {
                        cancelSourceTask(lookupJob)
                        showTvToast("已取消")
                    }
                    busy -> showTvToast("正在处理，请稍候")
                    navigation.page == Page.Home -> confirmHomeExit()
                    !busy -> navigation.select(Page.Home)
                }
            }
            suspend fun loadSite(site: Site, keepCatalog: Boolean = false) {
                stop()
                val snapshot = adapter.snapshot(site.index)
                val alreadyConnected = selectedSource == snapshot.id
                selectedSite = site
                configurationSite = adapter.isConfigurationSite(site.index)
                if (!alreadyConnected) selectedSource = null
                videos = emptyList()
                loadError = false
                if (!keepCatalog) navigation.reset()
                try {
                    if (!alreadyConnected) sourceIo { adapter.select(site.index) }
                    videos = sourceIo { adapter.films() }
                    status = if (videos.isEmpty()) "${site.name} · 已连接，暂无影片" else "${site.name} · 已连接，${videos.size} 部"
                    if (!configurationSite) {
                        val sourceSaved = withContext(Dispatchers.IO) {
                            runCatching { history.rememberSource(snapshot) }.isSuccess
                        }
                        selectedSource = snapshot.id
                        if (!sourceSaved) showTvToast("已连接，但无法保存默认站点")
                    }
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    loadError = true
                    status = "${site.name} · 连接失败，可重新选择站点重试"
                    showTvToast(status)
                    return
                }

            }

            val browseSites = remember(sites, catalogConfigRevision, subscriptionRevision) { adapter.browsableSites() }
            val catalogSite = selectedSite?.takeIf { it in browseSites }
            val catalogVisible = navigation.page == Page.Catalog
            var catalogRequested by remember(catalogState) { mutableStateOf(false) }
            var catalogConnectFailed by remember(catalogState) { mutableStateOf(false) }
            var catalogSelectionToSave by remember(catalogConfigRevision) { mutableStateOf<Site?>(null) }
            var catalogRetry by remember(catalogState) { mutableIntStateOf(0) }
            val catalogSnapshot = remember(sites, catalogSite, catalogConfigRevision, subscriptionRevision) { catalogSite?.let { adapter.snapshot(it.index) } }
            val catalogReady = catalogSnapshot != null && selectedSource == catalogSnapshot.id
            val sourcesSettingsVisible = navigation.page == Page.Settings && settingsSection == SettingsSection.Sources
            val catalogRequestActive = foreground && !navigation.inPlaybackSession && !busy
            LaunchedEffect(navigation.page, foreground, catalogState, sourcesSettingsVisible) {
                if (catalogVisible) {
                    catalogState.categoryError = false
                    catalogState.pageError = false
                    if (catalogConnectFailed) catalogRetry++
                    catalogRequested = true
                } else if (foreground && (navigation.page == Page.Home || sourcesSettingsVisible) && catalogSnapshot != null) {
                    // Allow Home to commit and receive input before using the shared source adapter.
                    androidx.compose.runtime.withFrameNanos { }
                    delay(250)
                    catalogRequested = true
                }
            }
            LaunchedEffect(catalogSnapshot, catalogState, catalogRequested, catalogRetry, catalogRequestActive) {
                val snapshot = catalogSnapshot ?: return@LaunchedEffect
                if (!catalogRequested || !catalogRequestActive) return@LaunchedEffect
                catalogConnectFailed = false
                if (selectedSource == snapshot.id) return@LaunchedEffect
                try {
                    withTimeout(25_000L) {
                        sourceIo {
                            check(selectedSite == catalogSite && adapter.snapshot(snapshot.index).id == snapshot.id)
                            if (selectedSource != snapshot.id) {
                                adapter.select(snapshot.index)
                                if (selectedSite == catalogSite) selectedSource = snapshot.id
                            }
                        }
                    }
                    ensureActive()
                    status = "${catalogSite?.name} · 已连接"
                    android.util.Log.i("PrologueCatalog", "connected site=${snapshot.index}")
                    if (catalogSelectionToSave == catalogSite) {
                        val saved = withContext(Dispatchers.IO) { runCatching { history.rememberSource(snapshot) }.isSuccess }
                        catalogSelectionToSave = null
                        if (!saved) showTvToast("已连接，但无法保存默认站点")
                    }
                } catch (_: TimeoutCancellationException) {
                    catalogConnectFailed = true
                    android.util.Log.w("PrologueCatalog", "connect timed out site=${snapshot.index}")
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    catalogConnectFailed = true
                    android.util.Log.w("PrologueCatalog", "connect failed: ${error.javaClass.simpleName}")
                }
            }
            CatalogRequests(
                state = catalogState,
                site = catalogSite,
                ready = catalogRequested && catalogReady && catalogRequestActive && (!opening || catalogVisible),
                visible = catalogVisible,
                loadCategories = {
                    sourceIo {
                        check(selectedSource == catalogSnapshot?.id && catalogSnapshot != null)
                        adapter.catalogMetadata()
                    }.also { metadata ->
                        if ((metadata.optJSONArray("class")?.length() ?: 0) == 0 && catalogSite != null) {
                            unavailableCatalogSites = unavailableCatalogSites + catalogSite.index
                        }
                    }
                },
                loadPage = { category, page, filters ->
                    sourceIo {
                        check(selectedSource == catalogSnapshot?.id && catalogSnapshot != null)
                        adapter.categoryPage(category, page, filters)
                    }
                },
            )

            suspend fun activateConfiguration(snapshot: SourceSnapshot, persist: Boolean, resetPlayback: Boolean = true) {
                if (resetPlayback) stop()
                sourceIo {
                    adapter.load(snapshot, snapshot.id.takeIf {
                        it == BUILT_IN_CONFIG_ID || it.startsWith(ManagedSources.PREFIX)
                    })
                    if (persist) history.rememberSource(snapshot)
                }
                subscriptionUrl = adapter.subscriptionUrl
                catalogConfigRevision++
                sites = adapter.siteOptions()
                selectedSource = null
                selectedSite = sites.getOrNull(snapshot.index)
                configurationSite = selectedSite?.let { adapter.isConfigurationSite(it.index) } ?: false
                videos = emptyList()
                loadError = false
                status = selectedSite?.let { "${it.name} · 尚未连接" } ?: "已加载 ${sites.size} 个站点，请选择站点连接"
            }

            fun builtInConfiguration(): SourceSnapshot {
                val site = JSONObject().put("key", "blender-open").put("name", "Blender 开源动画")
                    .put("type", 1).put("api", "asset:blender-open-movies.json")
                val config = JSONObject().put("sites", org.json.JSONArray().put(site))
                return SourceSnapshot(BUILT_IN_CONFIG_ID, config.toString(), "", 0)
            }

            suspend fun selectSettingsStation(configuration: SourceSnapshot?, index: Int) {
                sourceRetry = null
                taskLabel = "正在连接站点"
                canStopSource = true
                val sourceStarted = SystemClock.elapsedRealtime()
                val target = configuration ?: sourceIo { adapter.snapshot(index) }
                val candidate = SourceAdapter(applicationContext)
                var adopted = false
                try {
                    val builtIn = target.id == BUILT_IN_CONFIG_ID
                    val identity = target.id.takeIf { builtIn || it.startsWith(ManagedSources.PREFIX) }
                    val selected = withTimeout(25_000L) {
                        runSourceRequest {
                            candidate.load(target, identity)
                            candidate.select(index)
                            val films = candidate.films()
                            candidate.snapshot(index) to films
                        }
                    }
                    canStopSource = false
                    taskLabel = "正在切换影视源"
                    val sameConfiguration = sourceIo { candidate.sameConfiguration(adapter) &&
                        candidate.subscriptionUrl == adapter.subscriptionUrl }
                    val old = sourceIo {
                        history.rememberSource(selected.first)
                        adapter.also { adapter = candidate }
                    }
                    adopted = true
                    closeSources(listOf(old))
                    if (!sameConfiguration) {
                        catalogConfigRevision++
                        unavailableCatalogSites = emptySet()
                    }
                    sites = candidate.siteOptions()
                    selectedSite = sites.getOrNull(index)
                    configurationSite = false
                    selectedSource = selected.first.id
                    verifiedSettingsSource = selected.first.id
                    catalogConnectFailed = false
                    catalogState.categoryError = false
                    catalogState.pageError = false
                    subscriptionUrl = candidate.subscriptionUrl
                    loadError = false
                    videos = selected.second
                    status = "${selectedSite?.name.orEmpty()} · 已连接"
                    showTvToast("已连接 ${selectedSite?.name.orEmpty()}")
                    usageAnalytics.measure(UsageMeasure.SourceInit, SystemClock.elapsedRealtime() - sourceStarted)
                } catch (error: Exception) {
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    currentCoroutineContext().ensureActive()
                    if (configuration == null && index == selectedSite?.index) {
                        verifiedSettingsSource = null
                        loadError = true
                    }
                    val reason = if (error is TimeoutCancellationException) "连接超时" else "连接失败"
                    val message = if (sourceSaved) "影视源已保存，站点$reason" else "站点$reason"
                    showTvToast(message)
                    if (navigation.page == Page.Settings) sourceRetry = message to { runTask { selectSettingsStation(configuration, index) }; Unit }
                } finally {
                    if (!adopted) closeSources(listOf(candidate))
                }
            }

            LaunchedEffect(importResult) {
                val text = importResult ?: return@LaunchedEffect
                runTask {
                    sourceRetry = null
                    taskLabel = "正在读取并检查影视源"
                    canStopSource = true
                    try {
                        val parsed = withTimeout(20_000L) {
                            runSourceRequest {
                                val candidate = SourceAdapter(applicationContext)
                                try {
                                    val summary = candidate.importConfig(text)
                                    val config = candidate.snapshot(0).copy(id = IMPORTED_SOURCE_CONFIG, index = -1)
                                    config to summary.compatible
                                } finally {
                                    candidate.close()
                                }
                            }
                        }
                        // Keep cancellation outside the persistent write and adapter handover.
                        canStopSource = false
                        taskLabel = "正在保存影视源"
                        val result = withContext(Dispatchers.IO) {
                            val id = history.customConfigurationId(parsed.first)
                            val existing = history.customConfigurations()
                            if (existing.any { it.id == id }) null else {
                                val saved = history.saveCustomConfiguration(parsed.first)
                                saved to (existing + saved).sortedBy { it.id }
                            }
                        }
                        if (result == null) {
                            usageAnalytics.action(UsageAction.SourceFailed)
                            showTvToast("这个影视源已添加")
                            return@runTask
                        }
                        sourceSaved = true
                        customConfigurations = result.second
                        usageAnalytics.action(UsageAction.SourceAdded)
                        if (parsed.second == 1) selectSettingsStation(result.first, 0)
                        else importedConfiguration = result.first
                    } catch (error: Exception) {
                        if (error is CancellationException && error !is TimeoutCancellationException) throw error
                        currentCoroutineContext().ensureActive()
                        usageAnalytics.action(UsageAction.SourceFailed)
                        val reason = (error as? SourceImportFailure)?.message.orEmpty()
                        val message = when {
                            error is TimeoutCancellationException || reason.contains("超时") -> "读取超时"
                            reason.contains("网络") || reason.contains("HTTP") -> "无法打开链接，请检查网络"
                            else -> "无法添加，请检查地址或配置格式"
                        }
                        showTvToast(message)
                        if (navigation.page == Page.Settings) sourceRetry = message to { importResult = text }
                    }
                }
                importResult = null
            }
            suspend fun checkSourceDirectory(manual: Boolean, showResult: Boolean = false) {
                if (syncingSources) return
                if (!managedSources.configured) {
                    if (manual) directoryFeedback = "此版本尚未配置可信目录"
                    if (showResult) showTvToast("此版本尚未配置可信目录")
                    return
                }
                syncingSources = true
                if (manual) directoryFeedback = "正在检查目录…"
                try {
                    val current = withContext(Dispatchers.IO) { history.currentSource?.let(history::source) }
                    val changed = managedSources.sync(current, manual)
                    managedState = withContext(Dispatchers.IO) { managedSources.read() }
                    if (manual) directoryFeedback = if (changed) "目录检查完成" else "已检查，请稍后再试"
                    val updated = managedState.entries.firstOrNull { it.sourceId == current?.id }?.snapshot()
                    if (updated != null && current != null && updated.config != current.config) {
                        // Keep the running adapter and any playback session intact. The next
                        // normal restore uses the already verified address for the same source.
                        if (manual) directoryFeedback = "新地址已验证，下次启动时生效"
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (manual) directoryFeedback = "目录暂不可用，继续使用已保存的源"
                    android.util.Log.w("PrologueManagedSources", "sync failed: ${error.javaClass.simpleName}")
                } finally {
                    syncingSources = false
                    if (showResult) directoryFeedback?.let { showTvToast(it) }
                }
            }

            LaunchedEffect(Unit) {
                val (catalog, custom, previous) = withContext(Dispatchers.IO) {
                    val activeConfig = history.currentSource?.let(history::source)
                    if (activeConfig != null && activeConfig.id != BUILT_IN_CONFIG_ID &&
                        !activeConfig.id.startsWith(ManagedSources.PREFIX)) {
                        history.saveCustomConfiguration(activeConfig)
                    }
                    Triple(managedSources.read(), history.customConfigurations(), activeConfig)
                }
                managedState = catalog
                customConfigurations = custom
                if (previous != null) {
                    val persisted = catalog.entries.firstOrNull {
                        it.sourceId == previous.id && it.previous.isNotEmpty()
                    }?.snapshot() ?: previous
                    runTask { activateConfiguration(persisted, persist = persisted != previous, resetPlayback = false) }
                }
            }
            LaunchedEffect(opening, foreground, autoUpdateSources) {
                if (opening || !foreground || !autoUpdateSources) return@LaunchedEffect
                delay(1_250)
                checkSourceDirectory(manual = false)
            }
            suspend fun applyCustomRefresh(plan: CustomSourceRefresh.Plan): Boolean {
                val updated = plan.updated ?: return false
                // Serialize with source operations, and compare the exact configuration and selection
                // again after the off-thread network check.
                return sourceLock.withLock {
                    if (busy || navigation.inPlaybackSession || selectedSite?.index != plan.base.index.takeIf { it >= 0 }) {
                        return@withLock false
                    }
                    val current = adapter.sites.indices.firstOrNull()?.let {
                        adapter.snapshot(plan.base.index.coerceAtLeast(0)).copy(index = plan.base.index, id = plan.base.id)
                    }
                    if (current != plan.base) return@withLock false
                    runSourceRequest {
                        history.saveCustomConfiguration(updated)
                        val saved = history.currentSource?.let(history::source)
                        if (saved?.subscription == updated.subscription) {
                            history.rememberSource(updated.copy(id = saved.id, index = saved.index))
                        }
                        adapter.applySubscription(updated)
                    }
                    sites = adapter.siteOptions()
                    subscriptionRevision++
                    if (plan.selectedAddressChanged) {
                        catalogState.reloadAfterSourceRefresh()
                        catalogConnectFailed = false
                        catalogRequested = true
                    }
                    customConfigurations = withContext(Dispatchers.IO) { history.customConfigurations() }
                    true
                }
            }

            suspend fun checkCustomRefresh(manual: Boolean, recover: Boolean = false, showResult: Boolean = false) {
                if (subscriptionBusy || subscriptionUrl.isBlank()) return
                subscriptionBusy = true
                if (manual) subscriptionFeedback = "正在检查配置…"
                try {
                    val snapshot = sourceLock.withLock {
                        val index = selectedSite?.index ?: -1
                        if (adapter.sites.isEmpty() || adapter.subscriptionUrl != subscriptionUrl) null
                        else adapter.snapshot(index.coerceAtLeast(0)).let {
                            if (index >= 0) it else it.copy(id = IMPORTED_SOURCE_CONFIG, index = -1)
                        }
                    } ?: return
                    val plan = customRefresh.check(snapshot, manual, recover)
                    if (plan == null) {
                        if (manual) subscriptionFeedback = "已检查，请稍后再试"
                        return
                    }
                    if (plan.needsApproval && manual && navigation.page == Page.Settings) {
                        pendingSubscription = plan
                        subscriptionFeedback = "HTTP 配置更新待确认"
                        return
                    }
                    val applied = !plan.needsApproval && applyCustomRefresh(plan)
                    if (plan.updated == null || applied) {
                        withContext(Dispatchers.IO) { customRefresh.record(plan, applied) }
                        if (subscriptionUrl == snapshot.subscription) subscriptionChecked = customRefresh.lastSuccess(subscriptionUrl)
                    }
                    if (manual) subscriptionFeedback = when {
                        applied -> "配置已更新，已保留当前站点"
                        plan.updated != null -> "配置尚未应用，请在设置中检查"
                        plan.held -> "有站点变化待验证，已保留原配置"
                        else -> "配置无变化"
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (manual) subscriptionFeedback = "检查失败，继续使用已保存的配置"
                    android.util.Log.w("PrologueCustomRefresh", "refresh failed: ${error.javaClass.simpleName}")
                } finally {
                    subscriptionBusy = false
                    if (showResult) subscriptionFeedback?.let { showTvToast(it) }
                }
            }

            LaunchedEffect(subscriptionUrl) {
                subscriptionFeedback = null
                subscriptionChecked = withContext(Dispatchers.IO) { customRefresh.lastSuccess(subscriptionUrl) }
            }
            LaunchedEffect(opening, foreground, subscriptionUrl, autoUpdateSources) {
                if (opening || !foreground || !autoUpdateSources || subscriptionUrl.isBlank()) return@LaunchedEffect
                delay(1_750)
                checkCustomRefresh(manual = false)
            }
            val catalogFailure = catalogConnectFailed || catalogState.categoryError || catalogState.pageError
            var seenCatalogFailures by remember(catalogSnapshot?.id) { mutableIntStateOf(0) }
            LaunchedEffect(catalogFailure, catalogSnapshot?.id) {
                if (catalogFailure && catalogVisible && subscriptionUrl.isNotEmpty()) {
                    seenCatalogFailures++
                    if (seenCatalogFailures >= 2) checkCustomRefresh(manual = false, recover = true)
                }
            }
            LaunchedEffect(active, hasFrame, foreground) {
                if (active == null || !hasFrame || !foreground) return@LaunchedEffect
                while (true) {
                    delay(if (captureAttempts == 0) 1_750 else 2_500)
                    checkpoint(capture = true, periodic = true)
                }
            }

            suspend fun resourceAdapter(snapshot: SourceSnapshot): SourceAdapter = sourceLock.withLock {
                if (snapshot.id == selectedSource) return@withLock adapter
                detailAdapters[snapshot.id]?.let { return@withLock it }
                val instance = SourceAdapter(applicationContext)
                try {
                    runSourceRequest {
                        instance.load(snapshot)
                        instance.select(snapshot.index)
                    }
                    check(navigation.inPlaybackSession && !leavingPlayback)
                    detailAdapters[snapshot.id] = instance
                    instance
                } catch (error: Throwable) {
                    closeSources(listOf(instance))
                    throw error
                }
            }

            suspend fun startPlayback(
                lineIndex: Int, nextEpisode: Int, position: Long? = null, automaticPreview: Boolean = false,
            ) {
                val line = detail?.lines?.getOrNull(lineIndex) ?: return
                val episode = line.episodes.getOrNull(nextEpisode) ?: return
                val started = SystemClock.elapsedRealtime()
                val session = detailSession
                val analyticsOwner = usageAnalytics.activeSession()
                val playbackMode = when {
                    automaticPreview -> PlaybackMode.Preview
                    position != null -> PlaybackMode.Resume
                    else -> PlaybackMode.Formal
                }
                val switchedEpisode = active != null && episodeIndex != nextEpisode
                if (active != null || pendingPlaybackOutcome != null) {
                    if (route != lineIndex) usageAnalytics.action(UsageAction.LineSwitch)
                    if (episodeIndex != nextEpisode) usageAnalytics.action(UsageAction.EpisodeSwitch)
                }
                stop()
                usageAnalytics.action(when {
                    automaticPreview -> UsageAction.Preview
                    position != null -> UsageAction.Resume
                    else -> UsageAction.Play
                })
                var recordedOutcome = false
                fun outcome(action: UsageAction?, result: PlaybackResult) {
                    if (recordedOutcome) return
                    recordedOutcome = true
                    pendingPlaybackOutcome = null
                    action?.let(usageAnalytics::action)
                    usageAnalytics.playbackOutcome(playbackMode, result, analyticsOwner)
                }
                pendingPlaybackOutcome = { outcome(UsageAction.Cancel, PlaybackResult.Cancelled) }
                val snapshot = detailSites.firstOrNull { it.snapshot.id == sessionSource }?.snapshot
                captureAttempts = 0
                lastProgressWriteAt = 0L
                playingRecord = sessionFilm?.let { film ->
                    sessionSource?.let { source -> WatchRecord(
                        source, line.sourceFilmId ?: film.id, film.title, line.flag, episode.id, episode.title,
                        year = detail?.year.orEmpty().ifBlank { film.year },
                        category = detail?.category.orEmpty().ifBlank { film.category },
                        genre = detail?.genre.orEmpty().ifBlank { film.genre },
                        tmdbKey = sessionTmdbKey,
                    ) }
                }
                route = lineIndex
                episodeIndex = nextEpisode
                playFailure = null
                adapter.metrics.keys.removeAll(setOf("spider_player", "address_resolve", "player_ready", "player_first_frame", "play_first_frame"))
                val attempt = currentCoroutineContext().job
                resolvingJob = attempt
                resolvingSession = session
                val deadline = scope.launch {
                    delay(ADDRESS_TIMEOUT_MS)
                    if (resolvingJob === attempt && detailSession == session && navigation.inPlaybackSession) {
                        outcome(UsageAction.ResolveTimeout, PlaybackResult.ResolveTimeout)
                        cancelSourceTask(attempt)
                        resolvingJob = null
                        resolvingSession = null
                        playFailure = "播放线路解析超时，请重试或切换线路"
                        android.util.Log.w("PrologueSourceMatch", "playback address timed out")
                    }
                }
                try {
                    val sourceAdapter = snapshot?.let { resourceAdapter(it) } ?: sessionAdapter ?: adapter
                    if (snapshot != null && snapshot.id != selectedSource) withContext(Dispatchers.IO) {
                        history.rememberSource(snapshot, makeCurrent = false)
                    }
                    if (!navigation.inPlaybackSession || detailSession != session || leavingPlayback) return
                    val address = sourceIo {
                        val result = sourceAdapter.play(line.flag, episode.id)
                        if (BuildConfig.DEBUG) android.util.Log.d("PrologueSourceMatch",
                            "playback handoff line=${line.flag} parse=${result.optInt("parse")} jx=${result.optInt("jx")}")
                        sourceAdapter.resolvePlayback(result)
                    }
                    deadline.cancel()
                    usageAnalytics.addressResolved(SystemClock.elapsedRealtime() - started)
                    if (!navigation.inPlaybackSession || detailSession != session || leavingPlayback) return
                    active = playback.open(
                        address,
                        position = position ?: playingRecord?.let(history::episodeProgress)?.position ?: 0,
                        onSubtitleNotice = ::showTvToast,
                        onQuality = if (analyticsOwner == null) null else { played, buffered, count ->
                            usageAnalytics.playbackQuality(played, buffered, count, analyticsOwner)
                        },
                        onEnded = {
                            playingRecord?.let(history::complete)
                            if (nextEpisode + 1 < line.episodes.size) {
                                scope.launch {
                                    if (detailSession == session && navigation.inPlaybackSession && !leavingPlayback &&
                                        route == lineIndex && episodeIndex == nextEpisode) {
                                        runTask { startPlayback(lineIndex, nextEpisode + 1) }
                                    }
                                }
                            }
                        },
                        onReady = { elapsed -> adapter.metrics["player_ready"] = elapsed },
                        onFirstFrame = { elapsed ->
                            hasFrame = true
                            rendered = true
                            if (BuildConfig.DEBUG) android.util.Log.d("PrologueHistory",
                                "first frame film=${sessionFilm?.id} episode=${episode.title} position=${playback.player?.currentPosition}")
                            val total = SystemClock.elapsedRealtime() - started
                            if (!recordedOutcome) {
                                val restored = position == null || playback.player?.currentPosition?.let {
                                    kotlin.math.abs(it - position) <= 3_000L
                                } == true
                                outcome(null, if (restored) PlaybackResult.Success else PlaybackResult.ResumeMissed)
                                if (switchedEpisode) usageAnalytics.measure(UsageMeasure.EpisodeFrame, total)
                                usageAnalytics.playbackFirstFrame(total, automaticPreview, position != null)
                            }
                            adapter.metrics["play_first_frame"] = total
                            adapter.metrics["player_first_frame"] = elapsed
                            android.util.Log.i("PrologueTiming", "play_first_frame=${total}ms")
                        },
                        onError = { error ->
                            val code = error.errorCode
                            val result = when (code) {
                                in 2000..2999 -> PlaybackResult.Network
                                in 4000..4999 -> PlaybackResult.Decoder
                                else -> PlaybackResult.PlayerError
                            }
                            outcome(UsageAction.PlayerError, result)
                            stop()
                            android.util.Log.w("PrologueSourceMatch", "player load failed code=${error.errorCodeName}")
                            playFailure = "视频加载失败"
                        },
                    )
                } catch (error: Exception) {
                    if (error is CancellationException) {
                        outcome(UsageAction.Cancel, PlaybackResult.Cancelled)
                        throw error
                    }
                    outcome(UsageAction.ResolveFailed, PlaybackResult.ResolveFailed)
                    if (BuildConfig.DEBUG) android.util.Log.w("PrologueSourceMatch",
                        "playback handoff failed line=${line.flag} error=${error.javaClass.simpleName}")
                    if (navigation.inPlaybackSession && detailSession == session && !leavingPlayback) playFailure = if (isCloudLine(line.flag)) {
                        "网盘线路解析失败，请检查配置或切换线路"
                    } else "播放线路解析失败，请重试或切换线路"
                } finally {
                    if (!recordedOutcome && (leavingPlayback || detailSession != session || !navigation.inPlaybackSession)) {
                        outcome(UsageAction.Cancel, PlaybackResult.Cancelled)
                    }
                    deadline.cancel()
                    if (resolvingJob === attempt) {
                        resolvingJob = null
                        resolvingSession = null
                    }
                }
            }

            suspend fun showFilm(
                film: Film, data: FilmDetail, source: String?, focus: Int, playNow: Boolean,
                saved: WatchRecord? = null,
                tmdbOrigin: Boolean = false,
                autoStart: Boolean = playback.preferences.autoPreview,
                onDetailOpened: () -> Unit = {},
            ) {
                val savedLine = saved?.let { record -> data.lines.indexOfFirst { it.flag == record.line } } ?: -1
                val savedEpisode = saved?.let { record ->
                    val episodes = data.lines.getOrNull(savedLine)?.episodes.orEmpty()
                    episodes.indexOfFirst { it.id == record.episodeId }.takeIf { it >= 0 }
                        ?: episodes.indices.filter { record.episode.isNotBlank() && episodes[it].title == record.episode }
                            .singleOrNull()
                }
                if (saved != null && savedEpisode == null) {
                    showTvToast("原播放线路或剧集已不可用")
                    closeSessionSource()
                    return
                }
                sessionFilm = film
                sessionSource = source
                sessionTmdbKey = saved?.tmdbKey ?: detailWork?.id?.takeIf { tmdbOrigin }
                    ?.let { "${it.kind}:${it.id}" }.orEmpty()
                detail = data
                detailPresentedAt = SystemClock.elapsedRealtime()
                detailSession++
                videoBounds = null
                focusPreview = true
                playFailure = null
                route = 0
                episodeIndex = 0
                status = film.title
                filmTitle = film.title
                if (!tmdbOrigin) detailWork = null
                sourceMetadata = if (tmdbOrigin || data.sourceId.isNotBlank() && data.sourceId != film.id) null
                else SourceMetadataTarget(
                    source, film.id, BackdropQuery(
                        film.title, data.year.ifBlank { film.year },
                        data.category.ifBlank { film.category }, data.genre.ifBlank { film.genre },
                    ),
                )
                if (navigation.page != Page.Detail) navigation.openDetail(focus)
                if (playNow) navigation.openPlayer(direct = true)
                onDetailOpened()
                val defaultLine = if (savedLine >= 0) savedLine else {
                    data.lines.indexOfFirst { it.episodes.isNotEmpty() }
                }
                if (defaultLine >= 0) {
                    route = defaultLine
                    episodeIndex = savedEpisode ?: 0
                    if (autoStart || playNow || saved != null) {
                        startPlayback(route, episodeIndex, saved?.position,
                            automaticPreview = autoStart && !playNow && saved == null)
                    }
                } else if (playNow) {
                    playFailure = "暂无可播放剧集"
                }
            }

            suspend fun openFilm(index: Int, playNow: Boolean = false, homeFocus: Int = index) {
                val film = videos.getOrNull(index) ?: return
                if (configurationSite) {
                    if (film.id == "web") {
                        try {
                            val url = sourceIo { adapter.configurationUrl() }
                            showSourceConfiguration(url)
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            showTvToast("暂时无法打开配置中心，请重试")
                        }
                    } else sourceIo { adapter.detail(film.id) }
                    return
                }
                val data = homeDetail(film.id)
                showFilm(film, data, selectedSource, if (playNow) -1 else homeFocus, playNow)
            }

            suspend fun resumeFilm(record: WatchRecord) {
                try {
                    val data = sourceIo {
                        val source = if (record.source == selectedSource) adapter else {
                            val snapshot = checkNotNull(history.source(record.source))
                            SourceAdapter(applicationContext).also {
                                sessionAdapter = it
                                it.load(snapshot)
                                it.select(snapshot.index)
                            }
                        }
                        source.filmDetail(record.filmId)
                    }
                    resumeKey = record.groupKey
                    val film = videos.firstOrNull { selectedSource == record.source && it.id == record.filmId }
                        ?: Film(record.filmId, record.title, "", "", "", "", "", "")
                    showFilm(film, data, record.source, HOME_HISTORY_FOCUS, playNow = false, saved = record)
                } catch (error: Exception) {
                    closeSessionSource()
                    if (error is CancellationException) throw error
                    showTvToast("暂时无法恢复播放")
                }
            }

            val stationMatchSlots = remember { Semaphore(3) }
            val stationCooldown = remember { android.util.LruCache<String, Long>(64) }
            val matchCache = remember { android.util.LruCache<Pair<String, TmdbId>, CachedMatch>(128) }
            val sourceMatchHints = remember { WorkMatchCache(applicationContext, "source-tmdb-matches-v2") }

            fun matchedDetail(hits: List<SearchHit>): FilmDetail {
                val hit = hits.first()
                return if (hits.size == 1) hit.match.detail else {
                    hit.match.detail.copy(lines = hits.flatMap { candidate ->
                        candidate.match.detail.lines.map { line -> line.copy(sourceFilmId = candidate.match.film.id) }
                    })
                }
            }

            suspend fun openMatch(hits: List<SearchHit>, focus: Int, switching: Boolean, onOpened: () -> Unit = {}) {
                val hit = hits.first()
                val data = matchedDetail(hits)
                val previous = sessionAdapter
                val next = detailAdapters[hit.snapshot.id]
                stop()
                sessionAdapter = next
                if (previous != null && previous !in detailAdapters.values) {
                    closeSources(listOf(previous))
                }
                activeDetailSite = hit.snapshot.id
                if (!switching) {
                    showFilm(hit.match.film, data, hit.snapshot.id, focus,
                        playNow = false, tmdbOrigin = true, onDetailOpened = onOpened)
                } else {
                    sessionFilm = hit.match.film
                    sessionSource = hit.snapshot.id
                    detail = data
                    detailSession++
                    route = detail!!.lines.indexOfFirst { it.episodes.isNotEmpty() && !isCloudLine(it.flag) }
                        .takeIf { it >= 0 } ?: detail!!.lines.indexOfFirst { it.episodes.isNotEmpty() }.coerceAtLeast(0)
                    episodeIndex = 0
                    playFailure = null
                    focusPreview = false
                }
            }

            fun showSearchingDetail(film: Film, focus: Int) {
                stop()
                filmTitle = film.title
                sourceMetadata = null
                detail = FilmDetail(emptyList(), film.summary, film.backdrop, film.year,
                    film.genre, film.backdrop, film.category)
                detailSession++
                route = 0
                episodeIndex = 0
                playFailure = null
                resourceSearch = ResourceSearch.Searching
                if (navigation.page != Page.Detail) navigation.openDetail(focus)
            }

            suspend fun playTmdb(work: TmdbWork, focus: Int) {
                val openedAt = SystemClock.elapsedRealtime()
                val searchable = adapter.searchableSites()
                val current = selectedSite?.takeIf { !configurationSite && it in searchable }
                val ordered = (listOfNotNull(current) + searchable)
                    .distinctBy { it.index }
                val snapshots = ordered.map { it to adapter.snapshot(it.index) }.distinctBy { it.second.id }
                fun diskKey(snapshot: SourceSnapshot) = "v3:${snapshot.id}:${work.id.kind}:${work.id.id}"
                fun cachedMatch(snapshot: SourceSnapshot): CachedMatch? {
                    val key = snapshot.id to work.id
                    val entry = matchCache.get(key) ?: return null
                    if (SystemClock.elapsedRealtime() - entry.validatedAt < MATCH_MAX_AGE_MS) return entry
                    matchCache.remove(key)
                    return null
                }
                val cachedHits = snapshots.flatMap { (site, snapshot) ->
                    cachedMatch(snapshot)?.hits.orEmpty().map { SearchHit(site, snapshot, it) }
                }
                detailWork = work
                if (cachedHits.isEmpty() || focus == -1 && heroFlight?.slide?.film?.id == work.film.id) {
                    showSearchingDetail(work.film, focus)
                }
                val diskHints = withContext(Dispatchers.IO) {
                    snapshots.mapNotNull { (_, snapshot) ->
                        sourceMatchHints.get(diskKey(snapshot))?.let { snapshot.id to it }
                    }.toMap()
                }
                var aliases: List<String>? = null
                val aliasLock = Mutex()
                var failed = false
                var rejected = false
                var searched = false
                suspend fun searchSite(
                    site: Site, snapshot: SourceSnapshot, onValidated: (suspend (List<SearchHit>) -> Unit)? = null,
                ): List<SearchHit> {
                    val key = snapshot.id to work.id
                    val cached = cachedMatch(snapshot)
                    val hint = diskHints[snapshot.id]
                    if (cached == null && hint?.negative == true) {
                        searched = true
                        rejected = rejected || hint.value == "rejected"
                        return emptyList()
                    }
                    val age = cached?.let { SystemClock.elapsedRealtime() - it.validatedAt }
                    if (cached != null && age != null) {
                        if (cached.hits.isEmpty() && age < NO_MATCH_FRESH_MS) {
                            searched = true
                            rejected = rejected || cached.rejected
                            return emptyList()
                        }
                        if (cached.hits.isNotEmpty() && onValidated != null &&
                            age < MATCH_FRESH_MS && snapshot.id != activeDetailSite) {
                            return cached.hits.map { SearchHit(site, snapshot, it) }
                        }
                    }
                    val currentSite = site.index == current?.index
                    val own = currentSite && onValidated != null
                    var temporary: SourceAdapter? = null
                    val started = SystemClock.elapsedRealtime()
                    var initialized = false
                    val tag = "${work.id.kind}:${work.id.id} site=${site.name}"
                    suspend fun <T> stationIo(block: () -> T): T =
                        if (own || onValidated != null) sourceIo(block) else runSourceRequest(block)
                    try {
                        val selectCurrent = own && selectedSource != snapshot.id
                        if (selectCurrent) selectedSource = null
                        val retained = detailAdapters[snapshot.id]
                        val instance = if (!own && cached?.hits?.isNotEmpty() == true && onValidated != null) {
                            resourceAdapter(snapshot)
                        } else stationIo {
                            if (own) {
                                if (selectCurrent) {
                                    adapter.select(site.index)
                                    history.rememberSource(snapshot)
                                }
                                adapter
                            } else {
                                retained ?: SourceAdapter(applicationContext).also {
                                    temporary = it
                                    it.load(snapshot)
                                    it.select(site.index)
                                }
                            }
                        }
                        initialized = true
                        if (BuildConfig.DEBUG) android.util.Log.d("PrologueSourceMatch",
                            "$tag init=ok elapsed=${SystemClock.elapsedRealtime() - started}ms")
                        if (own) selectedSource = snapshot.id
                        val matcher = SourceMatcher(work, instance, site.name)
                        matcher.addTitle(work.film.title, "title")
                        matcher.addTitle(work.originalTitle, "original")
                        val existing = if (currentSite && snapshot.id == selectedSource) videos else emptyList()
                        suspend fun loadAliases() {
                            val extra = aliasLock.withLock {
                                aliases ?: tmdb.alternateTitles(work).also { aliases = it }
                            }
                            matcher.addAliases(extra)
                        }
                        val previousFilms = cached?.hits?.map { it.film }
                            ?: listOfNotNull(hint?.hintedFilm())
                        val validated = previousFilms.mapNotNull { previous ->
                            stationIo { matcher.validateCached(previous) } ?: run {
                                loadAliases()
                                stationIo { matcher.validateCached(previous) }
                            }
                        }
                        if (cached?.hits?.isNotEmpty() == true && validated.size < cached.hits.size && !matcher.hasDetailFailure) {
                            matchCache.remove(key)
                            onValidated?.invoke(validated.map { SearchHit(site, snapshot, it) })
                        }
                        if (previousFilms.isNotEmpty() && validated.size == previousFilms.size &&
                            validated.all { it.verifiedYear }) {
                            matchCache.put(key, CachedMatch(validated, SystemClock.elapsedRealtime()))
                            if (temporary != null) {
                                detailAdapters[snapshot.id] = checkNotNull(temporary)
                                temporary = null
                            }
                            return validated.map { SearchHit(site, snapshot, it) }
                        }
                        val found = stationIo { matcher.matchLoaded(existing) ?: matcher.search() }
                        val result = found ?: run {
                            loadAliases()
                            stationIo { matcher.matchLoaded(existing) ?: matcher.search() } ?: matcher.failure()
                        }
                        if (BuildConfig.DEBUG) android.util.Log.d("PrologueSourceMatch",
                            "$tag result=${result.javaClass.simpleName} elapsed=${SystemClock.elapsedRealtime() - started}ms")
                        val hits = when (result) {
                            is SourceMatch.Found -> listOf(SearchHit(site, snapshot, result))
                            is SourceMatch.Choices -> result.matches.map { SearchHit(site, snapshot, it) }
                            SourceMatch.SearchFailed -> { failed = true; emptyList() }
                            SourceMatch.NoReliableMatch -> { searched = true; rejected = true; emptyList() }
                            SourceMatch.NoResults -> { searched = true; emptyList() }
                        }
                        if (result == SourceMatch.SearchFailed) {
                            stationCooldown.put(snapshot.id, SystemClock.elapsedRealtime() + 60_000L)
                            if (cached?.hits?.isNotEmpty() == true) return cached.hits.map { SearchHit(site, snapshot, it) }
                        } else stationCooldown.remove(snapshot.id)
                        val resolved = (validated.map { SearchHit(site, snapshot, it) } + hits)
                            .distinctBy { it.match.film.id }
                        if (resolved.isNotEmpty() || result != SourceMatch.SearchFailed) {
                            matchCache.put(key, CachedMatch(resolved.map { it.match }, SystemClock.elapsedRealtime(),
                                rejected = result == SourceMatch.NoReliableMatch))
                        }
                        val verified = resolved.singleOrNull()?.match?.takeIf { it.verifiedYear }
                        if (verified != null || result == SourceMatch.NoReliableMatch || result == SourceMatch.NoResults) {
                            withContext(Dispatchers.IO) {
                                if (verified != null) {
                                    sourceMatchHints.put(diskKey(snapshot),
                                        WorkMatchCache.Entry(verified.film.matchHint(), negative = false), 7 * 24 * 60 * 60_000L)
                                } else if (resolved.isEmpty()) {
                                    val reason = if (result == SourceMatch.NoReliableMatch) "rejected" else "empty"
                                    sourceMatchHints.put(diskKey(snapshot), WorkMatchCache.Entry(reason, negative = true), 120_000L)
                                }
                            }
                        }
                        if (resolved.isNotEmpty() && temporary != null) {
                            detailAdapters[snapshot.id] = checkNotNull(temporary)
                            temporary = null
                        }
                        return resolved
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        failed = true
                        stationCooldown.put(snapshot.id, SystemClock.elapsedRealtime() + 60_000L)
                        android.util.Log.w("PrologueSourceMatch",
                            "$tag stage=${if (initialized) "match" else "init"} failed=${error.javaClass.simpleName} elapsed=${SystemClock.elapsedRealtime() - started}ms")
                        return emptyList()
                    } finally {
                        temporary?.let { other ->
                            closeSources(listOf(other))
                        }
                    }
                }

                fun replaceStation(snapshot: SourceSnapshot, hits: List<SearchHit>) {
                    val previous = detailSites
                    val first = previous.indexOfFirst { it.snapshot.id == snapshot.id }
                    detailSites = if (first < 0) previous + hits else
                        previous.take(first) + hits + previous.drop(first).filter { it.snapshot.id != snapshot.id }
                    if (snapshot.id != activeDetailSite || hits.isEmpty()) return
                    val fresh = matchedDetail(hits)
                    val old = detail ?: return
                    val oldOwner = sessionFilm?.id
                    val newOwner = hits.first().match.film.id
                    val currentLine = old.lines.getOrNull(route)
                    val currentEpisode = currentLine?.episodes?.getOrNull(episodeIndex)
                    fun retainedEpisode(line: Line): Int {
                        val episode = currentEpisode ?: return -1
                        val exact = line.episodes.indexOfFirst { it.id == episode.id }
                        if (exact >= 0) return exact
                        // A refreshed share can assign a new locator to the same episode.
                        return line.episodes.indices.filter {
                            episode.title.isNotBlank() && line.episodes[it].title == episode.title
                        }.singleOrNull() ?: -1
                    }
                    val selected = fresh.lines.indexOfFirst { line ->
                        currentLine != null && line.flag == currentLine.flag &&
                            (line.sourceFilmId ?: newOwner) == (currentLine.sourceFilmId ?: oldOwner) &&
                            retainedEpisode(line) >= 0
                    }
                    if (selected >= 0) {
                        val positions = fresh.lines.indices.sortedBy { index ->
                            val line = fresh.lines[index]
                            old.lines.indexOfFirst { previous ->
                                previous.flag == line.flag &&
                                    (previous.sourceFilmId ?: oldOwner) == (line.sourceFilmId ?: newOwner)
                            }.takeIf { it >= 0 } ?: Int.MAX_VALUE
                        }
                        val selectedLine = fresh.lines[selected]
                        val episodePositions = currentLine!!.episodes.mapIndexed { index, episode -> episode.id to index }.toMap()
                        val selectedEpisode = selectedLine.episodes[retainedEpisode(selectedLine)]
                        val stableEpisodeOrder = selectedLine.episodes.sortedBy { episode ->
                            if (episode == selectedEpisode) episodeIndex else episodePositions[episode.id] ?: Int.MAX_VALUE
                        }
                        route = positions.indexOf(selected)
                        episodeIndex = stableEpisodeOrder.indexOf(selectedEpisode)
                        detail = fresh.copy(lines = positions.map { index ->
                            if (index == selected) selectedLine.copy(episodes = stableEpisodeOrder) else fresh.lines[index]
                        })
                    } else if (fresh.lines != old.lines || oldOwner != newOwner) {
                        stop()
                        detailSession++
                        route = fresh.lines.indexOfFirst { it.episodes.isNotEmpty() }.coerceAtLeast(0)
                        episodeIndex = 0
                        playFailure = null
                        detail = fresh
                    }
                    sessionFilm = hits.first().match.film
                }

                suspend fun replaceInvalidActive() {
                    if (detailSites.any { it.snapshot.id == activeDetailSite }) return
                    val next = detailSites.firstOrNull()
                    if (next == null) {
                        activeDetailSite = null
                        showSearchingDetail(work.film, focus)
                    } else {
                        openMatch(detailSites.filter { it.snapshot.id == next.snapshot.id }, focus, switching = true)
                        resourceSearch = ResourceSearch.Idle
                    }
                }

                fun startAggregation(remaining: List<Pair<Site, SourceSnapshot>>, refreshing: Boolean = false) {
                    aggregationJob?.cancel()
                    resourceSearch = if (failed) ResourceSearch.Partial else ResourceSearch.Idle
                    aggregating = remaining.isNotEmpty()
                    val pending = if (refreshing) cachedHits.map { it.snapshot.id }.toMutableSet() else mutableSetOf()
                    validatingCache = pending.isNotEmpty()
                    aggregationJob = scope.launch {
                        try {
                            for ((site, snapshot) in remaining) {
                                ensureActive()
                                val found = withTimeoutOrNull(SITE_MATCH_TIMEOUT_MS) {
                                    searchSite(site, snapshot, if (refreshing) { validated ->
                                        replaceStation(snapshot, validated)
                                        if (validated.isEmpty() && snapshot.id == activeDetailSite) {
                                            activeDetailSite = null
                                            replaceInvalidActive()
                                        }
                                    } else null)
                                }
                                if (found == null) failed = true else {
                                    replaceStation(snapshot, found)
                                    if (refreshing && activeDetailSite == null) replaceInvalidActive()
                                }
                                pending.remove(snapshot.id)
                                validatingCache = pending.isNotEmpty()
                                staleCache = pending.any { id ->
                                    matchCache.get(id to work.id)?.let {
                                        SystemClock.elapsedRealtime() - it.validatedAt >= MATCH_FRESH_MS
                                    } == true
                                }
                                if (found?.isNotEmpty() == true && BuildConfig.DEBUG) android.util.Log.d("PrologueSourceMatch",
                                    "aggregated site=${site.name} count=${found.size}")
                                yield()
                            }
                        } finally {
                            if (isActive) {
                                aggregating = false
                                validatingCache = false
                                staleCache = false
                                resourceSearch = when {
                                    detailSites.isNotEmpty() -> if (failed) ResourceSearch.Partial else ResourceSearch.Idle
                                    failed && searched -> ResourceSearch.Partial
                                    failed -> ResourceSearch.Failed
                                    rejected -> ResourceSearch.Unconfirmed
                                    else -> ResourceSearch.Empty
                                }
                            }
                        }
                    }
                }

                if (cachedHits.isNotEmpty()) {
                    detailSites = cachedHits
                    staleCache = cachedHits.any { hit ->
                        val entry = matchCache.get(hit.snapshot.id to work.id)
                        entry != null && SystemClock.elapsedRealtime() - entry.validatedAt >= MATCH_FRESH_MS
                    }
                    val first = cachedHits.first().snapshot.id
                    openMatch(cachedHits.filter { it.snapshot.id == first }, focus, switching = false) {
                        if (BuildConfig.DEBUG) android.util.Log.d("PrologueSourceMatch",
                            "${work.id} resources=cache elapsed=${SystemClock.elapsedRealtime() - openedAt}ms")
                        startAggregation(snapshots, refreshing = true)
                    }
                    return
                }

                val now = SystemClock.elapsedRealtime()
                val prioritized = snapshots.sortedBy { (_, snapshot) ->
                    when {
                        (stationCooldown.get(snapshot.id) ?: 0L) > now -> 3
                        diskHints[snapshot.id]?.negative == false -> 0
                        diskHints[snapshot.id]?.negative == true -> 2
                        else -> 1
                    }
                }
                val firstHits = CompletableDeferred<List<SearchHit>>()
                val opened = CompletableDeferred<Unit>()
                val results = Channel<Pair<SourceSnapshot, List<SearchHit>?>>(capacity = 3)
                aggregationJob?.cancel()
                val scan = scope.launch {
                    try {
                        coroutineScope {
                            val targets = prioritized.iterator()
                            val workers = List(minOf(3, prioritized.size)) {
                                launch {
                                    while (targets.hasNext()) {
                                        ensureActive()
                                        val (site, snapshot) = targets.next()
                                        val hits = withTimeoutOrNull(SITE_MATCH_TIMEOUT_MS) {
                                            stationMatchSlots.withPermit { searchSite(site, snapshot) }
                                        }
                                        results.send(snapshot to hits)
                                    }
                                }
                            }
                            launch {
                                workers.joinAll()
                                results.close()
                            }
                            for ((snapshot, hits) in results) {
                                if (hits == null) {
                                    failed = true
                                    stationCooldown.put(snapshot.id, SystemClock.elapsedRealtime() + 60_000L)
                                }
                                if (hits.isNullOrEmpty()) continue
                                if (firstHits.complete(hits)) opened.await()
                                else replaceStation(snapshot, hits)
                            }
                        }
                        resourceSearch = when {
                            detailSites.isNotEmpty() -> if (failed) ResourceSearch.Partial else ResourceSearch.Idle
                            failed && searched -> ResourceSearch.Partial
                            failed -> ResourceSearch.Failed
                            rejected -> ResourceSearch.Unconfirmed
                            else -> ResourceSearch.Empty
                        }
                        firstHits.complete(emptyList())
                    } finally {
                        results.cancel()
                        if (isActive) aggregating = false
                        firstHits.cancel()
                    }
                }
                aggregationJob = scan
                var handedOff = false
                try {
                    val hits = withTimeoutOrNull(INITIAL_MATCH_TIMEOUT_MS) { firstHits.await() }
                    if (hits == null) {
                        resourceSearch = if (searched) ResourceSearch.Partial else ResourceSearch.Failed
                        android.util.Log.w("PrologueSourceMatch", "${work.id} initial search timed out")
                    } else if (hits.isNotEmpty()) {
                        openMatch(hits, focus, switching = false) {
                            detailWork = work
                            detailSites = hits
                            resourceSearch = ResourceSearch.Idle
                            aggregating = true
                            if (BuildConfig.DEBUG) android.util.Log.d("PrologueSourceMatch",
                                "${work.id} resources=network elapsed=${SystemClock.elapsedRealtime() - openedAt}ms")
                            handedOff = true
                            opened.complete(Unit)
                        }
                    }
                } finally {
                    if (!handedOff) scan.cancel()
                }
            }

            suspend fun openSourceHero(index: Int) {
                val film = videos.getOrNull(index) ?: return
                showSearchingDetail(film, -1)
                val data = try { homeDetail(film.id) }
                    catch (error: Exception) {
                        if (error is CancellationException) throw error
                        resourceSearch = ResourceSearch.Failed
                        playFailure = "影视源详情加载失败，请返回重试"
                        return
                    }
                resourceSearch = ResourceSearch.Idle
                showFilm(film, data, selectedSource, -1, playNow = false)
            }

            val homeVisible = navigation.page == Page.Home && foreground
            val updates = remember { AppUpdates(applicationContext) }
            var updateNotice by remember { mutableStateOf<UpdateRelease?>(null) }
            var updateNoticeFocused by remember { mutableStateOf(false) }
            val updateFocus = remember { FocusRequester() }
            val currentHomeVisible by rememberUpdatedState(homeVisible)
            LaunchedEffect(Unit) {
                delay(2500)
                snapshotFlow { currentHomeVisible && !opening && !busy }.first { it }
                val found = updates.checkForUpdate(manual = false)
                if (currentHomeVisible) updateNotice = found
            }
            LaunchedEffect(updateNotice, homeVisible) {
                if (updateNotice != null) {
                    if (homeVisible) delay(6_000)
                    if (homeVisible && updateNoticeFocused) tabFocus.last().requestFocus()
                    updateNotice = null
                }
            }

            var homeRecommendations by remember(tmdb, tmdb.credentialRevision) { mutableStateOf(HomeRecommendations()) }
            LaunchedEffect(navigation.page, sourceHome, tmdb.credentialRevision) {
                if (navigation.page != Page.Home || sourceHome) return@LaunchedEffect
                // A detail return keeps the same rows and positions for focus restoration.
                if (homeRecommendations.isEmpty) {
                    val visible = homeRecommendations
                    val cached = tmdb.cachedHomeRecommendations()
                    if (homeRecommendations === visible && !cached.isEmpty) homeRecommendations = cached
                }
            }
            var refreshedAt by remember(tmdb.credentialRevision) { mutableLongStateOf(0L) }
            var fetchingHome by remember(tmdb.credentialRevision, sourceHome) { mutableStateOf(true) }
            val homeNetwork = remember { Channel<Unit>(Channel.CONFLATED) }
            LaunchedEffect(homeVisible, sourceHome, tmdb.credentialRevision) {
                if (!homeVisible || sourceHome) return@LaunchedEffect
                var recovered = false
                while (isActive) {
                    if (!recovered && !homeRecommendations.isEmpty && refreshedAt > 0L) {
                        val remaining = 900_000L - (android.os.SystemClock.elapsedRealtime() - refreshedAt)
                        if (remaining > 0 && withTimeoutOrNull(remaining) { homeNetwork.receive() } != null) recovered = true
                    }
                    fetchingHome = true
                    val refreshed = try {
                        tmdb.refreshHomeRecommendations(recovered)
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        HomeRecommendations()
                    } finally {
                        fetchingHome = false
                    }
                    if (!refreshed.isEmpty) refreshedAt = android.os.SystemClock.elapsedRealtime()
                    // With no visible rows, publish the first usable snapshot. Otherwise stage the
                    // background update for a fresh entry so a focused card never changes position.
                    if (homeRecommendations.isEmpty && !refreshed.isEmpty) homeRecommendations = refreshed
                    recovered = withTimeoutOrNull(15 * 60_000L) { homeNetwork.receive() } != null
                }
            }
            val heroNetwork = remember { Channel<Unit>(Channel.CONFLATED) }
            DisposableEffect(foreground, sourceHome) {
                if (!foreground || sourceHome) return@DisposableEffect onDispose {}
                val context = applicationContext
                val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                @Suppress("DEPRECATION")
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (!isInitialStickyBroadcast && network.activeNetworkInfo?.isConnected == true) {
                            heroNetwork.trySend(Unit)
                            homeNetwork.trySend(Unit)
                        }
                    }
                }
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION))
                onDispose { context.unregisterReceiver(receiver) }
            }
            val heroPool by produceState(emptyList<TmdbWork>(), foreground, sourceHome, heroCount, tmdb.credentialRevision) {
                if (!foreground || sourceHome) return@produceState
                if (value.isEmpty()) value = tmdb.cachedHero()
                coroutineScope {
                    val checkSelection = Channel<Boolean>(Channel.CONFLATED)
                    launch {
                        var recovered = false
                        while (isActive) {
                            if (recovered) checkSelection.trySend(true)
                            tmdb.refreshHeroFeeds(heroCount, recovered)
                            checkSelection.trySend(recovered)
                            recovered = withTimeoutOrNull(15 * 60_000L) { heroNetwork.receive() } != null
                        }
                    }
                    if (value.isNotEmpty()) value = tmdb.selectHero(heroCount, false) { prepareHeroFirst(it, tmdb) }
                    while (isActive) {
                        val recovered = withTimeoutOrNull(15_000L) { checkSelection.receive() } ?: false
                        value = tmdb.selectHero(heroCount, recovered) { prepareHeroFirst(it, tmdb) }
                    }
                }
            }
            var autoSourceAttempt by remember(sourceHome, selectedSite) { mutableStateOf(false) }
            LaunchedEffect(sourceHome, homeVisible, selectedSite, busy) {
                val site = selectedSite ?: return@LaunchedEffect
                if (sourceHome && homeVisible && !busy && videos.isEmpty() &&
                    !configurationSite && !autoSourceAttempt) {
                    autoSourceAttempt = true
                    runTask("正在连接影视源") { loadSite(site) }
                }
            }
            val rapidState = remember { mutableStateOf(false) }
            var rapid by rapidState
            val heroOnScreen by remember(homeScrollState) {
                derivedStateOf { homeScrollState.viewportSize == 0 ||
                    homeScrollState.value < homeScrollState.viewportSize * .74f }
            }
            val sourceRows by key(selectedSource, selectedSite) {
                var complete by remember { mutableStateOf(false) }
                produceState(emptyList<HomeRow>(), sourceHome, homeVisible, selectedSource, busy) {
                    if (!sourceHome || !homeVisible || busy || selectedSource == null || configurationSite ||
                        complete) return@produceState
                    val categories = try { sourceIo { adapter.categories() } }
                    catch (error: Exception) {
                        if (error is CancellationException) throw error
                        return@produceState
                    }
                    val visited = mutableSetOf<String>()
                    for (category in categories) {
                        if (value.size >= 8) break
                        val id = category.optString("type_id")
                        val title = category.optString("type_name")
                        if (id.isBlank() || title.isBlank() || !visited.add(id) || value.any { it.key == "site:$id" }) continue
                        // Leave the source lock free during rapid navigation.
                        if (value.size >= 2) delay(250)
                        snapshotFlow { !rapid }.first { it }
                        val films = try {
                            sourceIo { adapter.category(id).map(Film::fromJson).distinctBy { it.id }.take(20) }
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            emptyList()
                        }
                        if (films.isNotEmpty()) value = value + HomeRow("site:$id", title, films)
                    }
                    complete = true
                }
            }
            val today by produceState(remember { homeDates().today }, foreground) {
                while (foreground) {
                    val now = java.util.Calendar.getInstance()
                    value = homeDates(now.timeInMillis).today
                    now.add(java.util.Calendar.DAY_OF_YEAR, 1)
                    now.set(java.util.Calendar.HOUR_OF_DAY, 0)
                    now.set(java.util.Calendar.MINUTE, 0)
                    now.set(java.util.Calendar.SECOND, 0)
                    delay((now.timeInMillis - System.currentTimeMillis()).coerceAtLeast(1000L))
                }
            }
            val tmdbHeroes = remember(sourceHome, heroPool, today) {
                if (sourceHome) emptyList() else heroPool.filter { it.homeEligible(today) }.distinctBy { it.id }
            }
            // Keep shelf order stable if the carousel finishes loading after the rows.
            val heroIdsAtLoad = remember(homeRecommendations, sourceHome, today) { tmdbHeroes.map { it.id }.toSet() }
            val homeRows = remember(sourceHome, sourceRows, homeRecommendations, today) {
                if (sourceHome) {
                    val seen = mutableSetOf<String>()
                    sourceRows.map { row ->
                        val films = row.films.filterNot { it.upcoming(today) }.distinctBy { it.id }
                        // Preserve category membership, but surface fresh titles first.
                        row.copy(films = films.sortedBy { if (it.id in seen) 1 else 0 })
                            .also { seen.addAll(films.map { it.id }) }
                    }
                } else {
                    val heroes = heroIdsAtLoad
                    val used = mutableSetOf<TmdbId>()
                    fun shelf(key: String, label: String, items: List<TmdbWork>): HomeRow {
                        val eligible = items.filter { it.homeEligible(today) && used.add(it.id) }
                        return HomeRow.tmdb(key, label, eligible.sortedBy { if (it.id in heroes) 1 else 0 })
                    }
                    listOf(
                        shelf("trending", "本周热门", homeRecommendations.trending),
                        shelf("recent", "近期上新", homeRecommendations.recent),
                        shelf("rated", "高分电影", homeRecommendations.rated),
                        shelf("popular-tv", "热门剧集", homeRecommendations.tv),
                    )
                }
            }
            val heroWorks = remember(tmdbHeroes) { tmdbHeroes.associateBy { it.film.id } }
            val candidates = remember(sourceHome, tmdbHeroes, videos, configurationSite, today) {
                if (!sourceHome) tmdbHeroes.map { it.film }
                else if (configurationSite) emptyList() else videos.filterNot { it.upcoming(today) }
            }
            var lastDirection by remember { mutableLongStateOf(-1000L) }
            var settleKeys by remember { mutableStateOf<Job?>(null) }
            val (liveHero, moveHero) = key(sourceHome, if (sourceHome) selectedSite else null) {
                if (sourceHome) key(selectedSource) {
                    rememberSourceStack(candidates, heroCount, homeVisible && heroOnScreen, !opening && !busy && !rapid) { film ->
                        homeDetail(film.id)
                    }
                } else rememberHomeSlide(candidates, tmdb, homeVisible && heroOnScreen, heroFlight == null, heroWorks,
                    HeroCounts.last(), allowBackground = !opening && !rapid)
            }
            val searchSites = remember(sites, selectedSite, catalogConfigRevision, subscriptionRevision) {
                val searchable = adapter.searchableSites()
                val current = selectedSite?.takeIf { it in searchable }
                (listOfNotNull(current) + searchable).distinctBy { it.index }
            }
            val searchQueryFocus = remember { FocusRequester() }
            RunSourceSearch(searchState, searchSites) { site, keyword ->
                val snapshot = adapter.snapshot(site.index)
                if (selectedSource == snapshot.id) {
                    sourceIo {
                        check(selectedSource == snapshot.id) { "搜索站点已切换" }
                        adapter.search(keyword)
                    }
                } else {
                    runSourceRequest {
                        val instance = SourceAdapter(applicationContext)
                        try {
                            instance.load(snapshot)
                            instance.select(snapshot.index)
                            instance.search(keyword)
                        } finally {
                            runCatching { instance.close() }
                        }
                    }
                }
            }
            val hero = if (navigation.page == Page.Home) heroFlight?.slide ?: liveHero else liveHero
            val waitingForHome = !sourceHome && hero == null && homeRows.all { it.films.isEmpty() } &&
                history.continueRecords.isEmpty() && fetchingHome
            val lowMemoryDevice = remember {
                (getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
            }
            val mayWarmPosters = !rapid && !opening && homeVisible && hero?.image != null && !busy && !lowMemoryDevice
            MaterialTheme(colorScheme = darkColorScheme()) {
            CompositionLocalProvider(dev.prologue.ui.LocalRapidNavigation provides rapidState, dev.prologue.ui.LocalPosterDate provides today) {
                BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent {
                    val event = it.nativeKeyEvent
                    if (opening && event.action == KeyEvent.ACTION_DOWN) opening = false
                    if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT &&
                        navigation.page != Page.Player) {
                        if (event.repeatCount > 0 || event.eventTime - lastDirection < 180L) {
                            rapid = true
                            settleKeys?.cancel()
                            settleKeys = scope.launch { delay(190); rapid = false }
                        }
                        lastDirection = event.eventTime
                    }
                    false
                }.background(if (navigation.page == Page.Player) Color.Black else PrologueTokens.Background)) {
                    if (homeVisible) updateNotice?.let { notice ->
                        dev.prologue.ui.UpdateNotice(notice,
                            Modifier.align(Alignment.TopEnd).padding(top = 73.dp, end = 40.dp),
                            updateFocus, tabFocus.last(), { updateNoticeFocused = it }) {
                            updateNotice = null
                            settingsSection = SettingsSection.About
                            navigation.select(Page.Settings)
                            updates.download(scope)
                        }
                    }
                    val catalogLayout = catalogGridLayout(maxWidth - PrologueTokens.Space40 * 2,
                        maxHeight, LocalDensity.current.fontScale)
                    val catalogPosterSize = posterDecodeSize(catalogLayout.posterWidth)
                    LaunchedEffect(catalogState, mayWarmPosters, catalogState.loadedPage, catalogPosterSize) {
                        if (!mayWarmPosters || catalogState.loadedPage != 1 || catalogState.selections.isNotEmpty()) return@LaunchedEffect
                        delay(500)
                        for (film in catalogState.films.take(catalogLayout.columns)) {
                            ArtworkCache.prefetchPoster(film, catalogPosterSize, null)
                            delay(80)
                        }
                    }
                    val flight = heroFlight
                    val sharedBackdrop = flight != null && (navigation.page == Page.Home || navigation.page == Page.Detail)
                    if (sharedBackdrop && flight != null) SharedHeroBackdrop(flight, flightProgress)
                    if (!sharedBackdrop && navigation.page == Page.Home && hero != null) {
                        HomeBackdrop(hero, Modifier.fillMaxWidth().fillMaxHeight(HomeBackdropHeightFraction)
                            .offset { IntOffset(0, -homeScrollState.value) })
                    }
                    val target = sourceMetadata.takeIf { navigation.inPlaybackSession }
                    val sourceWork by key(target, tmdb.credentialRevision) {
                        produceState<TmdbWork?>(null) {
                            value = target?.let { tmdb.work(it.query, it.cacheKey) }
                        }
                    }
                    val displayWork = detailWork ?: sourceWork
                    val sourceTitleParts = remember(target) { target?.let { parseMatchTitle(it.query.title) } }
                    val artwork = if (navigation.inPlaybackSession && displayWork != null) {
                        key(displayWork.id, tmdb.credentialRevision) {
                            produceState<TmdbArtworkSet?>(tmdb.cachedDetailArtwork(displayWork)) {
                                value = tmdb.images(displayWork, home = true)
                            }.value
                        }
                    } else null
                    val heroBackground = detailHero?.image?.takeIf {
                        it.origin != dev.prologue.ui.ArtworkOrigin.Poster &&
                            (detailWork != null || artwork?.backdrop == null)
                    }?.bitmap
                    if (navigation.page == Page.Detail && !sharedBackdrop) {
                        DetailBackdrop(artwork, if (detailWork == null) detail?.backdrop.orEmpty() else "",
                            Modifier.matchParentSize(), heroBackground)
                    }
                    if (navigation.inPlaybackSession) {
                        DisposableEffect(Unit) {
                            val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                            window.addFlags(flag)
                            onDispose { window.clearFlags(flag) }
                        }
                        val presentation = navigation.page
                        val sessionPlayer = active
                        LaunchedEffect(presentation, sessionPlayer) {
                            if (sessionPlayer != null) playback.tracePresentation(presentation.name)
                        }
                        val bounds = videoBounds
                        val density = LocalDensity.current
                        val videoModifier = when {
                            navigation.page == Page.Player -> Modifier.fillMaxSize()
                            bounds == null || sessionPlayer == null -> Modifier.size(1.dp)
                            else -> with(density) {
                                Modifier.absoluteOffset {
                                    IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt())
                                }.requiredSize(bounds.width.toDp(), bounds.height.toDp())
                                    .clip(RoundedCornerShape(8.dp))
                            }
                        }
                        val subtitleInsets = if (navigation.page == Page.Player) playerSubtitleInsets else PlayerSubtitleInsets()
                        PlaybackVideo(active, videoModifier, playback.preferences.style, subtitleInsets) { videoSurface = it }
                    }
                    if (navigation.page == Page.Player) {
                        DisposableEffect(Unit) {
                            val decor = window.decorView
                            val flags = decor.systemUiVisibility
                            decor.systemUiVisibility = flags or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            onDispose {
                                decor.systemUiVisibility = flags
                            }
                        }
                        PlayerScreen(
                            player = active,
                            title = filmTitle,
                            foreground = foreground,
                            lines = detail?.lines.orEmpty(),
                            lineIndex = route,
                            episodeIndex = episodeIndex,
                            loading = busy,
                            failure = playFailure,
                            preferences = playback.preferences,
                            onSubtitleInsets = { playerSubtitleInsets = it },
                            onSelect = { line, episode ->
                                if (navigation.playerReturnsToDetail) { focusPreview = false; restoreLine = false }
                                val resume = if (line == route && episode == episodeIndex) active?.currentPosition ?: 0L else 0L
                                runTask { startPlayback(line, episode, resume) }
                            },
                            onExit = {
                                playerSubtitleInsets = PlayerSubtitleInsets()
                                if (navigation.playerReturnsToDetail) {
                                    if (!restoreLine && (!focusPreview || fullscreenEpisodeKey != null)) {
                                        fullscreenEpisodeKey = detail?.lines?.getOrNull(route)?.episodes?.getOrNull(episodeIndex)?.id
                                    }
                                    navigation.closePlayer()
                                }
                                else beforeLeavingPlayback {
                                    if (resolvingSession != null) cancelSourceTask(sourceTask)
                                    stop(save = false)
                                    closeSessionSource()
                                    navigation.closePlayer()
                                }
                            },
                        )
                    } else Column(
                        Modifier.fillMaxSize().then(if (opening) Modifier.graphicsLayer {
                            val phase = motionPhase(openingProgress.value, .48f, .97f)
                            alpha = phase
                            translationY = 6.dp.toPx() * (1f - phase)
                        } else Modifier).navigationArrival(
                            destination = navigation.page,
                            enabled = !sharedBackdrop && (navigation.page != Page.Detail || active == null),
                            topInset = if (navigation.page == Page.Detail) 0.dp else TopNavigationHeight,
                            shadeAlpha = if (navigation.page in listOf(Page.Home, Page.Catalog, Page.Search)) .18f else null,
                        ),
                    ) {
                        val catalogContentFocus = remember { FocusRequester() }
                        var browsingCatalog by remember(navigation.page) {
                            mutableStateOf(navigation.page == Page.Catalog &&
                                navigation.returnIndex != null && catalogState.films.isNotEmpty())
                        }
                        val catalogExpansion = key(navigation.page) {
                            animateFloatAsState(
                                if (browsingCatalog) 0f else 1f, TvMotion.control(), label = "catalog header",
                            )
                        }
                        if (navigation.page != Page.Detail) {
                            TopNavigation(
                                navigation.selectedTab, navigation.tabFocusRequested,
                                navigation::tabFocusRestored,
                                tabFocus, homeContentFocus.takeIf { hero != null || (!busy && !waitingForHome) },
                                onNavigationFocusChanged = {
                                    if (it) browsingCatalog = false
                                },
                                homeScroll = homeScrollState,
                                modifier = if (navigation.page == Page.Catalog) Modifier.catalogHeader(catalogExpansion)
                                    else Modifier,
                                catalogContentFocus = catalogContentFocus,
                                searchContentFocus = searchQueryFocus,
                                settingsFocus = settingsFocus,
                                updateFocus = updateFocus.takeIf { homeVisible && updateNotice != null },
                            ) { tab ->
                                if (navigation.page != tab) {
                                    if (lookupJob?.isActive == true) cancelSourceTask(lookupJob)
                                    if (active != null) stop()
                                    navigation.select(tab, focusTab = false)
                                }
                            }
                        }
                        if (navigation.page == Page.Home) {
                            val homeStateKey = if (sourceHome) "source:${selectedSite?.index}" else "tmdb"
                            homeRowState.SaveableStateProvider(homeStateKey) {
                                val tmdbTitles = remember(heroPool, homeRecommendations) {
                                    (heroPool + homeRecommendations.trending + homeRecommendations.recent +
                                    homeRecommendations.rated + homeRecommendations.tv)
                                        .associate { it.id to it.film.title }
                                }
                                val continueTitles = remember(tmdbTitles, matchCache.putCount(), matchCache.size()) {
                                    if (tmdbTitles.isEmpty()) emptyMap() else matchCache.snapshot().entries
                                        .flatMap { (key, cached) ->
                                            tmdbTitles[key.second]?.let { title ->
                                                cached.hits.map { (key.first to it.film.id) to title }
                                            }.orEmpty()
                                        }
                                        .groupBy({ it.first }, { it.second })
                                        .mapNotNull { (key, titles) -> titles.distinct().singleOrNull()?.let { key to it } }
                                        .toMap()
                                }
                                CompositionLocalProvider(LocalHomeArtworkRequests provides !opening) {
                                    HomeScreen(
                                        rowScroll = rowScroll,
                                        rows = if (opening) {
                                            // The first recommendation shelf can be visible without a watch-history row.
                                            if (history.continueRecords.isEmpty()) homeRows.filter { it.films.isNotEmpty() }.take(1)
                                            else emptyList()
                                        } else homeRows,
                                        open = { film, work, focus, rowKey ->
                                            lookupJob = runTask {
                                                heroFlight = null
                                                navigation.openedKey = "$rowKey:${film.id}"
                                                if (work != null) {
                                                    playTmdb(work, focus)
                                                    return@runTask
                                                }
                                                val data = homeDetail(film.id)
                                                showFilm(film, data, selectedSource, focus, playNow = false)
                                            }
                                        },
                                        hero = hero,
                                        returningMotion = flightProgress.takeIf { sharedBackdrop && heroReturning },
                                        history = history,
                                        continueTitles = continueTitles,
                                        configurationSite = configurationSite,
                                        resumeKey = resumeKey,
                                        resume = { record -> lookupJob = runTask { navigation.openedKey = null; resumeFilm(record) } },
                                        site = if (sourceHome) selectedSite?.name else "TMDB",
                                        loading = busy || waitingForHome,
                                        error = if (sourceHome) loadError else !waitingForHome && hero == null && homeRows.all { it.films.isEmpty() },
                                        scrollState = homeScrollState,
                                        returnKey = navigation.returnKey,
                                        returnIndex = navigation.returnIndex,
                                        focusRestored = navigation::focusRestored,
                                        play = { film ->
                                            val work = hero?.work?.takeIf { it.film.id == film.id } ?: heroWorks[film.id]
                                            val index = videos.indexOfFirst { it.id == film.id }
                                            val visibleSlide = hero?.takeIf { it.film.id == film.id }
                                            if (work != null || index >= 0) lookupJob = runTask {
                                                navigation.openedKey = null
                                                detailHero = visibleSlide
                                                heroReturning = false
                                                if (heroFlight == null && visibleSlide?.image?.let {
                                                        it.origin != dev.prologue.ui.ArtworkOrigin.Poster
                                                    } == true) {
                                                    heroFlight = HeroFlight(visibleSlide, homeScrollState.value)
                                                }
                                                if (work != null) playTmdb(work, -1) else openSourceHero(index)
                                            }
                                        },
                                        moveHero = moveHero,
                                        homeTabFocus = homeTabFocus,
                                        homeContentFocus = homeContentFocus,
                                        configure = { navigation.select(Page.Settings) },
                                        retry = {
                                            if (sourceHome) selectedSite?.let { site -> runTask("正在连接影视源") { loadSite(site) } }
                                            else {
                                                homeNetwork.trySend(Unit)
                                                heroNetwork.trySend(Unit)
                                            }
                                        },
                                    )
                                }
                            }
                        } else if (navigation.page == Page.Catalog) {
                            CatalogScreen(
                                state = catalogState,
                                site = catalogSite,
                                sites = browseSites.filterNot { it.index in unavailableCatalogSites },
                                ready = catalogReady,
                                connecting = busy || catalogSite != null && !catalogReady && !catalogConnectFailed,
                                busy = busy,
                                tabFocus = tabFocus[Page.tabs.indexOf(Page.Catalog)],
                                entryFocus = catalogContentFocus,
                                headerExpansion = catalogExpansion,
                                onGridFocus = { browsingCatalog = it },
                                gridLayout = catalogLayout,
                                returnKey = navigation.returnKey,
                                returnIndex = navigation.returnIndex,
                                focusRestored = navigation::focusRestored,
                                chooseSite = { site ->
                                    if (site == catalogSite) {
                                        catalogConnectFailed = false
                                        catalogRetry++
                                    } else {
                                        catalogSelectionToSave = site
                                        selectedSite = site
                                        selectedSource = null
                                        configurationSite = false
                                        videos = emptyList()
                                        loadError = false
                                    }
                                },
                                checkSourceUpdates = when {
                                    subscriptionUrl.isNotEmpty() -> ({
                                        scope.launch { checkCustomRefresh(manual = true, showResult = true) }; Unit
                                    })
                                    managedState.entries.any { it.sourceId == catalogSnapshot?.id } -> ({
                                        scope.launch { checkSourceDirectory(manual = true, showResult = true) }; Unit
                                    })
                                    else -> null
                                },
                                updateLabel = if (subscriptionUrl.isNotEmpty()) "刷新配置" else "检查更新",
                                retrySite = {
                                    catalogConnectFailed = false
                                    catalogRetry++
                                },
                                openSettings = { navigation.select(Page.Settings) },
                                openFilm = { film, index ->
                                    if (catalogReady) lookupJob = runTask {
                                        navigation.openedKey = film.id
                                        try {
                                            val data = sourceIo { adapter.filmDetail(film.id) }
                                            showFilm(film, data, selectedSource, index, playNow = false)
                                        } catch (error: Exception) {
                                            if (error is CancellationException) throw error
                                            showTvToast("影片详情加载失败，请重试")
                                        }
                                    }
                                },
                            )
                        } else if (navigation.page == Page.Search) {
                            SourceSearchScreen(
                                state = searchState,
                                tmdb = tmdb,
                                sites = searchSites,
                                history = getSharedPreferences("source-search", MODE_PRIVATE),
                                tabFocus = tabFocus[Page.tabs.indexOf(Page.Search)],
                                queryFocus = searchQueryFocus,
                                returnKey = navigation.returnKey,
                                returnIndex = navigation.returnIndex,
                                focusRestored = navigation::focusRestored,
                                onSubmit = {
                                    searchMeasuredAt = SystemClock.elapsedRealtime()
                                    usageAnalytics.action(UsageAction.Search)
                                },
                                open = { result, index ->
                                    lookupJob = runTask {
                                        navigation.openedKey = "${result.site.index}:${result.film.id}"
                                        try {
                                            val (snapshot, data, instance) = sourceIo {
                                                val snapshot = adapter.snapshot(result.site.index)
                                                val instance = if (snapshot.id == selectedSource) adapter
                                                    else SourceAdapter(applicationContext)
                                                try {
                                                    if (instance !== adapter) {
                                                        instance.load(snapshot)
                                                        instance.select(snapshot.index)
                                                    }
                                                    val data = instance.filmDetail(result.film.id)
                                                    history.rememberSource(snapshot, makeCurrent = false)
                                                    Triple(snapshot, data, instance)
                                                } catch (error: Throwable) {
                                                    if (instance !== adapter) runCatching { instance.close() }
                                                    throw error
                                                }
                                            }
                                            sessionAdapter = instance.takeUnless { it === adapter }
                                            showFilm(result.film, data, snapshot.id, index, playNow = false)
                                        } catch (error: Exception) {
                                            if (error is CancellationException) throw error
                                            showTvToast("影片详情加载失败，请重试")
                                        }
                                    }
                                },
                            )
                        } else if (navigation.page == Page.Settings) {
                            val configurationSites = sites.filter { adapter.isConfigurationSite(it.index) }
                            val browsingSites = sites.filterNot { adapter.isConfigurationSite(it.index) }
                            var picker by remember { mutableStateOf<String?>(null) }
                            var confirmation by remember { mutableStateOf<String?>(null) }
                            var artworkBytes by remember { mutableStateOf<Long?>(null) }
                            suspend fun readArtworkSize() {
                                artworkBytes = withContext(Dispatchers.IO) { runCatching { ArtworkCache.diskBytes() }.getOrNull() }
                            }
                            LaunchedEffect(settingsSection) {
                                if (settingsSection == SettingsSection.Data) readArtworkSize()
                            }
                            var sourcePicker by remember { mutableStateOf(false) }
                            var sourceManager by remember { mutableStateOf(false) }
                            var managingId by remember { mutableStateOf<String?>(null) }
                            var lastManagedId by remember { mutableStateOf<String?>(null) }
                            var removeId by remember { mutableStateOf<String?>(null) }
                            var savedRefreshFeedback by remember(managingId) { mutableStateOf<String?>(null) }
                            var savedRefreshBusy by remember { mutableStateOf(false) }
                            var savedRefreshProposal by remember { mutableStateOf<CustomSourceRefresh.Plan?>(null) }
                            suspend fun applySavedRefresh(plan: CustomSourceRefresh.Plan): Boolean {
                                val update = plan.updated ?: return false
                                val saved = withContext(Dispatchers.IO) {
                                    if (history.source(plan.base.id) != plan.base) return@withContext null
                                    history.saveCustomConfiguration(update)
                                    customRefresh.record(plan, true)
                                    history.customConfigurations()
                                } ?: return false
                                customConfigurations = saved
                                return true
                            }
                            suspend fun refreshSavedConfiguration(snapshot: SourceSnapshot) {
                                if (savedRefreshBusy) return
                                savedRefreshBusy = true
                                savedRefreshFeedback = "正在检查…"
                                try {
                                    val plan = customRefresh.check(snapshot, manual = true, recover = false)
                                    savedRefreshFeedback = when {
                                        plan == null -> "请稍后再试"
                                        plan.needsApproval -> {
                                            savedRefreshProposal = plan
                                            null
                                        }
                                        plan.updated != null && applySavedRefresh(plan) -> "影视源已更新"
                                        plan.held -> "有变更待验证，已保留原配置"
                                        else -> "影视源没有变化"
                                    }
                                } catch (error: Exception) {
                                    if (error is CancellationException) throw error
                                    savedRefreshFeedback = "暂时无法检查，已保留原配置"
                                } finally {
                                    savedRefreshBusy = false
                                }
                            }
                            var focusAfterPanel by remember { mutableStateOf<FocusRequester?>(null) }
                            val changeSourceFocus = remember { FocusRequester() }
                            val addSourceFocus = remember { FocusRequester() }
                            val manageSourceFocus = remember { FocusRequester() }
                            LaunchedEffect(taskLabel, busy) {
                                if (taskLabel != null && focusAfterPanel == null) focusAfterPanel = addSourceFocus
                            }
                            LaunchedEffect(focusAfterPanel, busy) {
                                if (!busy) focusAfterPanel?.let { requester ->
                                    withFrameNanos { }
                                    runCatching { requester.requestFocus() }
                                    focusAfterPanel = null
                                }
                            }
                            val activeConfiguration = remember(sites, catalogConfigRevision, subscriptionRevision) {
                                sites.firstOrNull()?.let { adapter.snapshot(it.index) }
                            }
                            val activeGroup = remember(activeConfiguration) { activeConfiguration?.let(history::customConfigurationId) }
                            fun configurationStations(snapshot: SourceSnapshot): List<Site> {
                                val rows = JSONObject(snapshot.config).getJSONArray("sites")
                                return (0 until rows.length()).mapNotNull { index ->
                                    val row = rows.optJSONObject(index) ?: return@mapNotNull null
                                    if (row.optString("api") in setOf("csp_PanConfigGuard", "csp_PanConfig")) return@mapNotNull null
                                    Site(index, row.optString("name"))
                                }
                            }
                            val savedStations = remember(customConfigurations) {
                                customConfigurations.associateWith { configurationStations(it) }
                            }
                            val builtIn = remember { builtInConfiguration() }
                            val switchOptions = remember(browsingSites, savedStations, activeGroup, managedState.entries, activeConfiguration) {
                                buildList {
                                    browsingSites.forEach { add(null to it) }
                                    savedStations.filterKeys { it.id != activeGroup }.forEach { (config, stations) ->
                                        stations.forEach { add(config to it) }
                                    }
                                    managedState.entries.filterNot { it.sourceId == activeConfiguration?.id }.forEach {
                                        add(it.snapshot() to Site(0, it.name))
                                    }
                                    if (activeConfiguration?.id != BUILT_IN_CONFIG_ID) add(builtIn to Site(0, "Blender 开源动画"))
                                }
                            }
                            var openingConfiguration by remember { mutableStateOf(false) }
                            var configuration by remember(sites) { mutableStateOf<Triple<Site, SourceAdapter, String>?>(null) }
                            DisposableEffect(configuration) {
                                val instance = configuration?.second
                                onDispose {
                                    if (instance != null) scope.launch {
                                        sourceIo { runCatching { instance.close() } }
                                    }
                                }
                            }
                            fun openConfiguration(site: Site) {
                                if (configuration?.first == site) return
                                runTask {
                                    try {
                                        val (instance, url) = sourceIo {
                                            val snapshot = adapter.snapshot(site.index)
                                            val instance = SourceAdapter(applicationContext)
                                            try {
                                                instance.load(snapshot)
                                                instance.select(snapshot.index)
                                                instance to instance.configurationUrl()
                                            } catch (error: Throwable) {
                                                runCatching { instance.close() }
                                                throw error
                                            }
                                        }
                                        if (navigation.page == Page.Settings) {
                                            configuration = Triple(site, instance, url)
                                        } else sourceIo { instance.close() }
                                    } catch (error: Exception) {
                                        if (error is CancellationException) throw error
                                        showTvToast("暂时无法连接 Spider 配置")
                                    }
                                }
                            }
                            fun chooseConfiguration() {
                                val entry = configurationSites.singleOrNull()
                                if (entry != null) openConfiguration(entry)
                                else if (configurationSites.isNotEmpty()) {
                                    openingConfiguration = true
                                }
                            }
                            val nativeSection = settingsSection in setOf(SettingsSection.Accounts, SettingsSection.Playback,
                                SettingsSection.Advanced)
                            LaunchedEffect(nativeSection, configurationSites) {
                                if (nativeSection && configuration == null) {
                                    configurationSites.singleOrNull()?.let { openConfiguration(it) }
                                }
                            }
                            SettingsScreen(settingsSection, { settingsSection = it }, sectionsFocus = settingsFocus,
                                settingsTabFocus = tabFocus.last(),
                                sourceContentFocus = changeSourceFocus.takeUnless { busy }) { section ->
                                when (section) {
                                    SettingsSection.Sources -> {
                                        val current = selectedSite?.takeIf { it in browsingSites }
                                        val connection = when {
                                            current == null -> null
                                            loadError || catalogFailure -> "暂不可用"
                                            verifiedSettingsSource != null && selectedSource == verifiedSettingsSource ||
                                                catalogState.categories != null && catalogReady -> "正常"
                                            else -> "连接中"
                                        }
                                        SourceSettingsHome(
                                            station = current?.name, connection = connection, busy = busy,
                                            canChange = switchOptions.isNotEmpty(), addedCount = customConfigurations.size,
                                            automatic = autoUpdateSources, progress = taskLabel,
                                            cancel = if (canStopSource) ::cancelConnection else null,
                                            failed = sourceRetry,
                                            changeFocus = changeSourceFocus, addFocus = addSourceFocus,
                                            manageFocus = manageSourceFocus,
                                            change = { sourcePicker = true },
                                            retry = { current?.let { runTask { selectSettingsStation(null, it.index) } } },
                                            add = {
                                                sourceRetry = null
                                                usageAnalytics.action(UsageAction.SourceAdd)
                                                showImportDialog { focusAfterPanel = addSourceFocus }
                                            },
                                            manage = { sourceManager = true },
                                            toggle = {
                                                autoUpdateSources = !autoUpdateSources
                                                managedSources.enabled = autoUpdateSources
                                            },
                                        )
                                    }
                                    SettingsSection.Advanced -> {
                                        SettingsGroup("影视源恢复")
                                        SettingsAction("加载内置配置", destructive = true, enabled = !busy) { confirmation = "built-in" }
                                        SettingsAction("检查目录更新", enabled = !syncingSources) {
                                            scope.launch { checkSourceDirectory(manual = true) }
                                        }
                                        directoryFeedback?.let { SettingsNote(it) }
                                    }
                                    SettingsSection.Accounts -> Unit
                                    SettingsSection.Playback -> {
                                        val prefs = playback.preferences
                                        val style = prefs.style
                                        SettingsGroup("详情页")
                                        SettingsAction("自动播放预览", checked = prefs.autoPreview) {
                                            prefs.setAutomaticPreview(!prefs.autoPreview)
                                        }
                                        SettingsGroup("字幕")
                                        SettingsAction("默认启用字幕", checked = !prefs.textDisabled) {
                                            prefs.rememberText(!prefs.textDisabled, prefs.textLanguage)
                                        }
                                        SettingsAction("字幕字号", destination = true, detail = listOf("小", "标准", "大")[style.size]) { picker = "size" }
                                        SettingsAction("字幕颜色", destination = true, detail = listOf("白", "柔黄", "浅蓝")[style.color]) { picker = "color" }
                                        SettingsAction("字幕背景", checked = style.background) {
                                            prefs.updateStyle(style.copy(background = !style.background))
                                        }
                                        SettingsAction("字幕位置", destination = true, detail = dev.prologue.ui.PlayerSetting.Position.optionLabels[style.position]) { picker = "position" }
                                        SettingsNote("位置与样式适用于文字字幕。画面内嵌的硬字幕无法调整，图片字幕保留原样")
                                        SettingsNote("字幕语言 ${settingsLanguage(prefs.textLanguage)} · 时间偏移 ${style.offsetMs} ms")
                                        SettingsGroup("音轨")
                                        SettingsNote("首选音轨语言 ${settingsLanguage(prefs.audioLanguage)}")
                                        if (prefs.audioLanguage != null) SettingsAction("恢复自动选择音轨") { prefs.rememberAudio(null) }
                                        SettingsNote("在全屏播放中选择可用字幕和音轨，或调整字幕时间。语言偏好会在之后播放时优先使用")
                                        if (configurationSites.isNotEmpty()) SettingsGroup("影视源播放选项")
                                    }
                                    SettingsSection.Common -> {
                                        SettingsGroup("首页")
                                        SettingsAction("首页内容来源", destination = true, detail = if (sourceHome) "影视源" else "TMDB 推荐") { picker = "home" }
                                        SettingsAction("首页焦点图数量", destination = true, detail = "${heroCount} 部") { picker = "hero" }
                                        SettingsGroup("TMDB")
                                        SettingsAction("配置与连接检测", destination = true, detail = when {
                                            tmdb.customCredential != null -> "自定义凭据"
                                            tmdb.hasBuiltInCredential -> "内置凭据"
                                            else -> "未配置"
                                        }) { showTmdbSettings() }
                                        SettingsNote("TMDB API · $tmdbApiStatus")
                                        SettingsNote("图片代理 · $tmdbProxyStatus")
                                    }
                                    SettingsSection.Data -> {
                                        SettingsGroup("图片")
                                        SettingsAction("清除图片缓存", destructive = true, detail = artworkBytes?.let {
                                            android.text.format.Formatter.formatShortFileSize(this@MainActivity, it)
                                        }, enabled = !busy) { confirmation = "artwork" }
                                        SettingsNote("显示磁盘占用。清理后会重新下载海报、背景图和 Logo")
                                        SettingsGroup("记录")
                                        SettingsAction("清除搜索历史", destructive = true, enabled = !busy) { confirmation = "search" }
                                        SettingsAction("管理观看记录", destination = true, detail = "${history.records.size} 部",
                                            enabled = !busy && history.records.isNotEmpty()) {
                                            val records = history.records.toList()
                                            android.app.AlertDialog.Builder(this@MainActivity, R.style.PrologueDialog)
                                                .setTitle("观看记录")
                                                .setItems(records.map { record ->
                                                    listOf(record.title, record.episode).filter(String::isNotBlank).distinct().joinToString(" · ")
                                                }.toTypedArray()) { _, index ->
                                                    val record = records[index]
                                                    android.app.AlertDialog.Builder(this@MainActivity, R.style.PrologueDialog)
                                                        .setTitle("移除观看记录").setMessage(record.title)
                                                        .setNegativeButton("取消", null)
                                                        .setPositiveButton("移除") { _, _ -> history.remove(record) }
                                                        .show()
                                                }.setNegativeButton("返回", null).show()
                                        }
                                        SettingsAction("清除播放记录", destructive = true, detail = "${history.recordCount} 条",
                                            enabled = !busy && history.recordCount > 0) { confirmation = "watch" }
                                    }
                                    SettingsSection.About -> {
                                        val info = remember { packageManager.getPackageInfo(packageName, 0) }
                                        @Suppress("DEPRECATION")
                                        val code = info.versionCode
                                        SettingsNote("PROLOGUE · Android TV 影视播放器")
                                        SettingsGroup("版本信息")
                                        SettingsNote("版本 ${info.versionName.orEmpty()} · 构建 $code")
                                        SettingsNote(if (BuildConfig.DEBUG) "调试版本" else "发行版本")
                                        dev.prologue.ui.UpdateSettings(updates, scope)
                                        if (usageAnalytics.available) {
                                            SettingsGroup("隐私")
                                            SettingsAction("使用情况统计", enabled = usageAnalytics.ready && !usageAnalytics.deleting,
                                                checked = usageAnalytics.enabled) {
                                                usageAnalytics.choose(!usageAnalytics.enabled)
                                                if (foreground) usageAnalytics.beginForeground()
                                            }
                                            SettingsNote("使用情况统计默认开启，用于改善 PROLOGUE 的功能与性能。不会收集观看记录、搜索内容或影视源地址。你可以随时关闭统计或删除此安装已上报的数据。")
                                            SettingsAction("删除统计数据", destructive = true,
                                                enabled = usageAnalytics.ready && !usageAnalytics.deleting) {
                                                android.app.AlertDialog.Builder(this@MainActivity, R.style.PrologueDialog)
                                                    .setTitle("删除统计数据")
                                                    .setMessage("关闭统计并删除此安装已发送的使用情况数据。")
                                                    .setNegativeButton("取消", null)
                                                    .setPositiveButton("删除") { _, _ ->
                                                        usageAnalytics.deleteInstallation { deleted ->
                                                            showTvToast(if (deleted) "已删除统计数据" else "删除失败，统计已关闭。请联网后重试。")
                                                        }
                                                    }.show()
                                            }
                                        }
                                        SettingsGroup("数据来源")
                                        androidx.compose.foundation.Image(
                                            androidx.compose.ui.res.painterResource(R.drawable.tmdb_attribution),
                                            contentDescription = "The Movie Database",
                                            modifier = Modifier.width(112.dp).height(24.dp),
                                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                        )
                                        SettingsNote("影片资料和部分图片来自 TMDB，播放资源来自已配置的影视源")
                                        SettingsNote("This product uses the TMDB API but is not endorsed or certified by TMDB.")
                                    }
                                }
                                if (nativeSection) {
                                    val active = configuration
                                    if (active == null) {
                                        if (configurationSites.isEmpty()) SettingsNote("当前影视源配置未提供 Spider 设置")
                                        else SettingsAction(if (busy) "正在连接 Spider…" else "连接 Spider 设置", enabled = !busy) {
                                            chooseConfiguration()
                                        }
                                    } else {
                                        if (configurationSites.size > 1) {
                                            SettingsAction("切换配置来源", destination = true, detail = active.first.name, enabled = !busy) {
                                                openingConfiguration = true
                                            }
                                        }
                                        SpiderSettings(this@MainActivity, active.third, section)
                                        if (section == SettingsSection.Advanced) {
                                            SettingsAction("本地备份上传恢复", destination = true, detail = "网页兼容", enabled = !busy) {
                                                showSourceConfiguration(active.third.substringBefore('#') + "#settings")
                                            }
                                        }
                                    }
                                }
                                if (section == SettingsSection.Advanced) {
                                    SettingsGroup("调试工具")
                                        if (BuildConfig.DEBUG) SettingsAction("公开 Spider", enabled = !busy) { runTask {
                                            sourceIo {
                                                adapter.load(assets.open("public-spiders.json").bufferedReader().use { it.readText() })
                                            }
                                            subscriptionUrl = ""
                                            catalogConfigRevision++
                                            sites = adapter.siteOptions()
                                            videos = emptyList()
                                            selectedSite = null
                                            configurationSite = false
                                            selectedSource = null
                                            history.clearCurrentSource()
                                            loadError = false
                                            status = "请选择站点"
                                        } }
                                        SettingsAction("公开样片测试", enabled = !busy) { runTask {
                                            sourceIo {
                                                adapter.load(assets.open("public-test.json").bufferedReader().use { it.readText() })
                                            }
                                            subscriptionUrl = ""
                                            catalogConfigRevision++
                                            sites = adapter.siteOptions()
                                            loadSite(sites.first())
                                        } }
                                }
                            }
                            val closePicker = { picker = null }
                            val prefs = playback.preferences
                            when (picker) {
                                "home" -> SettingsPicker("首页内容来源", listOf("TMDB 推荐", "影视源"),
                                    if (sourceHome) 1 else 0, closePicker) { index ->
                                    sourceHome = index == 1
                                    homePreferences.edit().putBoolean("source_home", sourceHome).apply()
                                }
                                "hero" -> SettingsPicker("首页焦点图数量", HeroCounts.map { "$it 部" },
                                    HeroCounts.indexOf(heroCount), closePicker) { index ->
                                    heroCount = HeroCounts[index]
                                    homePreferences.edit().putInt("hero_count", heroCount).apply()
                                }
                                "size" -> SettingsPicker("字幕字号", listOf("小", "标准", "大"), prefs.style.size, closePicker) {
                                    prefs.updateStyle(prefs.style.copy(size = it))
                                }
                                "color" -> SettingsPicker("字幕颜色", listOf("白", "柔黄", "浅蓝"), prefs.style.color, closePicker) {
                                    prefs.updateStyle(prefs.style.copy(color = it))
                                }
                                "position" -> SettingsPicker("字幕位置", dev.prologue.ui.PlayerSetting.Position.optionLabels, prefs.style.position, closePicker) {
                                    prefs.updateStyle(prefs.style.copy(position = it))
                                }
                            }
                            val closeConfirmation = { confirmation = null }
                            when (confirmation) {
                                "built-in" -> SettingsConfirmation("加载内置配置？",
                                    "将替换当前站点列表，播放记录和其他设置会保留", "加载", closeConfirmation) {
                                    runTask("正在加载内置配置") {
                                        activateConfiguration(builtInConfiguration(), persist = true)
                                    }
                                }
                                "artwork" -> SettingsConfirmation("清除图片缓存？",
                                    "将清除内存与磁盘中的海报、背景图和 Logo。播放记录、观看截图和配置会保留",
                                    "清除", closeConfirmation) {
                                    runTask("正在清理图片缓存") {
                                        val cleared = withContext(Dispatchers.IO) { runCatching { ArtworkCache.clear() }.isSuccess }
                                        readArtworkSize()
                                        showTvToast(if (cleared) "已清除图片缓存" else "清理失败，请重试")
                                    }
                                }
                                "search" -> SettingsConfirmation("清除搜索历史？",
                                    "将删除保存在本机的全部搜索词", "清除", closeConfirmation) {
                                    getSharedPreferences("source-search", MODE_PRIVATE).edit().remove("queries").apply()
                                    showTvToast("已清除搜索历史")
                                }
                                "watch" -> SettingsConfirmation("清除播放记录？",
                                    "将删除所有观看进度和对应截图，影视源与 TMDB 配置会保留",
                                    "清除", closeConfirmation) {
                                    runTask("正在清除播放记录") {
                                        history.clearRecords()
                                        withContext(Dispatchers.IO) { history.clearCovers() }
                                        history.coverChanged()
                                        showTvToast("已清除播放记录")
                                    }
                                }
                            }
                            pendingSubscription?.let { plan ->
                                SettingsConfirmation("应用 HTTP 配置更新？",
                                    "地址由未加密连接提供。仅应用通过检查的普通 HTTPS 站点，插件配置会保留。",
                                    "应用", { pendingSubscription = null }) {
                                    pendingSubscription = null
                                    scope.launch {
                                        val applied = applyCustomRefresh(plan)
                                        if (applied) {
                                            withContext(Dispatchers.IO) { customRefresh.record(plan, true) }
                                            subscriptionChecked = customRefresh.lastSuccess(subscriptionUrl)
                                        }
                                        subscriptionFeedback = if (applied) "配置已更新，已保留当前站点" else "当前配置已改变，请重新检查"
                                    }
                                }
                            }
                            if (sourcePicker) {
                                SettingsPicker("更换影视源", switchOptions.map { it.second.name },
                                    switchOptions.indexOfFirst { it.first == null && it.second == selectedSite },
                                    close = { sourcePicker = false; focusAfterPanel = changeSourceFocus }) { index ->
                                    val (config, station) = switchOptions[index]
                                    if (config != null || station != selectedSite || loadError || catalogFailure) {
                                        runTask { selectSettingsStation(config, station.index) }
                                    }
                                }
                            }
                            val imported = importedConfiguration
                            if (imported != null) {
                                val stations = remember(imported) { configurationStations(imported) }
                                SettingsPicker("选择站点", stations.map { it.name }, -1,
                                    close = {
                                        importedConfiguration = null
                                        focusAfterPanel = addSourceFocus
                                    }) { index -> runTask { selectSettingsStation(imported, stations[index].index) } }
                            }
                            if (sourceManager && managingId == null) {
                                if (customConfigurations.isEmpty()) {
                                    SettingsPanel("已添加的影视源", { sourceManager = false; focusAfterPanel = manageSourceFocus }) {
                                        SettingsNote("还没有添加影视源")
                                        SettingsAction("返回", Modifier.pageFocus(true)) {
                                            sourceManager = false
                                            focusAfterPanel = manageSourceFocus
                                        }
                                    }
                                } else SettingsPicker("已添加的影视源",
                                    customConfigurations.map { config ->
                                        val labels = savedStations[config].orEmpty()
                                        "${labels.firstOrNull()?.name ?: "已添加的影视源"} · ${labels.size} 个站点"
                                    }, customConfigurations.indexOfFirst { it.id == activeGroup },
                                    close = { sourceManager = false; focusAfterPanel = manageSourceFocus },
                                    focusedIndex = customConfigurations.indexOfFirst { it.id == (lastManagedId ?: activeGroup) },
                                ) { index ->
                                    managingId = customConfigurations[index].id
                                    lastManagedId = managingId
                                    sourceManager = true
                                }
                            }
                            val managing = customConfigurations.firstOrNull { it.id == managingId }
                            if (managing != null && removeId == null && pendingSubscription == null && savedRefreshProposal == null) {
                                val labels = savedStations[managing].orEmpty()
                                SettingsPanel(labels.firstOrNull()?.name ?: "影视源管理", { managingId = null }) {
                                    val withinActive = managing.id == activeGroup
                                    SettingsNote(if (withinActive) "正在使用 · ${labels.size} 个站点" else "${labels.size} 个站点")
                                    if (managing.subscription.isNotEmpty()) {
                                        SettingsAction("检查更新", Modifier.pageFocus(true),
                                            enabled = !subscriptionBusy && !savedRefreshBusy && !busy) {
                                            scope.launch {
                                                if (withinActive) checkCustomRefresh(manual = true)
                                                else refreshSavedConfiguration(managing)
                                            }
                                        }
                                        (if (withinActive) subscriptionFeedback else savedRefreshFeedback)?.let { SettingsNote(it) }
                                    }
                                    SettingsAction("删除此影视源", Modifier.pageFocus(managing.subscription.isEmpty())) {
                                        removeId = managing.id
                                    }
                                    androidx.compose.foundation.lazy.LazyColumn(
                                        Modifier.weight(1f, fill = false),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        items(labels.size) { index ->
                                            val site = labels[index]
                                            SettingsAction(site.name, selected = withinActive && site == selectedSite,
                                                enabled = !busy) {
                                                managingId = null
                                                sourceManager = false
                                                focusAfterPanel = manageSourceFocus
                                                runTask { selectSettingsStation(managing, site.index) }
                                            }
                                        }
                                    }
                                }
                            }
                            savedRefreshProposal?.let { plan ->
                                SettingsConfirmation("应用影视源更新？",
                                    "这个链接未加密，请确认你信任它的提供方。", "应用",
                                    { savedRefreshProposal = null }) {
                                    scope.launch {
                                        savedRefreshFeedback = if (applySavedRefresh(plan)) "影视源已更新" else "请重新检查更新"
                                    }
                                }
                            }
                            val removing = removeId
                            if (removing != null) {
                                val deletingCurrent = removing == activeGroup
                                SettingsConfirmation("删除此影视源？",
                                    if (deletingCurrent) "这是当前使用的影视源。删除后将恢复内置影视源，播放记录会保留。"
                                    else "删除后可通过原链接重新添加，播放记录会保留。",
                                    "删除", { removeId = null }) {
                                    runTask("正在删除影视源") {
                                        if (deletingCurrent) activateConfiguration(builtInConfiguration(), persist = true)
                                        customConfigurations = withContext(Dispatchers.IO) {
                                            history.removeCustomConfiguration(removing)
                                            history.customConfigurations()
                                        }
                                        managingId = null
                                        sourceManager = false
                                        focusAfterPanel = manageSourceFocus
                                    }
                                }
                            }
                            if (openingConfiguration) SettingsSitePicker("选择 Spider 配置中心", configurationSites, null,
                                close = { openingConfiguration = false }) { site -> openConfiguration(site) }
                        } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (navigation.page == Page.Detail) {
                                detail?.let { data ->
                                    val work = displayWork
                                    val sourceSeason = sourceTitleParts?.season.takeIf { sourceWork != null && detailWork == null }
                                    val metadataFilm = work?.film?.let { film ->
                                        if (sourceSeason == null) film else film.copy(year =
                                            target?.query?.year.orEmpty().ifBlank {
                                                sourceTitleParts?.taggedYear?.toString().orEmpty()
                                            }.ifBlank { film.year })
                                    }
                                    val stations = detailSites.groupBy { it.snapshot.id }.values.toList()
                                    fun switchStation(options: List<SearchHit>) {
                                        val id = options.firstOrNull()?.snapshot?.id ?: return
                                        if (id == activeDetailSite || id == switchingStation) return
                                        stationJob?.cancel()
                                        switchingStation = id
                                        failedStation = null
                                        stationJob = scope.launch {
                                            try {
                                                withTimeout(15_000L) { openMatch(options, -1, switching = true) }
                                            } catch (error: Exception) {
                                                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                                                if (switchingStation == id) failedStation = id
                                            } finally {
                                                if (switchingStation == id) switchingStation = null
                                            }
                                        }
                                    }
                                    var showSwitchPending by remember { mutableStateOf(false) }
                                    LaunchedEffect(switchingStation) {
                                        showSwitchPending = false
                                        if (switchingStation != null) {
                                            delay(300L)
                                            showSwitchPending = true
                                        }
                                    }
                                    seasonFailure?.let { message ->
                                        LaunchedEffect(message) { showTvToast(message); seasonFailure = null }
                                    }
                                    val series = detailWork?.id?.kind == "tv" || displayWork?.id?.kind == "tv" ||
                                        sourceKind(data.category) == "tv" || parseMatchTitle(filmTitle).season != null ||
                                        data.lines.any { it.episodes.size > 40 } ||
                                        data.category.contains("动漫") || data.category.contains("动画")
                                    val seasonWork = seasonOrigin ?: if (series) {
                                        val title = detailWork?.film?.title ?: parseMatchTitle(filmTitle).base
                                        SeasonWork(title, detailWork ?: displayWork, data.year)
                                    } else null
                                    val key = seasonWork?.let { origin ->
                                        origin.work?.id?.let { "${it.kind}:${it.id}" }
                                            ?: "${matchTitleKey(origin.title)}:${origin.sourceYear}"
                                    }
                                    val discovery = remember(seasonCache, key) {
                                        key?.let { seasonCache.get(it) ?: SeasonDiscovery().also { entry -> seasonCache.put(it, entry) } }
                                    }
                                    val seasonSites = remember(discovery, sites) {
                                        val searchable = adapter.searchableSites()
                                        (listOfNotNull(selectedSite?.takeIf { it in searchable }) + searchable)
                                            .distinctBy { it.index }.map { it to adapter.snapshot(it.index) }
                                    }
                                    LaunchedEffect(discovery, detailSites, sessionFilm, sessionSource) {
                                        if (discovery != null) {
                                            val current = sessionFilm
                                            val source = sessionSource
                                            val seeded = detailSites.map { SeasonResource(it.site, it.snapshot, it.match.film) }
                                            val selected = seasonSites.firstOrNull { it.second.id == source }
                                            discovery.include(seeded + if (current != null && selected != null && data.lines.isNotEmpty()) {
                                                listOf(SeasonResource(selected.first, selected.second, current))
                                            } else emptyList())
                                        }
                                    }
                                    LaunchedEffect(discovery, discovery?.limit, foreground) {
                                        if (!foreground || discovery == null || seasonWork == null) return@LaunchedEffect
                                        if (!seasonBrowser) delay(1_800L)
                                        discovery.discover(seasonWork, seasonSites, tmdb::alternateTitles) { snapshot, queries ->
                                            runSourceRequest {
                                                val instance = SourceAdapter(applicationContext)
                                                try {
                                                    instance.load(snapshot)
                                                    instance.select(snapshot.index)
                                                    val found = mutableListOf<Film>()
                                                    var anyResponse = false
                                                    for (query in queries) {
                                                        try {
                                                            found += instance.search(query)
                                                            anyResponse = true
                                                        } catch (error: CancellationException) {
                                                            throw error
                                                        } catch (_: Exception) {
                                                            // Other spellings may still succeed on this station.
                                                        }
                                                    }
                                                    check(anyResponse)
                                                    found
                                                } finally {
                                                    instance.close()
                                                }
                                            }
                                        }
                                    }
                                    fun openSeasonResource(resource: SeasonResource) {
                                        if (sessionSource == resource.snapshot.id && sessionFilm?.id == resource.film.id) return
                                        runTask("正在加载剧集") {
                                            seasonFailure = null
                                            val previousKey = sessionSource?.let { source -> sessionFilm?.id?.let { source to it } }
                                            val previousLine = data.lines.getOrNull(route)
                                            val previousEpisode = previousLine?.episodes?.getOrNull(episodeIndex)
                                            if (previousKey != null && previousLine != null && previousEpisode != null) {
                                                discovery?.positions?.put(previousKey, previousLine.flag to previousEpisode.id)
                                            }
                                            try {
                                                val next = withTimeout(12_000L) { resourceAdapter(resource.snapshot) }
                                                val resolved = withTimeout(12_000L) {
                                                    sourceIo { next.filmDetail(resource.film.id) }
                                                }
                                                if (resolved.lines.none { it.episodes.isNotEmpty() }) {
                                                    seasonFailure = "此资源没有可用选集"
                                                    return@runTask
                                                }
                                                withContext(Dispatchers.IO) {
                                                    history.rememberSource(resource.snapshot, makeCurrent = false)
                                                }
                                                aggregationJob?.cancelAndJoin()
                                                stop()
                                                sessionAdapter = next
                                                detailSites = emptyList()
                                                activeDetailSite = null
                                                aggregating = false
                                                validatingCache = false
                                                staleCache = false
                                                detailHero = null
                                                resourceSearch = ResourceSearch.Idle
                                                showFilm(resource.film, resolved, resource.snapshot.id, -1,
                                                    playNow = false, autoStart = false)
                                                discovery?.positions?.get(resource.key)?.let { (flag, id) ->
                                                    val index = resolved.lines.indexOfFirst { line ->
                                                        line.flag == flag && line.episodes.any { it.id == id }
                                                    }
                                                    if (index >= 0) {
                                                        route = index
                                                        episodeIndex = resolved.lines[index].episodes.indexOfFirst { it.id == id }
                                                    }
                                                }
                                            } catch (error: Exception) {
                                                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                                                seasonFailure = "资源加载失败，可以重试"
                                            }
                                        }
                                    }
                                    val detailContent: @Composable () -> Unit = {
                                    DetailScreen(
                                        title = work?.film?.title ?: filmTitle,
                                        detail = data,
                                        artwork = artwork,
                                        metadataFilm = metadataFilm,
                                        tmdbScore = work?.displayRating(),
                                        voteCount = work?.votes ?: 0,
                                        episodeMarks = remember(sessionSource, sessionFilm?.id, data, route) {
                                            derivedStateOf {
                                                data.lines.getOrNull(route)?.let { line ->
                                                    history.marks(sessionSource, line.sourceFilmId ?: sessionFilm?.id, line.flag)
                                                }.orEmpty()
                                            }
                                        }.value,
                                        sourceSeason = sourceSeason,
                                        episodeSeason = data.lines.getOrNull(route)?.sourceFilmId?.let { id ->
                                            stations.firstOrNull { it.first().snapshot.id == activeDetailSite }
                                                ?.firstOrNull { it.match.film.id == id }
                                                ?.match?.film?.title?.let(::parseMatchTitle)?.season
                                        }.let { season ->
                                            if (data.lines.getOrNull(route)?.sourceFilmId != null) season
                                            else parseMatchTitle(data.sourceTitle.ifBlank { sessionFilm?.title.orEmpty() }).season
                                                ?: sessionFilm?.title?.let(::parseMatchTitle)?.season
                                        },
                                        stationNames = stations.map { it.first().site.name },
                                        stationIds = stations.map { it.first().snapshot.id },
                                        validatingCache = validatingCache,
                                        staleCache = staleCache,
                                        selectedStation = stations.indexOfFirst { it.first().snapshot.id == activeDetailSite },
                                        findingStations = aggregating,
                                        resourceSearch = resourceSearch,
                                        onRetrySearch = {
                                            detailWork?.let { retry -> lookupJob = runTask { playTmdb(retry, -1) } }
                                        },
                                        canBrowseOtherResources = work != null,
                                        browseSeasons = seasonWork?.let { origin ->
                                            {
                                                seasonOrigin = origin
                                                usageAnalytics.action(UsageAction.Seasons)
                                                seasonBrowser = true
                                                seasonFailure = null
                                            }
                                        },
                                        seasonFocus = seasonFocus,
                                        onManualSearch = {
                                            if (work != null) {
                                                cancelSourceTask(lookupJob)
                                                aggregationJob?.cancel()
                                                stationJob?.cancel()
                                                detailSession++
                                                aggregating = false
                                                validatingCache = false
                                                staleCache = false
                                                closeSessionSource()
                                                searchState.submit(work.film.title)
                                                searchState.relatedTitles = listOf(work.originalTitle)
                                                    .filter { it.isNotBlank() && it != work.film.title }
                                                scope.launch {
                                                    val names = tmdb.alternateTitles(work)
                                                    if (navigation.page == Page.Search && searchState.submitted == work.film.title) {
                                                        searchState.relatedTitles = (searchState.relatedTitles + names)
                                                            .filter { it.isNotBlank() && it != work.film.title }.distinct().take(8)
                                                    }
                                                }
                                                detailWork = null
                                                sourceMetadata = null
                                                detailHero = null
                                                resourceSearch = ResourceSearch.Idle
                                                navigation.select(Page.Search)
                                            }
                                        },
                                        onStation = { station -> stations.getOrNull(station)?.let(::switchStation) },
                                        stationSwitchPending = switchingStation != null && showSwitchPending,
                                        stationSwitchFailed = failedStation != null,
                                        retryStationSwitch = {
                                            stations.firstOrNull { it.firstOrNull()?.snapshot?.id == failedStation }
                                                ?.let(::switchStation)
                                        },
                                        lineIndex = route,
                                        episodeIndex = episodeIndex,
                                        loading = busy && resourceSearch != ResourceSearch.Searching,
                                        hasFrame = hasFrame,
                                        previewLoading = resolvingSession == detailSession,
                                        previewIdle = active == null && resolvingSession != detailSession,
                                        playing = hasFrame && active?.isPlaying == true,
                                        failure = playFailure,
                                        onVideoBounds = { videoBounds = it },
                                        episodeGrid = episodeGrid,
                                        lineState = detailLineState,
                                        focusPreview = focusPreview,
                                        returnEpisodeKey = fullscreenEpisodeKey,
                                        onEpisodeFocusRestored = { fullscreenEpisodeKey = null },
                                        restoreLine = restoreLine,
                                        onLineRestored = { restoreLine = false },
                                        onFullscreen = { fromPreview, episodeKey, fromLine ->
                                            if (active != null) {
                                                restoreLine = fromLine; fullscreenEpisodeKey = episodeKey
                                                focusPreview = fromPreview
                                                navigation.openPlayer(direct = false)
                                            } else if (!busy && data.lines.getOrNull(route)?.episodes?.isNotEmpty() == true) {
                                                runTask {
                                                    startPlayback(route, episodeIndex)
                                                    if (active != null && navigation.page == Page.Detail) {
                                                        restoreLine = fromLine; fullscreenEpisodeKey = episodeKey
                                                        focusPreview = fromPreview
                                                        navigation.openPlayer(direct = false)
                                                    }
                                                }
                                            }
                                        },
                                        onSelect = { line, episode -> runTask { startPlayback(line, episode) } },
                                        archiveKey = work?.id,
                                        cachedMetadata = work?.id?.let(tmdb::cachedDetailMetadata),
                                        heroLogo = detailHero?.logo.takeIf { detailWork != null || artwork?.logo == null },
                                        heroTitle = heroFlight?.slide?.displayTitle,
                                        heroBackdrop = heroBackground,
                                        heroEntrance = sharedBackdrop,
                                        heroProgress = flightProgress.takeIf { sharedBackdrop },
                                        animateEntrance = active == null,
                                        loadMetadata = { work?.id?.let { tmdb.detailMetadata(it) } },
                                        loadGallery = { work?.id?.let { tmdb.detailGallery(it) }.orEmpty() },
                                        loadCredits = { work?.id?.let { tmdb.detailCredits(it) } },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    }
                                    detailContent()
                                    if (seasonBrowser && discovery != null) {
                                        dev.prologue.ui.MoreSourcesPicker(
                                            discovery, seasonSites.size, seasonList,
                                            sessionSource?.let { source -> sessionFilm?.id?.let { source to it } },
                                            ::closeSeasonBrowser,
                                        ) { resource ->
                                            openSeasonResource(resource)
                                            closeSeasonBrowser()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (!seasonBrowser && navigation.page == Page.Detail && flight != null) {
                        OutgoingHeroContent(flight, flightProgress)
                    }
                    if (opening) BrandOpening(openingProgress) {
                        opening = false
                        android.util.Log.i("PrologueMotion", "brand opening finished")
                    }
                    // Source controls show progress immediately. Avoid flashing a second overlay on fast cache hits.
                    val pending = sourceTask
                    var showPending by remember(pending) { mutableStateOf(false) }
                    LaunchedEffect(pending) {
                        if (pending != null) {
                            delay(180)
                            showPending = true
                        }
                    }
                    if (busy && showPending && !opening && tvToast == null && navigation.page != Page.Player &&
                        !(sourcesSettingsVisible && taskLabel != null)) {
                        val label = taskLabel ?: operation ?: when {
                            resolvingSession != null -> "正在连接播放线路"
                            lookupJob?.isActive == true -> "正在加载影片"
                            navigation.page == Page.Settings -> "正在处理设置"
                            navigation.page == Page.Detail -> "正在加载播放资源"
                            else -> "正在加载影视源"
                        }
                        val cancelable = canStopSource || !seasonBrowser &&
                            (lookupJob?.isActive == true || resolvingSession != null)
                        dev.prologue.ui.TvNotice(if (cancelable) "$label…  ·  按返回取消" else "$label…",
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp), loading = true)
                    }
                    tvToast?.let { notice ->
                        LaunchedEffect(notice) {
                            delay((notice.expires - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                            if (tvToast == notice) tvToast = null
                        }
                        dev.prologue.ui.TvNotice(notice.message,
                            Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 32.dp))
                    }
                    if (navigation.page == Page.Home) lastHomeBack?.let { requestedAt ->
                        LaunchedEffect(requestedAt) {
                            delay((2_000L - (SystemClock.elapsedRealtime() - requestedAt)).coerceAtLeast(0L))
                            if (lastHomeBack == requestedAt) lastHomeBack = null
                        }
                        HomeExitHint(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 32.dp))
                    }
                }
            }
            }
        }
    }
    private fun captureAnalyticsDisplay(analytics: dev.prologue.analytics.UsageAnalytics) {
        @Suppress("DEPRECATION")
        val output = windowManager.defaultDisplay
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            analytics.measure(UsageMeasure.DisplayWidth, output.mode.physicalWidth.toLong())
            analytics.measure(UsageMeasure.DisplayHeight, output.mode.physicalHeight.toLong())
        }
        @Suppress("DEPRECATION")
        analytics.measure(UsageMeasure.RefreshRate, (output.refreshRate * 1000).toLong())
        val decor = window.decorView
        if (decor.width > 0 && decor.height > 0) {
            analytics.measure(UsageMeasure.RenderWidth, decor.width.toLong())
            analytics.measure(UsageMeasure.RenderHeight, decor.height.toLong())
        }
        analytics.runtimeAbi()
    }

    private var activityStartedAt = 0L
    private var nextForegroundCold = !openingShownInProcess
    private var foregroundStartedAt = 0L

    override fun onStart() {
        if (foregroundStartedAt == 0L) foregroundStartedAt = SystemClock.elapsedRealtime()
        super.onStart()
    }

    override fun onResume() { super.onResume(); foreground = true }
    override fun onPause() { foregroundStartedAt = 0; usageAnalytics.endForeground(); tvToast = null; lastHomeBack = null; homeBackHeld = false; foreground = false; checkpoint(capture = true, refresh = true); super.onPause() }
    override fun onStop() { sourceDialog?.dismiss(); super.onStop(); playback.pause() }
    override fun onLowMemory() {
        super.onLowMemory()
        usageAnalytics.action(UsageAction.LowMemory)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) ArtworkCache.trimMemory()
    }

    override fun onDestroy() {
        playback.stop()
        closeSources(detachSessionSources() + adapter)
        super.onDestroy()
    }
}
