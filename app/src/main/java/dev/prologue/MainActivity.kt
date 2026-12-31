package dev.prologue

import dev.prologue.ui.SharedPageBackground
import dev.prologue.ui.blendIntoPageBackground
import dev.prologue.ui.receiveInSourceOrder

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
import androidx.compose.runtime.collectAsState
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
import dev.prologue.ui.CatalogPageInset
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
import dev.prologue.ui.DetailReadingShade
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
import dev.prologue.playback.sameEpisodeOrder
import dev.prologue.playback.previewLimit
import dev.prologue.playback.PlaybackController
import dev.prologue.playback.WatchHistory
import dev.prologue.playback.WatchRecord
import dev.prologue.playback.SourceSnapshot
import dev.prologue.ui.BrandOpening
import dev.prologue.ui.StartupBrandCover
import dev.prologue.ui.prepareThemeOpening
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
import dev.prologue.ui.showSpiderLogin
import dev.prologue.ui.spiderConfigurationJson
import dev.prologue.ui.SpiderSettings
import dev.prologue.ui.SettingsCard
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

private data class SourceMetadataTarget(val source: String?, val filmId: String, val query: BackdropQuery) {
    val cacheKey get() = source?.let {
        dev.prologue.playback.digest(org.json.JSONArray(
            listOf(it, filmId, query.title, query.year, query.category, query.genre),
        ).toString())
    }
}

private data class SourceDetailRequest(val film: Film, val index: Int, val site: Site? = null, val home: Boolean = false)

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

    override fun finish() {
        // Playback errors and plugin callbacks must not close the host Activity.
        if (navigation.inPlaybackSession && !isFinishing) {
            android.util.Log.w("ProloguePlayback", "Ignored finish during playback", Throwable())
            return
        }
        if (BuildConfig.DEBUG) android.util.Log.i("PrologueExit", "finish page=${navigation.page}", Throwable())
        super.finish()
    }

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
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
        if (OpeningPresentationGate.isActive) return
        if (foreground && hasWindowFocus()) {
            tvToast = TvToast(message, SystemClock.elapsedRealtime() + 2_000L)
        } else {
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private var importResult by mutableStateOf<String?>(null)
    private var tmdbApiStatus by mutableStateOf("尚未检测")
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
        val density = resources.displayMetrics.density
        val edge = (152 * density).toInt()
        hint.setPadding(0, (12 * density).toInt(), 0, (8 * density).toInt())
        val panel = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            // When the TV keyboard consumes the lower half of the screen,
            // shrink the QR preview before measuring the address field down to zero.
            addView(qr, android.widget.LinearLayout.LayoutParams(edge, edge, 1f))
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
        val builtIn = android.widget.RadioButton(this).apply {
            id = android.view.View.generateViewId()
            text = "内置服务"
            isEnabled = tmdb.hasBuiltInCredential
        }
        val manual = android.widget.RadioButton(this).apply {
            id = android.view.View.generateViewId()
            text = "手动配置"
        }
        val modes = android.widget.RadioGroup(this).apply {
            orientation = android.widget.RadioGroup.HORIZONTAL
            addView(builtIn, android.widget.RadioGroup.LayoutParams(0, -2, 1f))
            addView(manual, android.widget.RadioGroup.LayoutParams(0, -2, 1f))
            check(if (tmdb.usesManualKey) manual.id else builtIn.id)
        }
        val scan = NativeButton(this).apply { text = "手机扫码填写" }
        val testApi = NativeButton(this).apply { text = "检测连接" }
        val density = resources.displayMetrics.density
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((24 * density).toInt(), 0, (24 * density).toInt(), 0)
            addView(android.widget.ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.tmdb_attribution)
                contentDescription = "The Movie Database"
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            }, (112 * density).toInt(), (24 * density).toInt())
            addView(modes, -1, -2)
            addView(source)
            addView(input)
            addView(scan)
            addView(testApi)
            addView(apiFeedback)
        }
        val dialog = android.app.AlertDialog.Builder(this, R.style.PrologueDialog)
            .setTitle("TMDB 服务")
            .setMessage("This product uses the TMDB API but is not endorsed or certified by TMDB.")
            .setView(android.widget.ScrollView(this).apply { addView(content) })
            .setPositiveButton("保存", null)
            .setNeutralButton("删除个人 Key", null)
            .setNegativeButton("返回", null)
            .create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.show()

        val scope = CoroutineScope(Dispatchers.Main)
        dialog.setOnDismissListener { scope.cancel() }
        var apiTesting: Job? = null
        var saving = false
        val clear = dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)
        val save = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        fun renderMode() {
            apiTesting?.cancel()
            val visibility = if (manual.isChecked) android.view.View.VISIBLE else android.view.View.GONE
            input.visibility = visibility
            scan.visibility = visibility
            clear.visibility = if (tmdb.customCredential != null) visibility else android.view.View.GONE
            source.text = when {
                manual.isChecked -> "使用个人 Key 或 Read Access Token 直连 TMDB"
                tmdb.customCredential != null -> "通过 PROLOGUE 获取影视信息，已保留个人 Key"
                else -> "通过 PROLOGUE 获取影视信息，无需填写 Key"
            }
            apiFeedback.text = if (manual.isChecked == tmdb.usesManualKey) tmdbApiStatus else "保存后生效"
        }

        fun checkApi(key: String?, prefix: String = "") {
            apiTesting?.cancel()
            val direct = manual.isChecked
            apiFeedback.text = prefix + "检测中…"
            apiTesting = scope.launch {
                val result = tmdb.testApiConnection(direct, key).substringAfter('：')
                apiFeedback.text = prefix + result
                if (direct == tmdb.usesManualKey && (!direct || key == tmdb.customCredential)) tmdbApiStatus = result
            }
        }

        fun persist(key: String?, direct: Boolean) {
            if (saving) return
            apiTesting?.cancel()
            saving = true
            dialog.setCancelable(false)
            listOf(builtIn, manual, input, scan, clear, save, testApi,
                dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)).forEach { it.isEnabled = false }
            apiFeedback.text = "正在保存…"
            scope.launch {
                val saved = withContext(Dispatchers.IO) { tmdb.configure(key, direct) }
                saving = false
                dialog.setCancelable(true)
                listOf(manual, input, scan, clear, save, testApi,
                    dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)).forEach { it.isEnabled = true }
                builtIn.isEnabled = tmdb.hasBuiltInCredential
                if (saved) {
                    tmdbApiStatus = "尚未检测"
                    dialog.dismiss()
                    android.widget.Toast.makeText(this@MainActivity, when {
                        !direct -> "已使用内置服务"
                        key == null -> "已删除个人 Key"
                        else -> "已使用个人 Key"
                    }, android.widget.Toast.LENGTH_SHORT).show()
                } else apiFeedback.text = "保存失败，请重试"
            }
        }

        fun submit(test: Boolean) {
            val key = if (manual.isChecked) input.text.toString().trim() else tmdb.customCredential
            if (manual.isChecked && !validTmdbCredential(key.orEmpty())) {
                apiTesting?.cancel()
                apiFeedback.text = if (key.isNullOrBlank()) "请输入个人 Key" else "请输入 32 位 API Key 或完整的 Read Access Token"
                input.requestFocus()
                return
            }
            if (test) checkApi(key) else persist(key, manual.isChecked)
        }
        save.setOnClickListener { submit(false) }
        clear.setOnClickListener {
            android.app.AlertDialog.Builder(this, R.style.PrologueDialog)
                .setTitle("删除个人 Key？")
                .setMessage(if (tmdb.hasBuiltInCredential) "删除后将使用内置服务" else "删除后需要重新配置 TMDB")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除") { _, _ -> persist(null, !tmdb.hasBuiltInCredential) }
                .show()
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
                hint.setPadding(0, (12 * density).toInt(), 0, (8 * density).toInt())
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
                    apiTesting?.cancel()
                    apiFeedback.text = "已填写，保存后生效"
                    save.requestFocus()
                }
            }
        }
        testApi.setOnClickListener { submit(true) }
        input.setText(tmdb.customCredential.orEmpty())
        input.setSelection(input.length())
        modes.setOnCheckedChangeListener { _, _ -> renderMode() }
        renderMode()
        (if (manual.isChecked) manual else builtIn).requestFocus()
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
        // The system starting window displays the brand while native initialization runs.
        // The actual Activity background stays neutral so it cannot bleed through other pages.
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
        suppressSpiderStartupBanner(window.decorView as android.view.ViewGroup)
        val operations = OperationsRepository(applicationContext, getString(R.string.operations_endpoint),
            getString(R.string.operations_fallback_endpoint), getString(R.string.operations_mirror_endpoint))
        val showOpening = savedInstanceState == null && !openingShownInProcess
        openingShownInProcess = true
        if (showOpening) {
            OpeningPresentationGate.begin(this)
            tvToast = null
        }
        // Start cache read immediately, while the system/Compose lightweight brand is visible.
        // Share this restoration with normal operations; no duplicate disk validation or network wait.
        val restoredOperations = startupScope.async {
            val result = operations.restore()
            if (BuildConfig.DEBUG) android.util.Log.i("PrologueStartup", "cache restored revision=${result?.revision} theme=${result?.themeArtwork != null} elapsed=${SystemClock.elapsedRealtime() - activityStartedAt}ms")
            result
        }
        val openingArtwork = if (showOpening) startupScope.async {
            val snapshot = operations.activeFromCache(restoredOperations.await())
            val images = try {
                snapshot?.themeArtwork?.takeIf { it.theme.openingEnabled }?.let { prepareThemeOpening(applicationContext, it, snapshot.bitmaps["logo"]) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            snapshot to images
        } else null
        adapter = SourceAdapter(applicationContext)
        playback = PlaybackController(this)
        tmdb = TmdbArtwork(applicationContext)
        dev.prologue.ui.ArtworkCache.configure(applicationContext)
        history = WatchHistory(applicationContext)
        val builtinDirectory = BuiltinSubscriptions(applicationContext)
        val managedSources = ManagedSources(applicationContext, getString(R.string.managed_source_directory))
        val customRefresh = CustomSourceRefresh(applicationContext)
        val homePreferences = getSharedPreferences("home", MODE_PRIVATE)
        if (BuildConfig.DEBUG) android.util.Log.i("PrologueStartup", "setup ${SystemClock.elapsedRealtime() - activityStartedAt}ms")
        setContent {
            var opening by remember { mutableStateOf(showOpening) }
            val openingProgress = remember { Animatable(if (showOpening) 0f else 1f) }
            var selectionReady by remember { mutableStateOf(!showOpening) }
            var shellMounted by remember { mutableStateOf(!showOpening) }
            var shellFrameReady by remember { mutableStateOf(!showOpening) }
            var selectedOpening by remember { mutableStateOf<OperationsSnapshot?>(null) }
            var openingImages by remember { mutableStateOf<Map<String, android.graphics.Bitmap>?>(null) }
            LaunchedEffect(Unit) {
                if (showOpening) {
                    // Give the lightweight cover one frame, then mount the shell while
                    // verified local artwork decodes off the UI thread.
                    androidx.compose.runtime.withFrameNanos { }
                    shellMounted = true
                    withTimeoutOrNull(1800) { openingArtwork?.await() }?.let { (snapshot, images) ->
                        selectedOpening = snapshot
                        openingImages = images
                    }
                    if (BuildConfig.DEBUG) android.util.Log.i("PrologueStartup",
                        "selected theme=${openingImages != null} revision=${selectedOpening?.revision}")
                    selectionReady = true
                }
            }
            LaunchedEffect(opening) {
                if (!opening) {
                    openingArtwork?.cancel()
                    selectedOpening = null
                    openingImages = null
                }
            }
            LaunchedEffect(shellMounted) {
                if (shellMounted && !shellFrameReady) {
                    androidx.compose.runtime.withFrameNanos { }
                    androidx.compose.runtime.withFrameNanos { }
                    shellFrameReady = true
                    if (BuildConfig.DEBUG) android.util.Log.i("PrologueStartup", "home first frame ${SystemClock.elapsedRealtime() - activityStartedAt}ms")
                }
            }
            // Keep the launch layer independent while the shell prepares behind its cover.
            Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (shellMounted) {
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
            LaunchedEffect(analytics.needsNotice, foreground, opening) {
                if (!analytics.needsNotice || !foreground || opening) return@LaunchedEffect
                showTvToast("使用情况统计默认开启，可在「关于 PROLOGUE · 隐私」关闭或删除数据。")
                analytics.acknowledgeNotice()
            }
            val activeOperations = rememberActiveOperations(operations, foreground, opening, restoredOperations)
            val permanentBackgrounds by operations.backgrounds.collectAsState()
            var backgroundChoice by remember {
                val legacyChoice = if (homePreferences.getBoolean("lock_home_background", false)) "black" else "auto"
                mutableStateOf(homePreferences.getString("background_choice", legacyChoice) ?: legacyChoice)
            }
            var regularBackground by remember {
                mutableStateOf(homePreferences.getString("background_regular", "auto") ?: "auto")
            }
            val holidayBackground = activeOperations?.takeIf {
                it.snapshot.background != null || it.campaign.homeBackground != null
            }
            val holidayChoice = holidayBackground?.let { "holiday:" + it.snapshot.revision }
            val backgroundOptions = listOf("auto" to "默认", "black" to "黑曜石") +
                permanentBackgrounds.map { "asset:" + it.digest to it.name } +
                listOfNotNull(holidayChoice?.let { it to holidayBackground.campaign.name })
            val selection = resolveBackgroundSelection(backgroundChoice, regularBackground, holidayChoice, permanentBackgrounds)
            val useHoliday = selection.useActivity
            val selectedBackground = selection.permanent
            val permanentArtwork by produceState<android.graphics.Bitmap?>(null, selectedBackground, useHoliday) {
                value = null
                if (!useHoliday && selectedBackground != null) value = operations.backgroundBitmap(selectedBackground)
            }
            val backgroundStyle = holidayBackground?.campaign?.homeBackground.takeIf { useHoliday }
            val homeBackground = dev.prologue.ui.homeBackground(backgroundStyle)
            val backgroundArtwork = if (useHoliday) holidayBackground?.snapshot?.background else permanentArtwork
            var heroCount by remember {
                mutableIntStateOf(homePreferences.getInt("hero_count", DefaultHeroCount)
                    .takeIf { it in HeroCounts } ?: DefaultHeroCount)
            }
            val textSizes = dev.prologue.ui.interfaceSizes
            var textSize by remember { mutableIntStateOf(dev.prologue.ui.interfaceSizeIndex(homePreferences)) }
            var sourceHome by remember(tmdb.credentialRevision) {
                val defaultSource = tmdb.customCredential.isNullOrBlank() && !tmdb.hasBuiltInCredential
                mutableStateOf(homePreferences.getBoolean("source_home", homePreferences.getBoolean("source_hero", defaultSource)))
            }
            val scope=rememberCoroutineScope()
            var followDirectory by remember { mutableStateOf(false) }
            var temporaryDemo by remember { mutableStateOf(false) }
            var sourcesInitialized by remember { mutableStateOf(false) }
            var managedState by remember { mutableStateOf(ManagedSources.State()) }
            var autoUpdateSources by remember { mutableStateOf(managedSources.enabled) }
            var syncingSources by remember { mutableStateOf(false) }
            val directoryRenewal = remember { DirectoryRenewal() }
            var directoryFeedback by remember { mutableStateOf<String?>(null) }
            var directoryError by remember { mutableStateOf<String?>(null) }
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
            var headerHasFocus by remember { mutableStateOf(false) }
            val tabFocus = remember { Page.controls.map { FocusRequester() } }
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
            var chooseEpisodeSession by remember { mutableIntStateOf(-1) }
            var historyDetail by remember { mutableStateOf<WatchRecord?>(null) }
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
            var playbackLogin by remember { mutableStateOf<(() -> Unit)?>(null) }
            var playFailure by remember { mutableStateOf<String?>(null) }
            var route by remember { mutableStateOf(0) }
            var busy by remember { mutableStateOf(false) }
            var active by remember { mutableStateOf<ExoPlayer?>(null) }
            var playerSubtitleInsets by remember { mutableStateOf(PlayerSubtitleInsets()) }
            var videoBounds by remember { mutableStateOf<Rect?>(null) }
            var hasFrame by remember { mutableStateOf(false) }
            var stalledPreview by remember { mutableStateOf(false) }
            var focusPreview by remember { mutableStateOf(true) }
            var fullscreenEpisodeKey by remember { mutableStateOf<String?>(null) }
            var resolvingSession by remember { mutableStateOf<Int?>(null) }
            var resolvingJob by remember { mutableStateOf<Job?>(null) }
            var stationJob by remember { mutableStateOf<Job?>(null) }
            var switchingStation by remember { mutableStateOf<String?>(null) }
            var failedStation by remember { mutableStateOf<String?>(null) }
            var detailSession by remember { mutableIntStateOf(0) }
            val detailReadingScroll = remember { mutableFloatStateOf(0f) }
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
            val episodeGrid = remember(detailSession, route) { LazyGridState() }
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
                stalledPreview = false
                playback.stop()
            }
            data class SearchHit(val site: Site, val snapshot: SourceSnapshot, val match: SourceMatch.Found)
            data class CachedMatch(val hits: List<SourceMatch.Found>)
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
            var featuredCandidates by remember { mutableStateOf<List<SeasonResource>>(emptyList()) }
            var featuredPicker by remember { mutableStateOf(false) }
            var restoreCandidateFocus by remember { mutableStateOf(false) }
            val candidateFocus = remember { FocusRequester() }
            var detailSites by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
            var seasonBrowser by remember { mutableStateOf(false) }
            var seasonAutoLoading by remember { mutableStateOf(false) }
            var targetSeason by remember { mutableStateOf<SeasonWork?>(null) }
            var seasonOrigin by remember { mutableStateOf<SeasonWork?>(null) }
            var seasonFailure by remember { mutableStateOf<String?>(null) }
            var restoreSeasonFocus by remember { mutableStateOf(false) }
            val seasonFocus = remember { FocusRequester() }
            val seasonList = remember(seasonOrigin, targetSeason) { LazyListState() }
            val seasonCache = remember(catalogConfigRevision, subscriptionRevision, sites) {
                android.util.LruCache<String, SeasonDiscovery>(4)
            }
            var activeDetailSite by remember { mutableStateOf<String?>(null) }
            var pendingDetail by remember { mutableStateOf<SourceDetailRequest?>(null) }
            var resourceSearch by remember { mutableStateOf(ResourceSearch.Idle) }
            var aggregating by remember { mutableStateOf(false) }
            var aggregationJob by remember { mutableStateOf<Job?>(null) }

            suspend fun <T> sourceIo(block: () -> T): T =
                sourceLock.withLock { runSourceRequest(block) }
            suspend fun homeDetail(id: String): FilmDetail = sourceIo {
                adapter.requireOfficialLease()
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
                seasonAutoLoading = false
                seasonBrowser = false
                targetSeason = null
                restoreSeasonFocus = true
            }
            LaunchedEffect(restoreSeasonFocus, seasonBrowser, navigation.page) {
                if (restoreSeasonFocus && !seasonBrowser) {
                    withFrameNanos { }
                    if (navigation.page == Page.Detail) seasonFocus.requestFocus()
                    restoreSeasonFocus = false
                }
            }

            fun closeFeaturedPicker() {
                featuredPicker = false
                restoreCandidateFocus = true
            }
            LaunchedEffect(restoreCandidateFocus, featuredPicker) {
                if (restoreCandidateFocus && !featuredPicker) {
                    withFrameNanos { }
                    if (navigation.page == Page.Detail) runCatching { candidateFocus.requestFocus() }
                    restoreCandidateFocus = false
                }
            }

            fun closeDetail() = beforeLeavingPlayback {
                pendingDetail = null
                featuredPicker = false
                featuredCandidates = emptyList()
                seasonAutoLoading = false
                seasonBrowser = false
                restoreSeasonFocus = false
                targetSeason = null
                seasonOrigin = null
                seasonFailure = null
                heroReturning = heroFlight != null
                fullscreenEpisodeKey = null
                stationJob?.cancel()
                switchingStation = null
                failedStation = null
                playbackLogin = null
                detailSession++
                aggregationJob?.cancel()
                resourceSearch = ResourceSearch.Idle
                detailWork = null
                historyDetail = null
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
                    // Returning from Home content is navigation, not app exit, even while
                    // recommendation data is loading. Explicit detail lookup can still cancel.
                    navigation.page == Page.Home && !headerHasFocus && lookupJob?.isActive != true -> {
                        lastHomeBack = null
                        navigation.focusNavigation()
                        runCatching { homeTabFocus.requestFocus() }
                    }
                    taskLabel != null -> showTvToast(taskLabel.orEmpty())
                    navigation.page == Page.Detail && featuredPicker -> closeFeaturedPicker()
                    navigation.page == Page.Detail && seasonBrowser && !seasonAutoLoading -> if (!busy || resolvingSession != null) {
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
                    navigation.page == Page.Search || navigation.page == Page.Settings -> navigation.closeTool()
                    navigation.page in Page.tabs && !headerHasFocus -> navigation.focusNavigation()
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
                            // Loading a shelf must not replace a manual choice.
                            runCatching { if (!temporaryDemo) history.rememberSource(snapshot, makeCurrent = false) }.isSuccess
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
            var lastCatalogFailure by remember(catalogState) { mutableLongStateOf(0L) }
            val catalogSnapshot = remember(sites, catalogSite, catalogConfigRevision, subscriptionRevision) { catalogSite?.let { adapter.snapshot(it.index) } }
            val catalogDir = remember { java.io.File(cacheDir, "catalog-pages") }
            val catalogDisk = remember(catalogSnapshot) {
                catalogSnapshot?.let { dev.prologue.ui.CatalogDisk(catalogDir, it) }
            }
            val catalogReady = catalogSnapshot != null && selectedSource == catalogSnapshot.id
            val sourcesSettingsVisible = navigation.page == Page.Settings && settingsSection == SettingsSection.Sources
            val catalogRequestActive = foreground && !navigation.inPlaybackSession && !busy
            LaunchedEffect(navigation.page, foreground, catalogState, sourcesSettingsVisible) {
                if (catalogVisible) {
                    catalogState.categoryError = false
                    catalogState.pageError = false
                    if (catalogConnectFailed && SystemClock.elapsedRealtime() - lastCatalogFailure > 5000L) catalogRetry++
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
                        val manual = !temporaryDemo &&
                            (snapshot.id != BUILT_IN_CONFIG_ID || homePreferences.getBoolean("demo_selected", false))
                        val saved = !manual || withContext(Dispatchers.IO) {
                            runCatching { history.rememberSource(snapshot) }.isSuccess
                        }
                        if (saved && manual) followDirectory = false
                        catalogSelectionToSave = null
                        if (!saved) showTvToast("已连接，但无法保存默认站点")
                    }
                } catch (_: TimeoutCancellationException) {
                    catalogConnectFailed = true
                    lastCatalogFailure = SystemClock.elapsedRealtime()
                    android.util.Log.w("PrologueCatalog", "connect timed out site=${snapshot.index}")
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    catalogConnectFailed = true
                    lastCatalogFailure = SystemClock.elapsedRealtime()
                    android.util.Log.w("PrologueCatalog", "connect failed: ${error.javaClass.simpleName}")
                }
            }
            CatalogRequests(
                state = catalogState,
                disk = catalogDisk,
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

            var pluginPreparation by remember { mutableStateOf<Job?>(null) }
            suspend fun activateConfiguration(snapshot: SourceSnapshot, persist: Boolean, resetPlayback: Boolean = true) {
                if (resetPlayback) stop()
                sourceIo {
                    adapter.load(snapshot, snapshot.id.takeIf {
                        it == BUILT_IN_CONFIG_ID || it.startsWith(ManagedSources.PREFIX)
                    })
                    if (persist) history.rememberSource(snapshot)
                }
                temporaryDemo = snapshot.id == BUILT_IN_CONFIG_ID && !persist && !homePreferences.getBoolean("demo_selected", false)
                if (persist) followDirectory = false
                if (persist) homePreferences.edit().putBoolean("demo_selected", snapshot.id == BUILT_IN_CONFIG_ID).apply()
                subscriptionUrl = adapter.subscriptionUrl
                pluginPreparation?.cancel()
                pluginPreparation = if (presetOf(snapshot.subscription) == null) null else scope.launch {
                    try {
                        runSourceRequest {
                            val loader = SourceAdapter(applicationContext)
                            try {
                                loader.load(snapshot)
                                loader.warmResumePlugin(snapshot)
                                loader.prepareSharedPlugin()
                            } finally { loader.close() }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (BuildConfig.DEBUG) android.util.Log.w("PrologueBridge", "Shared plugin: ${e.javaClass.simpleName}")
                    }
                }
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
                        // Backfill the outgoing source's last station for installations upgraded
                        // from a version that only stored one global current source.
                        history.currentSource?.let(history::source)?.let { history.rememberSource(it) }
                        history.rememberSource(selected.first)
                        adapter.also { adapter = candidate }
                    }
                    adopted = true
                    followDirectory = false
                    temporaryDemo = false
                    homePreferences.edit().putBoolean("demo_selected", builtIn).apply()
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
            suspend fun invalidateRevokedOfficialSources() {
                val session = detailSites.firstOrNull { it.snapshot.id == sessionSource }?.snapshot
                val browsingRevoked = adapter.officialSourceRevoked()
                val playbackRevoked = session?.let {
                    OfficialSourceLease.revoked(it.subscription, it.origin, it.id)
                } == true ||
                    sessionAdapter?.officialSourceRevoked() == true ||
                    detailAdapters[sessionSource]?.officialSourceRevoked() == true ||
                    (navigation.inPlaybackSession && browsingRevoked && sessionSource == selectedSource)
                if (!playbackRevoked && !browsingRevoked) return
                if (navigation.inPlaybackSession && playbackRevoked) {
                    resolvingJob?.cancel()
                    stationJob?.cancel()
                    aggregationJob?.cancel()
                    stop()
                    closeSessionSource()
                    playbackLogin = null
                    detailSession++
                    detail = null
                    sessionSource = null
                    navigation.select(Page.Home)
                    resourceSearch = ResourceSearch.Idle
                }
                if (browsingRevoked) {
                    if (navigation.inPlaybackSession && !playbackRevoked) return
                    val replacement = presetOf(adapter.subscriptionUrl)
                    cancelSourceTask(sourceTask)
                    pluginPreparation?.cancel()
                    lookupJob?.cancel()
                    recentDetails.evictAll()
                    sourceDialog?.dismiss()
                    closeSources(listOf(adapter))
                    adapter = SourceAdapter(applicationContext)
                    activateConfiguration(builtInConfiguration(), persist = false, resetPlayback = false)
                    temporaryDemo = true
                    followDirectory = true
                    showTvToast(if (replacement == null) "内置源已停用" else "内置源地址已更新")
                }
            }

            suspend fun refreshSourceDirectory(manual: Boolean, showResult: Boolean = false) {
                if (!managedSources.configured) {
                    directoryError = "此版本尚未配置内置源目录"
                    if (manual) directoryFeedback = directoryError
                    if (showResult) showTvToast("此版本尚未配置内置源目录")
                    return
                }
                syncingSources = true
                if (manual) directoryFeedback = "正在检查目录…"
                try {
                    managedSources.sync()
                    directoryError = null
                    if (manual) directoryFeedback = "内置源已更新"
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    directoryError = when (error) {
                        is java.net.UnknownHostException -> "无法解析内置源地址，请检查网络"
                        is javax.net.ssl.SSLException -> "安全连接失败，请检查系统时间"
                        is java.io.InterruptedIOException -> "连接内置源超时，请重试"
                        is java.io.IOException -> if (error.message?.startsWith("目录 HTTP") == true) "内置源服务暂不可用" else "内置源连接失败，请检查网络"
                        else -> if (error.message?.startsWith("目录 HTTP") == true)
                            "内置源服务暂不可用" else "内置源目录校验失败"
                    }
                    if (manual) directoryFeedback = directoryError
                    android.util.Log.w("PrologueManagedSources", "sync failed: ${error.javaClass.simpleName}")
                } finally {
                    managedState = managedSources.read()
                    syncingSources = false
                    if (showResult) directoryFeedback?.let { showTvToast(it) }
                }
                invalidateRevokedOfficialSources()
            }

            suspend fun checkSourceDirectory(showResult: Boolean = false) {
                directoryRenewal.check(manual = true) {
                    refreshSourceDirectory(manual = true, showResult = showResult)
                }
            }

            // The startup path only reads local files. A valid lease may survive a process
            // restart, never a reboot. The demo is transient unless explicitly selected.
            LaunchedEffect(Unit) {
                managedState = managedSources.restore()
                val (custom, previous) = withContext(Dispatchers.IO) {
                    // Debug-only cached test configuration; never changes the selected source.
                    PrivateQaSource.seed(applicationContext, history, homePreferences)
                    val saved = history.currentSource?.let(history::source)
                    val activeConfig = saved?.takeUnless {
                        it.id == BUILT_IN_CONFIG_ID && !homePreferences.getBoolean("demo_selected", false)
                    }
                    if (activeConfig != null && !OfficialSourceLease.isOfficial(activeConfig.subscription, activeConfig.id) &&
                        activeConfig.id != BUILT_IN_CONFIG_ID) history.saveCustomConfiguration(activeConfig)
                    history.customConfigurations().filterNot { OfficialSourceLease.isOfficial(it.subscription, it.id) } to activeConfig
                }
                customConfigurations = custom
                val initial = withContext(Dispatchers.IO) {
                    if (previous != null && OfficialSourceLease.permits(previous)) builtinDirectory.restore(previous)
                    else {
                        val preferred = previous?.let { presetOf(it.subscription) ?: legacyReplacement(it) }
                        val ordered = (listOfNotNull(preferred) + managedState.entries).distinctBy { it.tag }
                        ordered.firstNotNullOfOrNull { preset ->
                            builtinDirectory.cached(preset)?.let { cached ->
                                if (preset == preferred && previous != null) migrateStation(previous, cached) else cached
                            }
                        }
                    }
                }
                if (!busy && sites.isEmpty()) {
                    runTask {
                        activateConfiguration(initial ?: builtInConfiguration(),
                            persist = previous != null && initial != null && previous != initial && previous.id == initial.id, resetPlayback = false)
                        temporaryDemo = initial == null
                        followDirectory = initial == null || previous == null || !OfficialSourceLease.permits(previous)
                    }?.join()
                }
                sourcesInitialized = true
            }

            // Retry a cold miss independently of directory renewal. A later user selection
            // or a changed directory must win over any network result already in flight.
            LaunchedEffect(sourcesInitialized, followDirectory, managedState, foreground, navigation.inPlaybackSession) {
                if (!sourcesInitialized || !foreground || navigation.inPlaybackSession ||
                    !followDirectory || managedState.entries.isEmpty()) return@LaunchedEffect
                val version = catalogConfigRevision
                val old = withContext(Dispatchers.IO) { history.currentSource?.let(history::source) }
                val preferred = old?.let { presetOf(it.subscription) ?: legacyReplacement(it) }
                val ordered = (listOfNotNull(preferred) + managedState.entries).distinctBy { it.tag }
                if (!temporaryDemo && subscriptionUrl == ordered.first().tag) return@LaunchedEffect
                while (followDirectory && version == catalogConfigRevision) {
                    var candidate: SourceSnapshot? = null
                    for (target in ordered) {
                        if (!followDirectory || version != catalogConfigRevision || navigation.inPlaybackSession) return@LaunchedEffect
                        if (presetOf(target.tag) != target) continue
                        val fresh = try {
                            withContext(Dispatchers.IO) {
                                if (target == preferred && old != null && OfficialSourceLease.permits(old) &&
                                    OfficialSourceLease.isOfficial(old.subscription, old.id)) builtinDirectory.restore(old)
                                else builtinDirectory.cached(target)
                            } ?: builtinDirectory.read(target)
                        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        if (fresh != null && OfficialSourceLease.permits(fresh)) {
                            candidate = if (target == preferred && old != null) migrateStation(old, fresh) else fresh
                            break
                        }
                    }
                    if (candidate != null && !busy && !navigation.inPlaybackSession && followDirectory &&
                        version == catalogConfigRevision && OfficialSourceLease.permits(candidate)) {
                        val chosen = candidate
                        if (temporaryDemo || subscriptionUrl != chosen.subscription) {
                            runTask {
                                if (!followDirectory || version != catalogConfigRevision || !OfficialSourceLease.permits(chosen)) return@runTask
                                activateConfiguration(chosen, persist = false, resetPlayback = false)
                                if (chosen.subscription == preferred?.tag) followDirectory = false
                            }
                        }
                        break
                    }
                    delay(if (candidate == null) 15_000L else 750L)
                }
            }
            LaunchedEffect(opening, foreground, autoUpdateSources, subscriptionUrl) {
                if (opening || !foreground || !autoUpdateSources) return@LaunchedEffect
                val preset = presetOf(subscriptionUrl) ?: return@LaunchedEffect
                delay(5_000)
                while (true) {
                    builtinDirectory.read(preset)
                    delay(SOURCE_WEEK_MS)
                }
            }
            LaunchedEffect(sourcesInitialized, foreground) {
                if (!sourcesInitialized || !foreground) return@LaunchedEffect
                directoryRenewal.foreground(failed = { directoryError != null }) {
                    refreshSourceDirectory(manual = false)
                }
            }
            // Expiry updates the picker and blocks new requests at the source boundary.
            // Only a verified directory change replaces the active selection.
            LaunchedEffect(foreground) {
                if (!foreground) return@LaunchedEffect
                while (true) {
                    delay(1_000)
                    val state = managedSources.read()
                    if (state != managedState) managedState = state
                    invalidateRevokedOfficialSources()
                }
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

            suspend fun checkCustomRefresh(manual: Boolean, showResult: Boolean = false) {
                if (subscriptionBusy || subscriptionUrl.isBlank()) return
                val preset = presetOf(subscriptionUrl)
                if (OfficialSourceLease.isOfficial(subscriptionUrl) && preset == null) {
                    checkSourceDirectory(showResult = true)
                    return
                }
                if (preset != null) {
                    if (!manual && !autoUpdateSources) return
                    subscriptionBusy = true
                    try {
                        val fresh = builtinDirectory.read(preset, force = manual)
                        if (manual) {
                            val current = sourceLock.withLock {
                                selectedSite?.index?.takeIf { it in adapter.sites.indices }?.let { adapter.snapshot(it) }
                            }
                            showTvToast(when {
                                fresh == null -> "检查失败，已保留原配置"
                                current == null || current.subscription != preset.tag -> "已检查${preset.name}"
                                fresh.config == current.config && fresh.origin == current.origin -> "当前源已是最新"
                                autoUpdateSources && restorePreset(current, fresh) != current -> "源已更新，下次启动时生效"
                                else -> "发现新配置，请在内置源中重新选择站点"
                            })
                        }
                    } finally { subscriptionBusy = false }
                    return
                }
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
                    val plan = customRefresh.check(snapshot, manual)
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
                if (opening || !foreground || !autoUpdateSources || subscriptionUrl.isBlank() || OfficialSourceLease.isOfficial(subscriptionUrl)) return@LaunchedEffect
                delay(1_750)
                while (true) {
                    checkCustomRefresh(manual = false)
                    delay(SOURCE_WEEK_MS)
                }
            }
            val catalogFailure = catalogConnectFailed || catalogState.categoryError || catalogState.pageError
            LaunchedEffect(active, hasFrame, foreground) {
                if (active == null || !hasFrame || !foreground) return@LaunchedEffect
                while (true) {
                    delay(if (captureAttempts == 0) 1_750 else 2_500)
                    checkpoint(capture = true, periodic = true)
                }
            }

            suspend fun resourceAdapter(snapshot: SourceSnapshot): SourceAdapter = sourceLock.withLock {
                detailAdapters[snapshot.id]?.let { return@withLock it }
                if (snapshot.id == selectedSource) return@withLock adapter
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

            // Explicit selections never enter the bounded preview fallback loop.
            var previewSession by remember { mutableIntStateOf(-1) }
            val hlsLines = remember { android.util.LruCache<Pair<String, String>, Boolean>(64) }
            val linePolicy = remember { dev.prologue.playback.LinePolicy() }
            fun preferredLine(data: FilmDetail): Int =
                preferredPlaybackLine(data.lines, sessionSource.orEmpty(), linePolicy)

            data class AddressKey(val session: Int, val source: String?, val flag: String, val episode: String)
            data class Prepared(val key: AddressKey, val created: Long, val request: Deferred<PlaybackAddress?>)
            var prepared by remember { mutableStateOf<Prepared?>(null) }
            fun discardPrepared() {
                prepared?.request?.cancel()
                prepared = null
            }
            suspend fun resolve(instance: SourceAdapter, key: AddressKey) = sourceIo {
                instance.resolvePlayback(instance.play(key.flag, key.episode))
            }
            // Auto-preview resolves immediately. Otherwise prepare only the visible, non-cloud episode.
            LaunchedEffect(detailSession, route, episodeIndex, navigation.page, foreground, leavingPlayback,
                active, busy, switchingStation, playFailure, detail) {
                val visible = detail?.lines?.getOrNull(route)
                val pending = prepared?.key
                if (busy && navigation.inPlaybackSession && foreground && !leavingPlayback &&
                    pending != null && pending.session == detailSession && switchingStation == null &&
                    pending.source == sessionSource && pending.flag == visible?.flag &&
                    pending.episode == visible.episodes.getOrNull(episodeIndex)?.id) return@LaunchedEffect
                discardPrepared()
                if (!foreground || leavingPlayback || navigation.page != Page.Detail || active != null ||
                    busy || switchingStation != null || playFailure != null || resolvingSession != null) return@LaunchedEffect
                val line = detail?.lines?.getOrNull(route) ?: return@LaunchedEffect
                val episode = line.episodes.getOrNull(episodeIndex) ?: return@LaunchedEffect
                if (isCloudLine(line.flag)) return@LaunchedEffect
                val key = AddressKey(detailSession, sessionSource, line.flag, episode.id)
                val snapshot = detailSites.firstOrNull { it.snapshot.id == sessionSource }?.snapshot
                delay(300)
                if (busy || active != null || !foreground || navigation.page != Page.Detail) return@LaunchedEffect
                val job = scope.async {
                    try {
                        withTimeoutOrNull(6500L) {
                            val instance = snapshot?.let { resourceAdapter(it) } ?: sessionAdapter ?: adapter
                            resolve(instance, key)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                }
                prepared = Prepared(key, SystemClock.elapsedRealtime(), job)
                delay(30_000)
                if (prepared?.request === job) discardPrepared()
            }
            val previewAttempts = remember { mutableSetOf<Triple<String, String, String>>() }
            fun cloudFailure(): String = "网盘线路暂不可用，请重试或切换线路"
            val playbackAttempt = remember { java.util.concurrent.atomic.AtomicLong() }

            // Preserve the requested offset if a replacement fails before its first frame.
            var pendingOffset by remember { mutableLongStateOf(0L) }
            var offsetSession by remember { mutableIntStateOf(-1) }
            suspend fun startPlayback(
                lineIndex: Int, nextEpisode: Int, position: Long? = null, automaticPreview: Boolean = false, recovering: Boolean = false, afterLogin: Boolean = false,
            ) {
                val line = detail?.lines?.getOrNull(lineIndex) ?: return
                val episode = line.episodes.getOrNull(nextEpisode) ?: return
                val started = SystemClock.elapsedRealtime()
                val session = detailSession
                previewSession = if (automaticPreview && (detailWork?.id?.kind == "tv" || (detailWork?.id?.kind == "movie" && line.episodes.size == 1))) session else -1
                if (previewSession == session) previewAttempts.add(Triple(sessionSource.orEmpty(), line.flag, episode.id))
                val costKey = sessionSource.orEmpty() to line.flag
                val key = AddressKey(session, sessionSource, line.flag, episode.id)
                chooseEpisodeSession = -1
                playbackLogin = null
                val requestId = playbackAttempt.incrementAndGet()
                val filmId = sessionFilm?.id
                val seasonKey = sessionTmdbKey
                val seasonNumber = targetSeason?.number
                val warm = prepared?.takeIf { !recovering && it.key == key &&
                    SystemClock.elapsedRealtime() - it.created < 30_000L }
                if (warm != null) prepared = null else discardPrepared()
                val analyticsOwner = usageAnalytics.activeSession()
                val playbackMode = when {
                    automaticPreview -> PlaybackMode.Preview
                    position != null -> PlaybackMode.Resume
                    else -> PlaybackMode.Formal
                }
                offsetSession = session
                pendingOffset = position ?: 0L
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
                        linePolicy.record(costKey, null)
                        outcome(UsageAction.ResolveTimeout, PlaybackResult.ResolveTimeout)
                        cancelSourceTask(attempt)
                        resolvingJob = null
                        resolvingSession = null
                        playFailure = if (isCloudLine(line.flag)) cloudFailure() else "播放地址解析超时，请换线路或站点"
                        android.util.Log.w("PrologueSourceMatch", "playback address timed out")
                    }
                }
                try {
                    val sourceAdapter = snapshot?.let { resourceAdapter(it) } ?: sessionAdapter ?: adapter
                    if (snapshot != null && snapshot.id != selectedSource) withContext(Dispatchers.IO) {
                        history.rememberSource(snapshot, makeCurrent = false)
                    }
                    if (!navigation.inPlaybackSession || detailSession != session || leavingPlayback) return
                    fun stillSelected(): Boolean {
                        val selected = detail?.lines?.getOrNull(route) ?: return false
                        return foreground && !leavingPlayback && navigation.inPlaybackSession &&
                            playbackAttempt.get() == requestId && detailSession == session &&
                            sessionSource == key.source && sessionFilm?.id == filmId &&
                            sessionTmdbKey == seasonKey && targetSeason?.number == seasonNumber &&
                            route == lineIndex && selected.flag == key.flag && selected.sourceFilmId == line.sourceFilmId &&
                            episodeIndex == nextEpisode && selected.episodes.getOrNull(nextEpisode) == episode
                    }
                    suspend fun presentLoginIfSignedOut(account: CloudAccount): Boolean {
                        if (afterLogin || !stillSelected()) return false
                        val url = runCatching { sourceAdapter.configurationUrl() }.getOrNull() ?: return false
                        val state = withTimeoutOrNull(2500L) { spiderConfigurationJson(url, "status") } ?: return false
                        if (!shouldPresentPlaybackLogin(state.opt(account.loggedIn) == false,
                                state.has(account.status), state.optInt("code", -1) == 0, stillSelected())) return false
                        // The selected line is a known cloud provider and its own
                        // configuration endpoint confirmed signed-out status. Don't
                        // wait for plugin.playerContent to spell out a login error.
                        deadline.cancel()
                        previewSession = -1
                        playbackLogin = {
                            if (stillSelected() && runCatching { sourceAdapter.requireOfficialLease() }.isSuccess) {
                                showSpiderLogin(url, account.provider, account.name, playbackAccount = account) {
                                    if (stillSelected()) runTask {
                                        if (stillSelected()) {
                                            sourceAdapter.requireOfficialLease()
                                            startPlayback(lineIndex, nextEpisode, position, afterLogin = true)
                                        }
                                    }
                                }
                            } else {
                                playbackLogin = null
                                showTvToast("线路状态已改变，请重新选择")
                            }
                        }
                        android.util.Log.i("PrologueCloudLogin", "showing login for ${account.provider}; automatic=$automaticPreview")
                        playbackLogin?.invoke()
                        return true
                    }
                    val address = try {
                        sourceAdapter.requireOfficialLease()
                        val selectedAccount = cloudAccount(line.flag, line.label)
                        if (selectedAccount != null && presentLoginIfSignedOut(selectedAccount)) {
                            throw SourceLoginRequired(selectedAccount)
                        }
                        if (!stillSelected()) return
                        (warm?.request?.await() ?: resolve(sourceAdapter, key)).also { sourceAdapter.requireOfficialLease() }
                    } catch (required: SourceLoginRequired) {
                        deadline.cancel()
                        if (playbackLogin == null) required.account?.let { presentLoginIfSignedOut(it) }
                        throw required
                    }
                    deadline.cancel()
                    usageAnalytics.addressResolved(SystemClock.elapsedRealtime() - started)
                    if (!navigation.inPlaybackSession || detailSession != session || leavingPlayback) return
                    active = playback.open(
                        address,
                        preferHls = hlsLines.get(costKey) == true || line.flag.startsWith("线路4K-"),
                        position = position ?: playingRecord?.let(history::episodeProgress)?.position ?: 0,
                        onSubtitleNotice = ::showTvToast,
                        onQuality = { played, buffered, count ->
                            linePolicy.quality(costKey, played, buffered, count)
                            if (analyticsOwner != null) usageAnalytics.playbackQuality(played, buffered, count, analyticsOwner)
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
                            if (playbackAttempt.get() != requestId || detailSession != session) return@open
                            if (previewSession == session) previewSession = -1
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
                            val format = playback.player?.videoFormat
                            hlsLines.put(costKey, playback.manifestReceived)
                            linePolicy.record(costKey, total, format?.width ?: 0)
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
                            if (playbackAttempt.get() != requestId || detailSession != session || !navigation.inPlaybackSession || leavingPlayback) return@open
                            linePolicy.record(costKey, null)
                            val resumeAt = active?.currentPosition?.coerceAtLeast(0L)
                            if (rendered && resumeAt != null) pendingOffset = resumeAt
                            val refresh = !recovering && rendered && foreground && resumeAt != null &&
                                (result == PlaybackResult.Network || code == 3002 || code == 3003)
                            outcome(UsageAction.PlayerError, result)
                            stop()
                            if (refresh && !busy && runTask("正在重新连接播放线路") {
                                    if (detailSession == session && navigation.inPlaybackSession && !leavingPlayback &&
                                        route == lineIndex && episodeIndex == nextEpisode && foreground) {
                                        startPlayback(lineIndex, nextEpisode, resumeAt, recovering = true)
                                    }
                                } != null) return@open
                            android.util.Log.w("PrologueSourceMatch", "player load failed code=${error.errorCodeName}")
                            playFailure = if (isCloudLine(line.flag)) cloudFailure()
                            else when (result) {
                                PlaybackResult.Network -> when (val http = (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode) {
                                    404, 410 -> "线路资源不存在（$http），请切换线路或站点"
                                    429 -> "视频服务请求过于频繁，请稍后再试"
                                    401, 403, 413 -> "视频服务拒绝了请求（$http），请切换线路或站点"
                                    else -> "视频连接失败，请切换线路或站点"
                                }
                                PlaybackResult.Decoder -> "电视无法解码此视频，请切换线路"
                                else -> "视频加载失败，请切换线路或站点"
                            }
                        },
                    )
                } catch (error: Exception) {
                    if (error is CancellationException) {
                        outcome(UsageAction.Cancel, PlaybackResult.Cancelled)
                        throw error
                    }
                    if (error !is SourceLoginRequired) linePolicy.record(costKey, null)
                    outcome(UsageAction.ResolveFailed, PlaybackResult.ResolveFailed)
                    if (BuildConfig.DEBUG) android.util.Log.w("PrologueSourceMatch",
                        "playback handoff failed line=${line.flag} error=${error.javaClass.simpleName}")
                    if (navigation.inPlaybackSession && detailSession == session && !leavingPlayback) playFailure = when {
                        error is SourceLoginRequired && playbackLogin != null -> "请登录${error.account?.name.orEmpty()}后播放"
                        error is SourceLoginRequired -> "暂时无法验证账号，请重试或切换线路"
                        isCloudLine(line.flag) -> cloudFailure()
                        error.message == "该播放页需要其他解析方式" -> "暂不支持此线路的解析方式，请换线路或站点"
                        else -> "未获取到播放地址，请换线路或站点"
                    }
                } finally {
                    if (!recordedOutcome && (leavingPlayback || detailSession != session || !navigation.inPlaybackSession)) {
                        outcome(UsageAction.Cancel, PlaybackResult.Cancelled)
                    }
                    warm?.request?.cancel()
                    deadline.cancel()
                    if (resolvingJob === attempt) {
                        resolvingJob = null
                        resolvingSession = null
                    }
                }
            }

            suspend fun selectPlayback(lineIndex: Int, requestedEpisode: Int) {
                val data = detail ?: return
                val previous = data.lines.getOrNull(route) ?: return
                val target = data.lines.getOrNull(lineIndex) ?: return
                val switching = lineIndex != route
                val episode = if (!switching) requestedEpisode else {
                    val owner = previous.sourceFilmId ?: sessionFilm?.id
                    val sameFilm = owner != null && owner == (target.sourceFilmId ?: sessionFilm?.id)
                    val mapped = if (!sameFilm) null else dev.prologue.playback.equivalentEpisode(
                        previous.episodes.map { it.title }, target.episodes.map { it.title }, episodeIndex,
                        (detailWork?.id?.kind ?: sourceKind(data.category)) == "movie",
                    )
                    if (mapped == null) {
                        showTvToast("无法确认对应剧集，请手动选集")
                        if (navigation.page == Page.Detail) {
                            stop()
                            previewSession = -1
                            offsetSession = -1
                            route = lineIndex
                            episodeIndex = 0
                            playFailure = null
                        }
                        return
                    }
                    mapped
                }
                val offset = if (!switching && episode != episodeIndex) null else {
                    val live = active?.currentPosition?.takeIf { rendered && it >= 0L }
                    live ?: pendingOffset.takeIf { offsetSession == detailSession && it > 0 }
                }
                if (BuildConfig.DEBUG && switching) android.util.Log.i("PrologueTiming",
                    "switch_episode=$episodeIndex->$episode resume_ms=$offset")
                startPlayback(lineIndex, episode, offset)
            }

            suspend fun showFilm(
                film: Film, data: FilmDetail, source: String?, focus: Int, playNow: Boolean,
                saved: WatchRecord? = null,
                tmdbOrigin: Boolean = false,
                autoStart: Boolean = playback.preferences.autoPreview,
                onDetailOpened: () -> Unit = {},
            ) {
                val selection = saved?.resumeSelection(data)
                val savedLine = selection?.first ?: -1
                val savedEpisode = selection?.second
                historyDetail = saved
                sessionFilm = film
                sessionSource = source
                sessionTmdbKey = saved?.tmdbKey ?: detailWork?.id?.takeIf { tmdbOrigin }
                    ?.let { "${it.kind}:${it.id}" }.orEmpty()
                detail = data
                detailPresentedAt = SystemClock.elapsedRealtime()
                playbackLogin = null
                detailSession++
                videoBounds = null
                focusPreview = true
                playFailure = null
                route = 0
                episodeIndex = 0
                status = film.title
                filmTitle = film.title
                if (!tmdbOrigin) detailWork = saved?.historyWork()
                sourceMetadata = if (tmdbOrigin || detailWork != null || data.sourceId.isNotBlank() && data.sourceId != film.id) null
                else SourceMetadataTarget(
                    source, film.id, BackdropQuery(
                        film.title, data.year.ifBlank { film.year },
                        data.category.ifBlank { film.category }.let { category ->
                            if (sourceKind(category) == null && data.lines.any { it.episodes.size > 1 } &&
                                (category.contains("动漫") || category.contains("动画"))) "tv" else category
                        }, data.genre.ifBlank { film.genre },
                    ),
                )
                if (navigation.page != Page.Detail) navigation.openDetail(focus)
                if (playNow) navigation.openPlayer(direct = true)
                onDetailOpened()
                if (saved != null && selection == null) {
                    chooseEpisodeSession = detailSession
                    route = data.lines.indexOfFirst { it.flag == saved.line && it.episodes.isNotEmpty() }
                        .takeIf { it >= 0 } ?: data.lines.indexOfFirst { it.episodes.isNotEmpty() }.coerceAtLeast(0)
                    playFailure = "原线路或剧集不可用，请手动选择资源"
                    return
                }
                val defaultLine = if (savedLine >= 0) savedLine else preferredLine(data)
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

            var focusedResumeSource by remember { mutableStateOf<String?>(null) }
            // Before the first interaction, only prepare the most recently watched title.
            // Hovering another card supersedes this hint and never starts a station search.
            val lastResumeSource = history.continueRecords.firstOrNull()?.source
            val warmSource = focusedResumeSource ?: lastResumeSource
            LaunchedEffect(warmSource, foreground, navigation.page, subscriptionUrl, catalogConfigRevision) {
                val id = warmSource ?: return@LaunchedEffect
                if (!foreground || navigation.page != Page.Home || id == selectedSource) return@LaunchedEffect
                delay(if (focusedResumeSource == null) 900L else 350L)
                if (busy) return@LaunchedEffect
                try {
                    withContext(Dispatchers.IO) {
                        val snapshot = history.source(id) ?: return@withContext
                        val warmer = SourceAdapter(applicationContext)
                        try {
                            runSourceRequest { warmer.warmResumePlugin(snapshot) }
                        } finally {
                            warmer.close()
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    android.util.Log.i("PrologueTiming", "resume_warm_skipped=${error.javaClass.simpleName}")
                } catch (_: LinkageError) {
                    android.util.Log.i("PrologueTiming", "resume_warm_skipped=linkage")
                }
            }
            suspend fun resumeFilm(record: WatchRecord) {
                val film = Film(record.filmId, record.title, "", "", "", record.year, record.genre, record.category)
                val loaded = try {
                    withTimeoutOrNull(12_000L) {
                        if (record.source == selectedSource) {
                            sourceIo { adapter.filmDetail(record.filmId) }
                        } else {
                            // Own this adapter until it is safe to hand it to the playback session.
                            val source = SourceAdapter(applicationContext)
                            try {
                                runSourceRequest {
                                    val snapshot = checkNotNull(history.source(record.source))
                                    source.load(snapshot)
                                    source.select(snapshot.index)
                                    source.filmDetail(record.filmId)
                                }.also { sessionAdapter = source }
                            } finally {
                                if (sessionAdapter !== source) closeSources(listOf(source))
                            }
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
                currentCoroutineContext().ensureActive()
                val data = loaded?.takeIf { it.sourceId.isBlank() || it.sourceId == record.filmId }
                    ?: FilmDetail(emptyList(), "", "", record.year, record.genre, "", record.category)
                resumeKey = record.groupKey
                previewSession = -1
                detailSites = emptyList()
                activeDetailSite = null
                showFilm(film, data, record.source, HOME_HISTORY_FOCUS, playNow = false, saved = record)
            }

            val stationMatchSlots = remember { Semaphore(3) }
            val matchCache = remember { android.util.LruCache<Pair<String, TmdbId>, CachedMatch>(128) }
            val candidateSearch = remember(catalogConfigRevision, subscriptionRevision) { StationCandidateSearch() }

            fun lookupSites(catalogue: SourceAdapter) = catalogue.searchableSites()
                .map { it to catalogue.snapshot(it.index) }.distinctBy { it.second.id }

            // Every probe owns its adapter. A timed-out plugin cannot hold the
            // app's search semaphore or playback lock while its code unwinds.
            suspend fun <T> probeStation(snapshot: SourceSnapshot, operation: String, action: (SourceAdapter) -> T): T =
                runIsolatedSourceProbe("${snapshot.id}:$operation") {
                    val instance = SourceAdapter(applicationContext)
                    try {
                        instance.load(snapshot)
                        instance.select(snapshot.index)
                        action(instance)
                    } finally { runCatching { instance.close() } }
                }

            suspend fun scanCandidates(
                snapshot: SourceSnapshot,
                terms: List<String>,
                force: Boolean = false,
                satisfies: (Film) -> Boolean = { false },
                onMatches: suspend (List<Film>) -> Unit = {},
            ): dev.prologue.ui.StationSearchOutcome<Film> =
                candidateSearch.find(snapshot, terms, force, { term ->
                    probeStation(snapshot, "search") { it.search(term) }
                }, satisfies, onMatches)

            suspend fun readCandidateDetails(
                snapshot: SourceSnapshot,
                films: List<Film>,
                onFailure: () -> Unit,
                consume: suspend (Film, FilmDetail) -> Boolean,
            ) {
                for (film in films.distinctBy(Film::id)) {
                    val info = try {
                        stationMatchSlots.withPermit {
                            withTimeoutOrNull(7_000L) {
                                probeStation(snapshot, "detail") { it.filmDetail(film.id) }
                            }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                    if (info == null) onFailure()
                    else if (consume(film, info)) break
                }
            }

            fun matchedDetail(hits: List<SearchHit>): FilmDetail {
                val hit = hits.first()
                return if (hits.size == 1) hit.match.detail else {
                    hit.match.detail.copy(lines = hits.flatMap { candidate ->
                        candidate.match.detail.lines.map { line -> line.copy(sourceFilmId = candidate.match.film.id) }
                    })
                }
            }

            suspend fun openMatch(
                hits: List<SearchHit>, focus: Int, switching: Boolean,
                mayOpen: () -> Boolean = { true }, startPreview: Boolean = !switching, onOpened: () -> Unit = {},
            ) {
                val hit = hits.first()
                val data = matchedDetail(hits)
                if (!mayOpen() || !navigation.inPlaybackSession) return
                val previous = sessionAdapter
                // The station already returned this playable detail. Bind its snapshot
                // immediately; playback resolves the correct adapter lazily from detailSites.
                detailSites = (detailSites.filterNot { existing -> hits.any { it.snapshot.id == existing.snapshot.id } } + hits)
                    .distinctBy { it.snapshot.id to it.match.film.id }.sortedWith(compareByDescending<SearchHit> { it.match.priority }.thenBy { it.site.index })
                if (resolvingJob != currentCoroutineContext().job) {
                    resolvingJob?.cancel()
                    resolvingJob = null
                    resolvingSession = null
                }
                stop()
                sessionAdapter = detailAdapters[hit.snapshot.id]?.takeUnless { it === adapter }
                if (previous != null && previous !== sessionAdapter && previous !in detailAdapters.values) {
                    closeSources(listOf(previous))
                }
                activeDetailSite = hit.snapshot.id
                resourceSearch = ResourceSearch.Idle
                if (!switching) {
                    showFilm(hit.match.film, data, hit.snapshot.id, focus,
                        playNow = false, tmdbOrigin = true, autoStart = false, onDetailOpened = onOpened)
                } else {
                    sessionFilm = hit.match.film
                    sessionSource = hit.snapshot.id
                    detail = data
                    playbackLogin = null
                    detailSession++
                    route = preferredLine(data).coerceAtLeast(0)
                    episodeIndex = 0
                    playFailure = null
                    focusPreview = false
                }
                // Preview is independent of station discovery so a slow player cannot
                // block subsequent matches or keep an already populated detail in search state.
                if (startPreview && playback.preferences.autoPreview && data.lines.getOrNull(route)?.episodes?.isNotEmpty() == true) {
                    val session = detailSession
                    val line = route
                    val episode = episodeIndex
                    scope.launch {
                        fun stillCurrent() = navigation.page == Page.Detail && detailSession == session && !leavingPlayback &&
                            sessionSource == hit.snapshot.id && route == line && episodeIndex == episode
                        while (stillCurrent() && busy) delay(40)
                        if (stillCurrent() && !busy && resolvingSession == null && active == null) {
                            startPlayback(line, episode, automaticPreview = true)
                        }
                    }
                }
            }

            // Only automatically change an untouched preview. Never cross seasons or guess episode numbers.
            // Only the existing verified fallback paths may replace a stalled auto-preview.
            LaunchedEffect(active, previewSession, foreground, navigation.page, hasFrame) {
                stalledPreview = false
                val player = active ?: return@LaunchedEffect
                if (previewSession != detailSession || !foreground || hasFrame || navigation.page != Page.Detail) return@LaunchedEffect
                delay(8_000L)
                if (active === player && !rendered && player.playWhenReady &&
                    player.playbackState == androidx.media3.common.Player.STATE_BUFFERING &&
                    player.totalBufferedDuration == 0L) stalledPreview = true
            }
            fun penalizeStalledPreview() {
                if (!stalledPreview || rendered) return
                val flag = detail?.lines?.getOrNull(route)?.flag ?: return
                linePolicy.record(sessionSource.orEmpty() to flag, null)
            }
            LaunchedEffect(stalledPreview, active, playFailure, navigation.page, foreground, previewSession, busy, detailSites) {
                if (!foreground || navigation.page != Page.Detail || previewSession != detailSession ||
                    detailWork?.id?.kind != "tv" || leavingPlayback || previewAttempts.size >= previewLimit("tv") ||
                    (playFailure == null && !stalledPreview) || busy || rendered || switchingStation != null) return@LaunchedEffect
                val data = detail ?: return@LaunchedEffect
                val current = data.lines.getOrNull(route) ?: return@LaunchedEffect
                val episode = current.episodes.getOrNull(episodeIndex) ?: return@LaunchedEffect
                if (episode.title.isBlank() || playbackLogin != null) return@LaunchedEffect
                val source = sessionSource.orEmpty()
                val originalTitles = current.episodes.map { it.title }
                fun compatible(candidate: Line) =
                    (episodeIndex == 0 && candidate.episodes.isNotEmpty() ||
                        sameEpisodeOrder(originalTitles, candidate.episodes.map { it.title }, episodeIndex))
                val next = data.lines.indices.filter { index ->
                    val candidate = data.lines[index]
                    index != route && candidate.sourceFilmId == current.sourceFilmId &&
                        compatible(candidate) &&
                        Triple(source, candidate.flag, candidate.episodes[episodeIndex].id) !in previewAttempts
                }.minByOrNull {
                    val flag = data.lines[it].flag
                    cloudFirstLineRank(source, flag, linePolicy)
                }
                val backup = if (next == null && detailSites.singleOrNull { it.snapshot.id == source } != null) {
                    detailSites.sortedWith(compareByDescending<SearchHit> { it.match.priority }.thenBy { it.site.index }).firstNotNullOfOrNull { hit ->
                        if (hit.snapshot.id == source ||
                            detailSites.count { it.snapshot.id == hit.snapshot.id } != 1) return@firstNotNullOfOrNull null
                        val lines = hit.match.detail.lines
                        val index = lines.indices.filter { i ->
                            compatible(lines[i]) &&
                                Triple(hit.snapshot.id, lines[i].flag, lines[i].episodes[episodeIndex].id) !in previewAttempts
                        }.minByOrNull { cloudFirstLineRank(hit.snapshot.id, lines[it].flag, linePolicy) }
                        index?.let { hit to it }
                    }
                } else null
                val target = next ?: backup?.second ?: return@LaunchedEffect
                val session = detailSession
                val index = episodeIndex
                runTask {
                    if (session == detailSession && previewSession == session && navigation.page == Page.Detail && !rendered) {
                        penalizeStalledPreview()
                        if (backup != null) openMatch(listOf(backup.first), -1, switching = true)
                        startPlayback(target, index, automaticPreview = true)
                    }
                }
            }
            LaunchedEffect(stalledPreview, playFailure, detailSites, busy, switchingStation, foreground, navigation.page, previewSession) {
                if (!foreground || navigation.page != Page.Detail || busy || (playFailure == null && !stalledPreview) ||
                    previewSession != detailSession || switchingStation != null || leavingPlayback || playbackLogin != null ||
                    previewAttempts.size >= previewLimit("movie") || detailWork?.id?.kind != "movie") return@LaunchedEffect
                val groups = detailSites.sortedWith(compareByDescending<SearchHit> { it.match.priority }.thenBy { it.site.index })
                    .groupBy { it.snapshot.id }.values.sortedBy { it.first().snapshot.id != activeDetailSite }
                for (group in groups) {
                    val id = group.first().snapshot.id
                    if (id != activeDetailSite && (group.size != 1 ||
                        detailSites.singleOrNull { it.snapshot.id == activeDetailSite } == null)) continue
                    val lines = matchedDetail(group).lines
                    val index = lines.indices.filter { i ->
                        val line = lines[i]
                        val only = line.episodes.singleOrNull()
                        val sameFilm = id != activeDetailSite || line.sourceFilmId == detail?.lines?.getOrNull(route)?.sourceFilmId
                        sameFilm && only != null && Triple(id, line.flag, only.id) !in previewAttempts
                    }.minByOrNull { cloudFirstLineRank(id, lines[it].flag, linePolicy) } ?: continue
                    val session = detailSession
                    runTask {
                        if (session != detailSession || previewSession != session || navigation.page != Page.Detail) return@runTask
                        penalizeStalledPreview()
                        if (id != activeDetailSite) openMatch(group, -1, switching = true)
                        startPlayback(index, 0, automaticPreview = true)
                    }
                    break
                }
            }

            fun showSearchingDetail(film: Film, focus: Int, phase: ResourceSearch = ResourceSearch.Searching) {
                stop()
                filmTitle = film.title
                sourceMetadata = null
                detail = FilmDetail(emptyList(), film.summary, film.backdrop, film.year,
                    film.genre, film.backdrop, film.category)
                playbackLogin = null
                detailSession++
                route = 0
                episodeIndex = 0
                playFailure = null
                resourceSearch = phase
                if (navigation.page != Page.Detail) navigation.openDetail(focus)
            }

            // Navigate before taking the source lock. Leaving Search also suspends its station fan-out.
            suspend fun loadSourceDetail(request: SourceDetailRequest) {
                val (film, index, site, home) = request
                pendingDetail = request
                sessionFilm = film
                sessionSource = null
                sessionTmdbKey = ""
                focusPreview = true
                showSearchingDetail(film, index, ResourceSearch.LoadingDetail)
                val session = detailSession
                var temporary: SourceAdapter? = null
                try {
                    val (data, source) = if (site == null) {
                        val data = if (home) homeDetail(film.id) else sourceIo { adapter.filmDetail(film.id) }
                        data to selectedSource
                    } else sourceIo {
                        val snapshot = adapter.snapshot(site.index)
                        val instance = if (snapshot.id == selectedSource) adapter else {
                            SourceAdapter(applicationContext).also {
                                temporary = it
                                it.load(snapshot)
                                it.select(snapshot.index)
                            }
                        }
                        val data = instance.filmDetail(film.id)
                        history.rememberSource(snapshot, makeCurrent = false)
                        data to snapshot.id
                    }
                    currentCoroutineContext().ensureActive()
                    if (navigation.page != Page.Detail || session != detailSession) return
                    sessionAdapter = temporary
                    temporary = null
                    resourceSearch = ResourceSearch.Idle
                    pendingDetail = null
                    showFilm(film, data, source, index, playNow = false)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    currentCoroutineContext().ensureActive()
                    if (pendingDetail !== request) throw error
                    android.util.Log.w("PrologueSource", "detail load failed: ${error.javaClass.simpleName}")
                    if (navigation.page == Page.Detail && session == detailSession) {
                        resourceSearch = ResourceSearch.DetailFailed
                    }
                } finally {
                    temporary?.let { closeSources(listOf(it)) }
                }
            }

            fun playTmdb(work: TmdbWork, focus: Int, retry: Boolean = false) {
                aggregationJob?.cancel()
                previewSession = -1
                previewAttempts.clear()
                historyDetail = null
                detailWork = work
                detailSites = emptyList()
                activeDetailSite = null
                validatingCache = false
                staleCache = false
                if (!retry) featuredCandidates = emptyList()
                val stations = lookupSites(adapter).sortedBy { it.first.index }
                showSearchingDetail(work.film, focus)
                val searchSession = detailSession
                aggregating = stations.isNotEmpty()

                aggregationJob = scope.launch {
                    val aliases = async {
                        try { withTimeoutOrNull(3_500L) { tmdb.alternateTitles(work) }.orEmpty() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { emptyList() }
                    }
                    var incomplete = false
                    var responded = false
                    var opened = false
                    val results = Channel<Pair<Site, List<SearchHit>?>>(Channel.BUFFERED)
                    suspend fun lookup(site: Site, snapshot: SourceSnapshot, force: Boolean): List<SearchHit> {
                        var identity = FeaturedIdentity(work, emptyList())
                        val found = linkedMapOf<String, Film>()
                        fun publish(matches: List<Film>) {
                            matches.filter(identity::displayable).forEach { film -> found[film.id] = film }

                        }
                        val primary = sourceSearchTerms(identity.names)
                        val details = mutableMapOf<String, FilmDetail>()
                        val attemptedDetails = mutableSetOf<String>()
                        suspend fun verify(): List<SearchHit> {
                            val possible = found.values.filter(identity::mayVerify)
                                .sortedByDescending(identity::rank).take(6)
                            fun hit(film: Film, info: FilmDetail) =
                                SearchHit(site, snapshot, SourceMatch.Found(film, info, identity.rank(film)))
                            possible.firstNotNullOfOrNull { film ->
                                details[film.id]?.let { identity.playableDetail(film, it) }?.let { hit(film, it) }
                            }?.let { return listOf(it) }
                            val missing = possible.filter { attemptedDetails.add(it.id) }
                            var best: SearchHit? = null
                            readCandidateDetails(snapshot, missing, { incomplete = true }) { film, info ->
                                details[film.id] = info
                                identity.playableDetail(film, info)?.let { best = hit(film, it) }
                                best != null
                            }
                            return listOfNotNull(best)
                        }
                        val cached = if (force) emptyList() else candidateSearch.cachedCandidates(snapshot, identity::displayable)
                        publish(cached)
                        var hits = if (cached.any { identity.rank(it) == 100 }) verify() else emptyList()
                        val first = if (hits.isEmpty()) {
                            scanCandidates(snapshot, primary, force, { identity.mayVerify(it) && identity.rank(it) == 100 }, ::publish)
                                .also { responded = responded || it.responded; incomplete = incomplete || it.incomplete }
                        } else dev.prologue.ui.StationSearchOutcome(cached, true, false)
                        if (hits.isEmpty()) hits = verify()
                        if (hits.isEmpty()) {
                            val names = aliases.await()
                            identity = FeaturedIdentity(work, names)
                            publish(first.matches)
                            hits = verify()
                        }
                        if (hits.isEmpty()) {
                            val alternate = sourceSearchTerms(identity.names).filterNot { it in first.attempted }
                            if (alternate.isNotEmpty()) {
                                val extra = scanCandidates(snapshot, alternate, force, { false }, ::publish)
                                responded = responded || extra.responded
                                incomplete = incomplete || extra.incomplete
                                hits = verify()
                            }
                        }
                        if (hits.isNotEmpty()) matchCache.put(snapshot.id to work.id, CachedMatch(hits.map { it.match }))
                        return hits
                    }
                    try {
                        coroutineScope {
                            val workers = stations.map { (site, snapshot) ->
                                launch {
                                    val hits = lookup(site, snapshot, retry)
                                    results.send(site to hits)
                                }
                            }
                            launch { workers.joinAll(); results.close() }
                            val order = stations.mapIndexed { rank, entry -> entry.first.index to rank }.toMap()
                            results.receiveInSourceOrder(order.values.toList(), { order.getValue(it.index) },
                                alreadyOpened = false, graceMs = 2000L, score = { it.match.priority }, bestScore = BestStationPlaybackPriority) { _, hits ->
                                if (!hits.isNullOrEmpty()) {
                                    // A late station contributes a resource but cannot switch the current one.
                                    if (navigation.page != Page.Detail || detailWork?.id != work.id || leavingPlayback) return@receiveInSourceOrder
                                    val hit = hits.single()
                                    detailSites = (detailSites + hit).distinctBy { it.snapshot.id }
                                    val ready = SeasonResource(hit.site, hit.snapshot, hit.match.film, confirmed = true,
                                        playable = hit.match.detail, titleScore = hit.match.titleScore)
                                    if (featuredCandidates.none { it.key == ready.key }) featuredCandidates = featuredCandidates + ready
                                    fun canOpen() = !featuredPicker && !seasonBrowser && switchingStation == null &&
                                        navigation.page == Page.Detail && detailSession == searchSession && !leavingPlayback &&
                                        detail?.lines?.none { it.episodes.isNotEmpty() } == true
                                    if (!opened && canOpen()) {
                                        openMatch(hits, focus, switching = false, mayOpen = ::canOpen) {
                                            opened = true
                                        }
                                    }
                                }
                            }
                        }
                        resourceSearch = when {
                            incomplete -> if (responded || opened) ResourceSearch.Partial else ResourceSearch.Failed
                            opened || detail?.lines?.any { it.episodes.isNotEmpty() } == true -> ResourceSearch.Idle
                            featuredCandidates.isNotEmpty() -> ResourceSearch.Partial
                            else -> ResourceSearch.Empty
                        }
                    } finally {
                        aliases.cancel()
                        results.cancel()
                        if (isActive) {
                            aggregating = false
                        }
                    }
                }
            }

            fun cancelPreviousResourceSelection() {
                playbackAttempt.incrementAndGet()
                previewSession = -1
                previewAttempts.clear()
                discardPrepared()
                if (resolvingJob != null) {
                    cancelSourceTask(resolvingJob)
                    resolvingJob = null
                    resolvingSession = null
                }
                if (busy && operation in setOf("正在加载剧集", "正在加载片源", "正在重新连接播放线路")) {
                    cancelSourceTask(sourceTask)
                    operation = null
                    taskLabel = null
                }
                stationJob?.cancel()
                switchingStation = null
            }

            fun openFeaturedCandidate(resource: SeasonResource) {
                cancelPreviousResourceSelection()
                val hits = detailSites.filter { it.snapshot.id == resource.snapshot.id && it.match.film.id == resource.film.id }
                if (hits.isEmpty()) return
                lookupJob = runTask("正在加载片源") {
                    featuredPicker = false
                    openMatch(hits, -1, switching = detail?.lines?.any { it.episodes.isNotEmpty() } == true, startPreview = true)
                }
            }

            LaunchedEffect(featuredPicker, detailSites.isNotEmpty(), navigation.page, detailSession, switchingStation, busy) {
                if (busy || featuredPicker || seasonBrowser || targetSeason != null || switchingStation != null ||
                    navigation.page != Page.Detail || detailWork == null || leavingPlayback ||
                    detail?.lines?.any { it.episodes.isNotEmpty() } == true) return@LaunchedEffect
                val hit = detailSites.sortedWith(compareByDescending<SearchHit> { it.match.priority }.thenBy { it.site.index }).firstOrNull() ?: return@LaunchedEffect
                openMatch(listOf(hit), -1, switching = false)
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
            val installUpdate = dev.prologue.ui.rememberUpdateInstaller(updates, foreground && navigation.page != Page.Player)
            var dismissedUpdate by remember { mutableStateOf<Long?>(null) }
            val updateAvailable = updates.release != null
            val updateNotice = updates.release?.takeIf {
                homeVisible && updates.progress == null && updates.ready == null && dismissedUpdate != it.code
            }
            var updateNoticeFocused by remember { mutableStateOf(false) }
            val updateFocus = remember { FocusRequester() }
            val currentHomeVisible by rememberUpdatedState(homeVisible)
            LaunchedEffect(Unit) {
                delay(2500)
                snapshotFlow { currentHomeVisible && !opening && !busy }.first { it }
                updates.checkForUpdate(manual = false)
            }
            LaunchedEffect(updateNotice, updateNoticeFocused) {
                if (updateNotice == null) updateNoticeFocused = false
                else if (!updateNoticeFocused) {
                    delay(10_000)
                    dismissedUpdate = updateNotice.code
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
            // Keep a single in-flight refresh across sibling tab transitions.
            val browsingTabs = foreground && navigation.page in Page.tabs
            LaunchedEffect(browsingTabs, sourceHome, tmdb.credentialRevision) {
                if (!browsingTabs || sourceHome) return@LaunchedEffect
                var recovered = false
                while (isActive) {
                    if (!recovered && !homeRecommendations.isEmpty && refreshedAt > 0L) {
                        val remaining = 900_000L - (android.os.SystemClock.elapsedRealtime() - refreshedAt)
                        if (remaining > 0 && withTimeoutOrNull(remaining) { homeNetwork.receive() } != null) recovered = true
                    }
                    snapshotFlow { currentHomeVisible }.first { it }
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
            val operationsRows = remember(activeOperations) {
                val show = activeOperations ?: return@remember emptyList()
                show.campaign.days.sortedBy { if (it.date == show.date) "" else it.date }
                    .filter { it.works.isNotEmpty() }
                    .map { day -> HomeRow.tmdb("operations:${day.date}", day.title, day.works) }
            }
            val operationsHeroes = activeOperations?.today?.hero.orEmpty()
            val candidates = remember(sourceHome, tmdbHeroes, videos, configurationSite, today) {
                if (!sourceHome) tmdbHeroes.map { it.film }
                else if (configurationSite) emptyList() else videos.filterNot { it.upcoming(today) }
            }
            val constrained = dev.prologue.ui.ArtworkCache.constrainedProcess
            var lastDirection by remember { mutableLongStateOf(-1000L) }
            var settleKeys by remember { mutableStateOf<Job?>(null) }
            val (liveHero, moveHero) = key(sourceHome, if (sourceHome) selectedSite else null) {
                if (operationsHeroes.isNotEmpty()) key(activeOperations?.date) {
                    val curated = remember(operationsHeroes) { operationsHeroes.associateBy { it.film.id } }
                    val films = remember(operationsHeroes) { operationsHeroes.map { it.film } }
                    rememberHomeSlide(films, tmdb, homeVisible && heroOnScreen, heroFlight == null, curated,
                        operationsHeroes.size, allowBackground = { !opening && !rapid })
                } else if (sourceHome) key(selectedSource) {
                    rememberSourceStack(candidates, heroCount, homeVisible && heroOnScreen, !busy && (!homeVisible || !rapid)) { film ->
                        homeDetail(film.id)
                    }
                } else rememberHomeSlide(candidates, tmdb, homeVisible && heroOnScreen, heroFlight == null, heroWorks,
                    HeroCounts.last(), allowBackground = { !opening && !rapid && (!constrained || !homeScrollState.isScrollInProgress) })
            }
            val searchStations = remember(sites, selectedSite, catalogConfigRevision, subscriptionRevision) {
                lookupSites(adapter).toMap()
            }
            val searchSites = remember(searchStations) { searchStations.keys.toList() }
            val searchQueryFocus = remember { FocusRequester() }
            RunSourceSearch(searchState, searchSites, active = navigation.page == Page.Search) { site, query, onMatches ->
                scanCandidates(searchStations.getValue(site), query.requests, satisfies = query::satisfies, onMatches = onMatches)
            }
            val hero = if (navigation.page == Page.Home) heroFlight?.slide ?: liveHero else liveHero
            val waitingForHome = !sourceHome && hero == null && homeRows.all { it.films.isEmpty() } &&
                history.continueRecords.isEmpty() && fetchingHome
            val lowMemoryDevice = remember {
                (getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
            }
            val mayWarmPosters = homeVisible && !opening && hero?.image != null && !busy && !lowMemoryDevice && catalogState.loadedPage == 1 && !rapid
            MaterialTheme(colorScheme = darkColorScheme()) {
            val platformDensity = LocalDensity.current
            val configuration = LocalConfiguration.current
            val systemDensity = remember(platformDensity, configuration.screenWidthDp, configuration.screenHeightDp) {
                dev.prologue.ui.logicalTvDensity(platformDensity,
                    configuration.screenWidthDp.toFloat(), configuration.screenHeightDp.toFloat())
            }
            val sizeProfile = dev.prologue.ui.tvSizeProfiles[textSize]
            val interfaceDensity = remember(systemDensity, sizeProfile) { sizeProfile.density(systemDensity) }
            CompositionLocalProvider(LocalDensity provides interfaceDensity,
                dev.prologue.ui.LocalTvSizeProfile provides sizeProfile,
                dev.prologue.ui.LocalHomeBackground provides homeBackground,
                dev.prologue.ui.LocalRapidNavigation provides rapidState, dev.prologue.ui.LocalPosterDate provides today) {
                BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent {
                    val event = it.nativeKeyEvent
                    if (opening && event.action == KeyEvent.ACTION_DOWN) {
                        opening = false
                        OpeningPresentationGate.finish(this@MainActivity)
                    }
                    if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT &&
                        navigation.page != Page.Player) {
                        if (event.repeatCount > 0 || event.eventTime - lastDirection < (if (constrained) 280L else 180L)) {
                            rapid = true
                            settleKeys?.cancel()
                            settleKeys = scope.launch { delay(if (constrained) 300L else 190L); rapid = false }
                        }
                        lastDirection = event.eventTime
                    }
                    false
                }.background(if (navigation.page == Page.Player) Color.Black else homeBackground)) {
                    if (homeVisible && !opening) updateNotice?.let { notice ->
                        dev.prologue.ui.UpdateNotice(notice,
                            Modifier.align(Alignment.TopEnd).padding(top = 73.dp, end = 40.dp),
                            updateFocus, tabFocus[Page.controls.indexOf(Page.Home)], { updateNoticeFocused = it }) {
                            dismissedUpdate = notice.code
                            settingsSection = SettingsSection.About
                            navigation.select(Page.Settings)
                            updates.download(scope)
                        }
                    }
                    val catalogLayout = catalogGridLayout(maxWidth - CatalogPageInset * 2, sizeProfile)
                    val catalogPosterSize = posterDecodeSize(catalogLayout.posterWidth)
                    LaunchedEffect(catalogState, mayWarmPosters, catalogState.loadedPage, catalogPosterSize) {
                        if (!mayWarmPosters || catalogState.loadedPage != 1 || catalogState.selections.isNotEmpty()) return@LaunchedEffect
                        delay(500)
                        for (film in catalogState.films.take(catalogLayout.columns)) {
                            ArtworkCache.prefetchPoster(film, catalogPosterSize, null)
                            delay(80)
                        }
                    }
                    var gridWarmed by remember(catalogState) { mutableStateOf(false) }
                    LaunchedEffect(mayWarmPosters, catalogState, catalogState.loadedPage) {
                        if (!gridWarmed && mayWarmPosters && catalogState.films.isNotEmpty()) {
                            delay(1800)
                            gridWarmed = true
                        }
                    }
                    if (navigation.page != Page.Player && backgroundArtwork != null) {
                        SharedPageBackground(homeBackground, backgroundArtwork, Modifier.matchParentSize())
                    }
                    val flight = heroFlight
                    val sharedBackdrop = flight != null && (navigation.page == Page.Home || navigation.page == Page.Detail)
                    if (sharedBackdrop && flight != null) SharedHeroBackdrop(flight, flightProgress)
                    if (!sharedBackdrop && navigation.page in Page.tabs && hero != null) {
                        val drawHero = navigation.page == Page.Home
                        HomeBackdrop(hero, Modifier.fillMaxWidth().fillMaxHeight(HomeBackdropHeightFraction)
                            .graphicsLayer {
                                translationY = -homeScrollState.value.toFloat()
                                alpha = if (drawHero && -translationY < size.height) 1f else 0f
                                // Reuse the backdrop and both gradients while cards move over them.
                                if (constrained) compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                            }.then(if (backgroundArtwork != null) Modifier.blendIntoPageBackground() else Modifier))
                    }
                    val verifiedSeasonWork = seasonOrigin?.let { origin -> origin.work?.takeIf { it.id == origin.tmdb } }
                    val target = sourceMetadata.takeIf { navigation.inPlaybackSession && verifiedSeasonWork == null }
                    var matchingSource by remember(target, tmdb.credentialRevision) { mutableStateOf(target != null) }
                    val sourceWork by key(target, tmdb.credentialRevision) {
                        produceState<TmdbWork?>(null) {
                            try { value = target?.let { tmdb.work(it.query, it.cacheKey) } }
                            finally { matchingSource = false }
                        }
                    }
                    val historical = historyDetail
                    val savedWork = detailWork?.takeIf { historical != null }
                    val localized by produceState<TmdbWork?>(null, historical, savedWork, tmdb.credentialRevision) {
                        value = null
                        if (savedWork != null) {
                            val metadata = tmdb.detailMetadata(savedWork.id) ?: return@produceState
                            val name = metadata.mainlandTitle ?: metadata.title.ifBlank { savedWork.film.title }
                            value = savedWork.copy(film = savedWork.film.copy(title = name),
                                originalTitle = metadata.originalTitle.ifBlank { savedWork.originalTitle })
                        }
                    }
                    val displayWork = localized?.takeIf { it.id == savedWork?.id } ?: detailWork ?: verifiedSeasonWork ?: sourceWork
                    LaunchedEffect(historyDetail, sourceWork, detailSession) {
                        val record = historyDetail ?: return@LaunchedEffect
                        val matched = sourceWork ?: return@LaunchedEffect
                        if (sessionTmdbKey.isNotBlank() || record.source != sessionSource || record.filmId != sessionFilm?.id) return@LaunchedEffect
                        val season = parseMatchTitle(record.title).season
                        sessionTmdbKey = "${matched.id.kind}:${matched.id.id}" +
                            (season?.takeIf { matched.id.kind == "tv" && it > 1 }?.let { ":s$it" } ?: "")
                        playingRecord = playingRecord?.takeIf { it.source == record.source && it.filmId == record.filmId }
                            ?.copy(tmdbKey = sessionTmdbKey) ?: playingRecord
                    }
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
                    if (navigation.page == Page.Detail) {
                        DetailReadingShade(detailReadingScroll, Modifier.matchParentSize())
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
                            onLogin = playbackLogin.takeIf { playFailure != null && !busy },
                            preferences = playback.preferences,
                            onSubtitleInsets = { playerSubtitleInsets = it },
                            onSelect = { line, episode ->
                                if (navigation.playerReturnsToDetail) { focusPreview = false; restoreLine = false }
                                runTask { selectPlayback(line, episode) }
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
                            enabled = navigation.page !in Page.tabs && !sharedBackdrop && (navigation.page != Page.Detail || active == null),
                            topInset = if (navigation.page in Page.controls) TopNavigationHeight else 0.dp,
                            shadeAlpha = if (navigation.page in listOf(Page.Home, Page.Catalog, Page.Search)) .18f else null,
                        ),
                    ) {
                        val catalogContentFocus = remember { FocusRequester() }
                        var browsingCatalog by remember(navigation.page) {
                            mutableStateOf(navigation.page == Page.Catalog &&
                                navigation.returnIndex != null && catalogState.films.isNotEmpty())
                        }
                        val catalogExpansion = key(catalogState) {
                            animateFloatAsState(
                                if (browsingCatalog && !navigation.tabFocusRequested) 0f else 1f,
                                // A changing viewport forces the lazy grid to remeasure every frame.
                                if (constrained) androidx.compose.animation.core.snap() else TvMotion.control(),
                                label = "catalog header",
                            )
                        }
                        if (navigation.page in Page.controls) {
                            TopNavigation(
                                navigation.selectedTab, navigation.tabFocusRequested, navigation.restoreControl,
                                navigation::tabFocusRestored,
                                tabFocus, homeContentFocus.takeIf { hero != null || (!busy && !waitingForHome) },
                                onNavigationFocusChanged = {
                                    headerHasFocus = it
                                    if (it) browsingCatalog = false
                                },
                                homeScroll = homeScrollState,
                                modifier = if (navigation.page == Page.Catalog) Modifier.catalogHeader(catalogExpansion, slideOut = false)
                                    else Modifier,
                                catalogContentFocus = when (navigation.page) {
                                    Page.Search -> searchQueryFocus
                                    Page.Settings -> settingsFocus
                                    else -> catalogContentFocus
                                },
                                updateAvailable = updateAvailable,
                                updateFocus = updateFocus.takeIf { homeVisible && updateNotice != null },
                                campaignLogo = activeOperations?.snapshot?.bitmaps?.get("logo"),
                                campaignDecoration = activeOperations?.snapshot?.bitmaps?.get("decoration"),
                                campaignFade = activeOperations?.campaign?.fade == true,
                                holiday = activeOperations?.snapshot,
                                holidayMotion = foreground && !opening && !browsingCatalog,
                            ) { tab ->
                                if (navigation.page == Page.Settings && tab == Page.Settings) {
                                    settingsFocus.requestFocus()
                                } else if (navigation.page == Page.Search && tab == Page.Search) {
                                    searchQueryFocus.requestFocus()
                                } else if (navigation.page != tab) {
                                    if (lookupJob?.isActive == true) cancelSourceTask(lookupJob)
                                    if (active != null) stop()
                                    if (tab == Page.Settings && updateAvailable) {
                                        settingsSection = SettingsSection.About
                                        dismissedUpdate = updates.release?.code
                                    }
                                    navigation.select(tab, focusTab = false)
                                }
                            }
                        }
                        if (navigation.page in Page.tabs) {
                            Box(Modifier.fillMaxSize()) {
                                dev.prologue.ui.TabContent(navigation.page == Page.Home) {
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
                                                } else operationsRows + homeRows,
                                                open = { film, work, focus, rowKey ->
                                                    lookupJob = runTask {
                                                        heroFlight = null
                                                        navigation.openedKey = "$rowKey:${film.id}"
                                                        if (work != null) {
                                                            playTmdb(work, focus)
                                                            return@runTask
                                                        }
                                                        loadSourceDetail(SourceDetailRequest(film, focus, home = true))
                                                    }
                                                },
                                                hero = hero,
                                                returningMotion = flightProgress.takeIf { sharedBackdrop && heroReturning },
                                                history = history,
                                                continueTitles = continueTitles,
                                                configurationSite = configurationSite,
                                                resumeKey = resumeKey,
                                                focusResume = { focusedResumeSource = it },
                                                resume = { record -> lookupJob = runTask { navigation.openedKey = null; resumeFilm(record) } },
                                                site = if (sourceHome) selectedSite?.name else "TMDB",
                                                loading = busy || waitingForHome,
                                                error = if (sourceHome) loadError else !waitingForHome && hero == null && homeRows.all { it.films.isEmpty() },
                                                scrollState = homeScrollState,
                                                returnKey = navigation.returnKey.takeIf { homeVisible },
                                                returnIndex = navigation.returnIndex.takeIf { homeVisible },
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
                                }
                                dev.prologue.ui.TabContent(navigation.page == Page.Catalog, warm = gridWarmed) {
                                    CatalogScreen(
                                        state = catalogState,
                                        visible = catalogVisible && foreground,
                                        site = catalogSite,
                                        sites = browseSites.filterNot { it.index in unavailableCatalogSites },
                                        ready = catalogReady,
                                        connecting = busy || catalogSite != null && !catalogReady && !catalogConnectFailed,
                                        busy = busy,
                                        tabFocus = tabFocus[Page.tabs.indexOf(Page.Catalog)],
                                        entryFocus = catalogContentFocus,
                                        headerExpansion = catalogExpansion,
                                        headerFocused = headerHasFocus,
                                        onGridFocus = { browsingCatalog = it },
                                        gridLayout = catalogLayout,
                                        returnKey = navigation.returnKey.takeIf { catalogVisible },
                                        returnIndex = navigation.returnIndex.takeIf { catalogVisible },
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
                                            OfficialSourceLease.isOfficial(subscriptionUrl) -> ({
                                                scope.launch { checkSourceDirectory(showResult = true) }; Unit
                                            })
                                            subscriptionUrl.isNotEmpty() -> ({
                                                scope.launch { checkCustomRefresh(manual = true, showResult = true) }; Unit
                                            })
                                            managedSources.configured -> ({
                                                scope.launch { checkSourceDirectory(showResult = true) }; Unit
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
                                                loadSourceDetail(SourceDetailRequest(film, index))
                                            }
                                        },
                                    )
                                }
                            }
                        } else if (navigation.page == Page.Search) {
                            SourceSearchScreen(
                                state = searchState,
                                tmdb = tmdb,
                                sites = searchSites,
                                history = getSharedPreferences("source-search", MODE_PRIVATE),
                                queryFocus = searchQueryFocus,
                                headerFocus = tabFocus[Page.controls.indexOf(Page.Search)],
                                restoreHeader = navigation.tabFocusRequested,
                                returnKey = navigation.returnKey,
                                returnIndex = navigation.returnIndex,
                                focusRestored = navigation::focusRestored,
                                onSubmit = {
                                    searchMeasuredAt = SystemClock.elapsedRealtime()
                                    usageAnalytics.action(UsageAction.Search)
                                },
                                open = { result, index ->
                                    lookupJob = runTask {
                                        navigation.openedKey = result.key
                                        loadSourceDetail(SourceDetailRequest(result.film, index, result.site))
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
                                    val plan = customRefresh.check(snapshot, manual = true)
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
                            fun sourceLabel(snapshot: SourceSnapshot): String {
                                val title = runCatching { JSONObject(snapshot.config).optString("name") }.getOrNull()
                                return title?.takeIf { it.isNotBlank() && !it.contains("://") && !it.contains('?') }
                                    ?: runCatching { java.net.URI(snapshot.subscription.ifBlank { snapshot.origin }).host }.getOrNull()
                                    ?: "自定义影视源"
                            }
                            val presetName = if (activeConfiguration?.id == BUILT_IN_CONFIG_ID) "Blender 开源动画"
                                else presetOf(subscriptionUrl)?.name
                            val sourceTag = if (presetName != null) "预设" else "自定义"
                            val sourceTitle = presetName ?: remember(activeConfiguration) {
                                activeConfiguration?.let { sourceLabel(it) } ?: "选择影视源"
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
                            // The first row selects a source; the second selects a station.
                            // No source-management actions participate in either selection list.
                            var presetPicker by remember { mutableStateOf(false) }
                            var sourceChoiceFocusId by remember { mutableStateOf<String?>(null) }
                            var chosenSource by remember { mutableStateOf<SourceSnapshot?>(null) }
                            var chosenSourceTag by remember { mutableStateOf("自定义") }
                            var chosenSourceTitle by remember { mutableStateOf("") }
                            val presetFocus = remember { FocusRequester() }
                            suspend fun switchOrChooseStation(config: SourceSnapshot, title: String, tag: String) {
                                val stations = configurationStations(config)
                                if (stations.isEmpty()) {
                                    showTvToast("此影视源暂无可用站点，已保留当前源")
                                    return
                                }
                                val previous = withContext(Dispatchers.IO) { history.lastStationIndex(config) }
                                val target = stations.firstOrNull { it.index == previous } ?: stations.singleOrNull()
                                if (target != null) {
                                    // The candidate is validated first; the existing adapter and persistent selection
                                    // are adopted only after a successful connection.
                                    selectSettingsStation(config, target.index)
                                } else {
                                    focusAfterPanel = null
                                    chosenSourceTitle = title
                                    chosenSourceTag = tag
                                    chosenSource = config
                                }
                            }
                            val switchOptions = browsingSites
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
                                headerFocus = tabFocus[Page.controls.indexOf(Page.Settings)],
                                restoreHeader = navigation.tabFocusRequested,
                                updateAvailable = updateAvailable,
                                sourceContentFocus = presetFocus.takeUnless { busy }) { section ->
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
                                            name = sourceTitle, tag = sourceTag, configured = activeConfiguration != null && switchOptions.isNotEmpty(), station = current?.name,
                                            checking = subscriptionBusy || syncingSources,
                                            canCheck = subscriptionUrl.isNotBlank() ||
                                                managedSources.configured,
                                            checkNow = {
                                                scope.launch {
                                                    if (OfficialSourceLease.isOfficial(subscriptionUrl) || subscriptionUrl.isBlank()) checkSourceDirectory(showResult = true)
                                                else checkCustomRefresh(manual = true, showResult = true)
                                                    }
                                            },
                                            presetFocus = presetFocus, openPresets = { sourceChoiceFocusId = null; presetPicker = true; scope.launch { checkSourceDirectory() } },
                                            connection = connection, busy = busy,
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
                                        SettingsCard {
                                            SettingsAction("恢复 Blender 开源动画", destructive = true, enabled = !busy) { confirmation = "built-in" }
                                        }

                                    }
                                    SettingsSection.Accounts -> Unit
                                    SettingsSection.Playback -> {
                                        val prefs = playback.preferences
                                        val style = prefs.style
                                        SettingsGroup("详情页")
                                        SettingsCard {
                                            SettingsAction("自动播放预览", checked = prefs.autoPreview) {
                                                prefs.setAutomaticPreview(!prefs.autoPreview)
                                            }
                                        }
                                        SettingsGroup("字幕")
                                        SettingsCard {
                                            SettingsAction("默认启用字幕", checked = !prefs.textDisabled) {
                                                prefs.rememberText(!prefs.textDisabled, prefs.textLanguage)
                                            }
                                            SettingsAction("字幕字号", destination = true, detail = listOf("小", "标准", "大")[style.size]) { picker = "size" }
                                            SettingsAction("字幕颜色", destination = true, detail = listOf("白", "柔黄", "浅蓝")[style.color]) { picker = "color" }
                                            SettingsAction("字幕背景", checked = style.background) {
                                                prefs.updateStyle(style.copy(background = !style.background))
                                            }
                                            SettingsAction("字幕位置", destination = true, detail = dev.prologue.ui.PlayerSetting.Position.optionLabels[style.position]) { picker = "position" }
                                            SettingsNote("“保留字幕原位置”沿用字幕文件的排版，不改变语言。未指定位置时显示在底部。")
                                            SettingsNote("字幕语言 ${prefs.textLanguage?.takeUnless { it == "und" }?.let(::settingsLanguage) ?: "自动（优先中文）"} · 时间偏移 ${style.offsetMs} ms")
                                        }
                                        SettingsGroup("音轨")
                                        SettingsCard {
                                            SettingsNote("首选音轨语言 ${settingsLanguage(prefs.audioLanguage)}")
                                            if (prefs.audioLanguage != null) SettingsAction("恢复自动选择音轨") { prefs.rememberAudio(null) }
                                            SettingsNote("在全屏播放中选择可用字幕和音轨，或调整字幕时间。语言偏好会在之后播放时优先使用")
                                        }
                                        if (configurationSites.isNotEmpty()) SettingsGroup("影视源播放选项")
                                    }
                                    SettingsSection.Appearance -> {
                                        SettingsGroup("显示")
                                        SettingsCard {
                                            SettingsAction("界面字号", destination = true, detail = textSizes[textSize]) { picker = "interfaceSize" }
                                            SettingsAction("背景", destination = true, detail =
                                                backgroundOptions.firstOrNull { it.first == selection.choice }?.second ?: "黑曜石") {
                                                picker = "background"
                                            }
                                        }
                                    }
                                    SettingsSection.Common -> {
                                        SettingsGroup("首页")
                                        SettingsCard {
                                            SettingsAction("首页内容来源", destination = true, detail = if (sourceHome) "影视源" else "TMDB 推荐") { picker = "home" }
                                            SettingsAction("首页焦点图数量", destination = true, detail = "${heroCount} 部") { picker = "hero" }
                                        }
                                        SettingsGroup("TMDB")
                                        SettingsCard {
                                            SettingsAction("服务方式", destination = true, detail = when {
                                                !tmdb.usesManualKey -> "内置服务"
                                                tmdb.customCredential != null -> "手动配置"
                                                else -> "未配置"
                                            }) { showTmdbSettings() }
                                            SettingsNote("TMDB API · $tmdbApiStatus")
                                        }
                                    }
                                    SettingsSection.Data -> {
                                        SettingsGroup("图片")
                                        SettingsCard {
                                            SettingsAction("清除影视列表缓存", enabled = !busy) {
                                                runTask {
                                                    val ok = withContext(Dispatchers.IO) { dev.prologue.ui.CatalogDisk.clear(catalogDir) }
                                                    showTvToast(if (ok) "已清除影视列表缓存" else "清理失败，请重试")
                                                }
                                            }
                                            SettingsAction("清除图片缓存", destructive = true, detail = artworkBytes?.let {
                                                android.text.format.Formatter.formatShortFileSize(this@MainActivity, it)
                                            }, enabled = !busy) { confirmation = "artwork" }
                                            SettingsNote("显示磁盘占用。清理后会重新下载海报、背景图和 Logo")
                                        }
                                        SettingsGroup("记录")
                                        SettingsCard {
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
                                    }
                                    SettingsSection.About -> {
                                        val info = remember { packageManager.getPackageInfo(packageName, 0) }
                                        SettingsNote("PROLOGUE · Android TV 影视播放器")
                                        SettingsGroup("版本信息")
                                        SettingsCard {
                                            val version = info.versionName.orEmpty()
                                                .removeSuffix("-arm64-v8a").removeSuffix("-armeabi-v7a")
                                            dev.prologue.ui.SettingsValueRow("当前版本", version)
                                        }
                                        dev.prologue.ui.UpdateSettings(updates, scope, installUpdate)
                                        if (usageAnalytics.available) {
                                            SettingsGroup("隐私")
                                            SettingsCard {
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
                                        }
                                        SettingsGroup("数据来源")
                                        SettingsCard {
                                            androidx.compose.foundation.Image(
                                                androidx.compose.ui.res.painterResource(R.drawable.tmdb_attribution),
                                                contentDescription = "The Movie Database",
                                                modifier = Modifier.padding(start = 12.dp, top = 8.dp).width(112.dp).height(24.dp),
                                                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                            )
                                            SettingsNote("影片资料和部分图片来自 TMDB，播放资源来自已配置的影视源")
                                            SettingsNote("This product uses the TMDB API but is not endorsed or certified by TMDB.")
                                        }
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
                                    // Ops transport/cache diagnostics are private QA data, never production UI.
                                    if (BuildConfig.DEBUG && packageName == "dev.prologue.test" && operations.enabled) {
                                        val operationsStatus by operations.status.collectAsState()
                                        SettingsGroup("运营调试信息")
                                        SettingsCard { SettingsNote(operationsStatus) }
                                    }
                                    SettingsGroup("调试工具")
                                    SettingsCard {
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
                            }
                            val closePicker = { picker = null }
                            val prefs = playback.preferences
                            when (picker) {
                                "home" -> SettingsPicker("首页内容来源", listOf("TMDB 推荐", "影视源"),
                                    if (sourceHome) 1 else 0, closePicker) { index ->
                                    sourceHome = index == 1
                                    homePreferences.edit().putBoolean("source_home", sourceHome).apply()
                                }
                                "background" -> {
                                    val automatic = resolveBackgroundSelection("auto", "auto", holidayChoice, permanentBackgrounds)
                                    val active = if (holidayChoice != null && holidayBackground != null) {
                                        dev.prologue.ui.BackgroundOption(
                                            holidayChoice, holidayBackground.campaign.name,
                                            holidayBackground.campaign.backgroundAsset,
                                            dev.prologue.ui.homeBackground(holidayBackground.campaign.homeBackground),
                                            activity = true, caption = "活动限时",
                                        )
                                    } else null
                                    val defaultPreview = (if (automatic.useActivity) active else null)
                                        ?.copy(id = "auto", title = "默认", caption = active?.title)
                                        ?: dev.prologue.ui.BackgroundOption("auto", "默认", automatic.permanent?.digest,
                                            caption = automatic.permanent?.name)
                                    val cards = listOf(defaultPreview, dev.prologue.ui.BackgroundOption("black", "黑曜石")) +
                                        permanentBackgrounds.map {
                                            dev.prologue.ui.BackgroundOption("asset:" + it.digest, it.name, it.digest, caption = "常驻背景")
                                        } + listOfNotNull(active)
                                    dev.prologue.ui.BackgroundPicker(cards, selection.choice, closePicker,
                                        operations::backgroundThumbnail) { choice ->
                                        backgroundChoice = choice
                                        if (!choice.startsWith("holiday:")) regularBackground = choice
                                        homePreferences.edit().putString("background_choice", backgroundChoice)
                                            .putString("background_regular", regularBackground).apply()
                                    }
                                }
                                "interfaceSize" -> dev.prologue.ui.InterfaceSizePicker(textSize, systemDensity, closePicker) {
                                    textSize = it
                                    homePreferences.edit().putInt(dev.prologue.ui.InterfaceSizePreference, it).apply()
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
                                "built-in" -> SettingsConfirmation("恢复 Blender 开源动画？",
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
                            if (sourcePicker && switchOptions.isNotEmpty()) {
                                dev.prologue.ui.StationPanel(sourceTitle, sourceTag, switchOptions.map { it.name }, switchOptions.indexOf(selectedSite),
                                    close = { sourcePicker = false; focusAfterPanel = changeSourceFocus }) { index ->
                                    sourcePicker = false
                                    focusAfterPanel = changeSourceFocus
                                    val station = switchOptions[index]
                                    if (station != selectedSite || loadError || catalogFailure)
                                        runTask { selectSettingsStation(null, station.index) }
                                }
                            }
                            if (presetPicker) {
                                val official = managedState.entries
                                val presetOptions = official.map { dev.prologue.ui.SourceChoice(it.tag, it.name) } +
                                    dev.prologue.ui.SourceChoice(BUILT_IN_CONFIG_ID, "Blender 开源动画")
                                val customOptions = customConfigurations.map { dev.prologue.ui.SourceChoice(it.id, sourceLabel(it)) }
                                val activeChoice = when {
                                    activeConfiguration?.id == BUILT_IN_CONFIG_ID -> BUILT_IN_CONFIG_ID
                                    official.any { it.tag == subscriptionUrl } -> subscriptionUrl
                                    else -> activeGroup
                                }
                                dev.prologue.ui.SourceChoicePanel(
                                    "选择影视源", listOf("预设" to presetOptions, "自定义" to customOptions), activeChoice,
                                    close = { presetPicker = false; focusAfterPanel = presetFocus },
                                    preferredId = sourceChoiceFocusId ?: activeChoice,
                                ) { choice ->
                                    sourceChoiceFocusId = choice.id
                                    presetPicker = false
                                    focusAfterPanel = presetFocus
                                    // A current and working selection needs no reconnection.
                                    if (choice.id != activeChoice || selectedSite == null || loadError || catalogFailure) {
                                        val custom = customConfigurations.firstOrNull { it.id == choice.id }
                                        val preset = official.firstOrNull { it.tag == choice.id }
                                        runTask {
                                            when {
                                                custom != null -> switchOrChooseStation(custom, sourceLabel(custom), "自定义")
                                                choice.id == BUILT_IN_CONFIG_ID -> switchOrChooseStation(builtInConfiguration(), choice.label, "预设")
                                                preset != null -> {
                                                    taskLabel = "正在读取${preset.name}"
                                                    canStopSource = true
                                                    val config = builtinDirectory.read(preset, automatic = autoUpdateSources)
                                                    if (config == null || !OfficialSourceLease.permits(config)) {
                                                        showTvToast("${preset.name}暂不可用，已保留当前源")
                                                    } else switchOrChooseStation(config, preset.name, "预设")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            chosenSource?.let { config ->
                                val stations = remember(config) { configurationStations(config) }
                                if (chosenSourceTag != "预设" || OfficialSourceLease.permits(config)) {
                                    dev.prologue.ui.StationPanel(chosenSourceTitle, chosenSourceTag,
                                        stations.map { it.name }, -1,
                                        focusedIndex = stations.indexOfFirst { it.index == config.index },
                                        close = { chosenSource = null; presetPicker = true }) { index ->
                                        chosenSource = null
                                        focusAfterPanel = presetFocus
                                        runTask { selectSettingsStation(config, stations[index].index) }
                                    }
                                } else LaunchedEffect(config) {
                                    chosenSource = null
                                    presetPicker = true
                                    showTvToast("此影视源已不可用，当前源未改变")
                                }
                            }
                            val imported = importedConfiguration
                            if (imported != null) {
                                val stations = remember(imported) { configurationStations(imported) }
                                dev.prologue.ui.StationPanel(sourceLabel(imported), "自定义", stations.map { it.name }, -1,
                                    close = {
                                        importedConfiguration = null
                                        focusAfterPanel = addSourceFocus
                                    }) { index ->
                                        importedConfiguration = null
                                        focusAfterPanel = addSourceFocus
                                        runTask { selectSettingsStation(imported, stations[index].index) }
                                    }
                            }
                            if (sourceManager && managingId == null) {
                                val options = customConfigurations.map { config ->
                                    dev.prologue.ui.SourceChoice(config.id, sourceLabel(config))
                                }
                                dev.prologue.ui.SourceChoicePanel("我的源", listOf("" to options), activeGroup,
                                    close = { sourceManager = false; focusAfterPanel = manageSourceFocus },
                                    preferredId = lastManagedId ?: activeGroup,
                                    management = true,
                                ) { choice ->
                                    managingId = choice.id
                                    lastManagedId = choice.id
                                }
                            }
                            val managing = customConfigurations.firstOrNull { it.id == managingId }
                            if (managing != null && removeId == null && pendingSubscription == null && savedRefreshProposal == null) {
                                val labels = savedStations[managing].orEmpty()
                                val withinActive = managing.id == activeGroup
                                dev.prologue.ui.SourceManagePanel(
                                    name = sourceLabel(managing), count = labels.size,
                                    feedback = if (withinActive) subscriptionFeedback else savedRefreshFeedback,
                                    canUpdate = managing.subscription.isNotEmpty(),
                                    busy = subscriptionBusy || savedRefreshBusy || busy,
                                    close = { managingId = null },
                                    update = {
                                        scope.launch {
                                            if (withinActive) checkCustomRefresh(manual = true)
                                            else refreshSavedConfiguration(managing)
                                        }
                                    },
                                    remove = { removeId = managing.id },
                                )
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
                                        if (deletingCurrent) {
                                            history.clearCurrentSource()
                                            followDirectory = true
                                            homePreferences.edit().remove("demo_selected").apply()
                                            activateConfiguration(builtInConfiguration(), persist = false)
                                        }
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
                                    val sourceSeason = targetSeason?.number ?: seasonOrigin?.number?.takeIf { it > 1 }
                                        ?: historical?.let { sessionTmdbKey.substringAfter(":s", "").toIntOrNull() }
                                        ?: sourceTitleParts?.season.takeIf { sourceWork != null && detailWork == null }
                                    val metadataFilm = work?.film?.let { film ->
                                        if (sourceSeason == null) film else film.copy(year =
                                            target?.query?.year.orEmpty().ifBlank {
                                                sourceTitleParts?.taggedYear?.toString().orEmpty()
                                            }.ifBlank { film.year })
                                    }
                                    val stations = detailSites.sortedWith(compareByDescending<SearchHit> { it.match.priority }.thenBy { it.site.index }).groupBy { it.snapshot.id }.values.toList()
                                    val stationRows = stations.map { group ->
                                        group.first().snapshot.id to group.first().site
                                    }
                                    fun switchStation(options: List<SearchHit>) {
                                        val id = options.firstOrNull()?.snapshot?.id ?: return
                                        if (id == activeDetailSite || id == switchingStation) return
                                        cancelPreviousResourceSelection()
                                        switchingStation = id
                                        failedStation = null
                                        stationJob = scope.launch {
                                            try {
                                                withTimeout(15_000L) { openMatch(options, -1, switching = true, startPreview = true) }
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
                                    val savedTv = sessionTmdbKey.takeIf { it.startsWith("tv:") }
                                        ?.substringAfter(':')?.substringBefore(':')?.toIntOrNull()?.let { TmdbId("tv", it) }
                                    val seriesId = seasonOrigin?.tmdb ?: detailWork?.id ?: savedTv ?: work?.id
                                    val parsedTitle = parseMatchTitle(filmTitle)
                                    val explicitSeason = parseMatchTitle(data.sourceTitle).season ?: parsedTitle.season
                                    val series = seriesId?.kind == "tv" || (seriesId == null && (
                                        sourceKind(data.category) == "tv" || explicitSeason != null ||
                                            data.lines.any { it.episodes.size > 1 } && sourceKind(data.category) != "movie"))
                                    val movieResources = seriesId?.kind == "movie"
                                    val seasonWork = if (pendingDetail != null) null else seasonOrigin?.let { origin ->
                                        if (origin.tmdb == null && seriesId?.kind == "tv") origin.copy(tmdb = seriesId, work = work) else origin
                                    } ?: if (movieResources || series && explicitSeason != 0) {
                                        val number = sessionTmdbKey.substringAfter(":s", "").toIntOrNull() ?: explicitSeason
                                            ?: 1.takeIf { detailWork?.id?.kind == "tv" }
                                        SeasonWork(work?.film?.title ?: parsedTitle.base, work,
                                            data.year.ifBlank { sessionFilm?.year.orEmpty().ifBlank { work?.film?.year.orEmpty() } },
                                            number, seriesId)
                                    } else null
                                    // A resumed title can belong to another subscription. The active
                                    // playback session owns its catalogue, independently of the home tab.
                                    val catalogue = if (historyDetail != null || detailWork == null) sessionAdapter ?: adapter else adapter
                                    val seasonSites = remember(catalogue, sites, catalogConfigRevision, subscriptionRevision, pendingDetail) {
                                        if (pendingDetail != null) emptyList() else lookupSites(catalogue)
                                    }
                                    val catalogKey = remember(seasonSites) {
                                        seasonSites.firstOrNull()?.second?.let { snapshot ->
                                            dev.prologue.playback.digest(listOf(snapshot.subscription, snapshot.origin,
                                                snapshot.config).joinToString("\n"))
                                        }.orEmpty()
                                    }
                                    fun seasonResults(origin: SeasonWork?): SeasonDiscovery? = origin?.let {
                                        val key = "$catalogKey/${it.key}"
                                        seasonCache.get(key) ?: SeasonDiscovery().also { entry -> seasonCache.put(key, entry) }
                                    }
                                    val currentDiscovery = remember(seasonCache, catalogKey, seasonWork?.key, if (movieResources && historical == null) detailSession else 0) {
                                        if (movieResources) SeasonDiscovery() else seasonResults(seasonWork)
                                    }
                                    val requested = targetSeason ?: seasonWork
                                    val discovery = if (targetSeason == null) currentDiscovery else remember(seasonCache, catalogKey, requested?.key) { seasonResults(requested) }
                                    LaunchedEffect(currentDiscovery, detailSites, sessionFilm, sessionSource, seasonSites) {
                                        if (currentDiscovery != null) {
                                            val current = sessionFilm
                                            val selected = seasonSites.firstOrNull { it.second.id == sessionSource }
                                                ?: catalogue.siteOptions().firstNotNullOfOrNull { option ->
                                                    val snapshot = catalogue.snapshot(option.index)
                                                    if (snapshot.id == sessionSource) option to snapshot else null
                                                }
                                            val seeded = detailSites.map { SeasonResource(it.site, it.snapshot, it.match.film, playable = it.match.detail, titleScore = it.match.titleScore) }
                                            currentDiscovery.include(seeded + if (current != null && selected != null && data.lines.isNotEmpty()) {
                                                listOf(SeasonResource(selected.first, selected.second, current, playable = data,
                                                    titleScore = seasonWork?.rank(current) ?: 100))
                                            } else emptyList())
                                        }
                                    }
                                    val moreResources = (if (targetSeason != null) discovery else currentDiscovery)?.resources.orEmpty().filter { it.ready && it.confirmed }
                                    LaunchedEffect(seasonOrigin?.key, targetSeason?.key, moreResources) {
                                        if (seasonOrigin == null || targetSeason != null || navigation.page != Page.Detail) return@LaunchedEffect
                                        val verified = moreResources.mapNotNull { resource ->
                                            resource.playable?.let { SearchHit(resource.site, resource.snapshot,
                                                SourceMatch.Found(resource.film, it, resource.titleScore)) }
                                        }
                                        detailSites = (detailSites + verified).distinctBy { it.snapshot.id }
                                            .sortedWith(compareByDescending<SearchHit> { it.match.priority }.thenBy { it.site.index })
                                    }
                                    val stationScores = (detailSites.map { it.snapshot.id to it.match.priority } +
                                        moreResources.map { it.snapshot.id to it.priority }).groupBy({ it.first }, { it.second })
                                        .mapValues { it.value.maxOrNull() ?: 0 }
                                    val visibleStations = ((if (targetSeason != null) emptyList() else stationRows) + moreResources.map { it.snapshot.id to it.site })
                                        .distinctBy { it.first }.sortedWith(compareByDescending<Pair<String, Site>> { stationScores[it.first] ?: 0 }
                                            .thenBy { it.second.index })
                                    // A local diagnostic records only provider labels and sorting inputs;
                                    // never log search titles, source IDs, addresses or account data.
                                    LaunchedEffect(visibleStations, stationScores) {
                                        if (visibleStations.isNotEmpty()) android.util.Log.i("PrologueStationOrder",
                                            visibleStations.take(32).joinToString(" | ") { (id, site) ->
                                                val priority = stationScores[id] ?: 0
                                                "${site.index}:name=${priority / 2}:cloud=${priority % 2 == 1}:${site.name.take(48)}"
                                            })
                                    }
                                    // The picker and background pass share deduplication and never open a result.
                                    val historySearch = historical != null && work != null
                                    val prioritizedSeasonSites = remember(seasonSites) {
                                        seasonSites.sortedBy { (site, _) -> site.index }
                                    }
                                    val continuingSeason = seasonOrigin != null && seasonOrigin?.key == requested?.key && !movieResources
                                    LaunchedEffect(seasonBrowser, discovery, discovery?.attempt, foreground, historySearch, continuingSeason, prioritizedSeasonSites, requested?.title) {
                                        if ((!historySearch && !continuingSeason && (movieResources || !seasonBrowser)) ||
                                            !foreground || discovery == null || requested == null) return@LaunchedEffect
                                        val backgroundSearch = (historySearch || continuingSeason) && !seasonBrowser
                                        if (backgroundSearch) {
                                            delay(600)
                                            withTimeoutOrNull(3_000L) {
                                                while (resolvingSession != null || active != null && !hasFrame && playFailure == null) delay(200)
                                            }
                                        }
                                        fun replayCached(target: SeasonWork) {
                                            val cached = prioritizedSeasonSites.flatMap { (site, snapshot) ->
                                                candidateSearch.cachedCandidates(snapshot, target::displayableFromListing).map { film ->
                                                    SeasonResource(site, snapshot, film, confirmed = false, aliases = target.aliases, ready = false, titleScore = target.rank(film))
                                                }
                                            }
                                            discovery.include(cached)
                                        }
                                        replayCached(requested)
                                        val aliases = requested.work?.let {
                                            try { withTimeoutOrNull(3_500L) { tmdb.alternateTitles(it) }.orEmpty() }
                                            catch (e: CancellationException) { throw e }
                                            catch (_: Exception) { emptyList() }
                                        }.orEmpty()
                                        val target = requested.copy(aliases = aliases)
                                        replayCached(target)
                                        val queries = seasonQueries(target.title, target.work?.originalTitle.orEmpty(),
                                            target.number, target.seasonName, aliases)
                                        discovery.discover(prioritizedSeasonSites) { site, snapshot, publish ->
                                            val attempted = mutableSetOf<String>()
                                            var failed = false
                                            var usable = false
                                            suspend fun verify(candidates: List<Film>) {
                                                val ranked = candidates.filter(target::related).distinctBy(Film::id)
                                                    .sortedWith(compareByDescending<Film> { target.displayableFromListing(it) }.thenByDescending(target::rank))
                                                    .filter { attempted.add(it.id) }
                                                readCandidateDetails(snapshot, ranked.take(if (backgroundSearch) 3 else 6), { failed = true }) { film, info ->
                                                    target.resolve(film, info)?.takeIf { it.confirmed }?.let {
                                                        usable = true
                                                        publish(SeasonResource(site, snapshot, film, true, aliases, playable = it.detail, titleScore = target.rank(film)))
                                                    }
                                                    false
                                                }
                                            }
                                            verify(candidateSearch.cachedCandidates(snapshot, target::related))
                                            if (!usable) {
                                                val candidates = scanCandidates(snapshot, queries, force = discovery.attempt > 0,
                                                    satisfies = target::displayableFromListing)
                                                failed = failed || candidates.incomplete
                                                verify(candidates.matches)
                                                if (!usable) {
                                                    val remaining = queries.filterNot { it in candidates.attempted }
                                                    if (remaining.isNotEmpty()) {
                                                        val extra = scanCandidates(snapshot, remaining, force = discovery.attempt > 0)
                                                        failed = failed || extra.incomplete
                                                        verify(extra.matches)
                                                    }
                                                }
                                            }
                                            !failed
                                        }
                                    }
                                    fun openSeasonResource(resource: SeasonResource, automatic: Boolean = false): Job? {
                                        val destination = (requested ?: return null).copy(aliases = resource.aliases)
                                        if (!automatic) cancelPreviousResourceSelection()
                                        val changingSeason = destination.key != seasonWork?.key
                                        if (!changingSeason && sessionSource == resource.snapshot.id && sessionFilm?.id == resource.film.id) {
                                            closeSeasonBrowser()
                                            return null
                                        }
                                        if (!changingSeason && resource.confirmed) {
                                            val group = stations.firstOrNull { group ->
                                                group.first().snapshot.id == resource.snapshot.id &&
                                                    group.any { it.match.film.id == resource.film.id }
                                            }
                                            if (group != null) {
                                                switchStation(group)
                                                closeSeasonBrowser()
                                                return null
                                            }
                                        }
                                        return runTask("正在加载剧集") {
                                            seasonFailure = null
                                            val previousKey = sessionSource?.let { source -> sessionFilm?.id?.let { source to it } }
                                            val previousLine = data.lines.getOrNull(route)
                                            val previousEpisode = previousLine?.episodes?.getOrNull(episodeIndex)
                                            if (previousKey != null && previousLine != null && previousEpisode != null) {
                                                currentDiscovery?.positions?.put(previousKey, previousLine.flag to previousEpisode.id)
                                            }
                                            try {
                                                val resolvedSeason = resource.playable?.let { SeasonResolution(it, resource.confirmed) } ?: run {
                                                    val next = withTimeout(12_000L) { resourceAdapter(resource.snapshot) }
                                                    val raw = withTimeout(12_000L) { sourceIo { next.filmDetail(resource.film.id) } }
                                                    destination.resolve(resource.film, raw)
                                                }
                                                if (resolvedSeason == null || !resolvedSeason.confirmed) {
                                                    if (!automatic) seasonFailure = "该片源暂无所选季资源，请更换片源"
                                                    return@runTask
                                                }
                                                val resolved = resolvedSeason.detail
                                                discovery?.include(listOf(resource.copy(confirmed = true, ready = true, playable = resolved)))
                                                withContext(Dispatchers.IO) {
                                                    history.rememberSource(resource.snapshot, makeCurrent = false)
                                                }
                                                aggregationJob?.cancel()
                                                stop()
                                                val priorAdapter = sessionAdapter
                                                sessionAdapter = detailAdapters[resource.snapshot.id]?.takeUnless { it === adapter }
                                                if (priorAdapter != null && priorAdapter !== sessionAdapter && priorAdapter !== adapter &&
                                                    priorAdapter !in detailAdapters.values) closeSources(listOf(priorAdapter))
                                                closeSeasonBrowser()
                                                seasonOrigin = destination
                                                detailSites = listOf(SearchHit(resource.site, resource.snapshot,
                                                    SourceMatch.Found(resource.film, resolved, resource.titleScore)))
                                                activeDetailSite = resource.snapshot.id
                                                aggregating = false
                                                validatingCache = false
                                                staleCache = false
                                                detailHero = null
                                                resourceSearch = ResourceSearch.Idle
                                                showFilm(resource.film, resolved, resource.snapshot.id, -1,
                                                    playNow = false, autoStart = false)
                                                detailWork = destination.work
                                                sourceMetadata = null
                                                if (historical != null && resolvedSeason.confirmed) {
                                                    historyDetail = historical
                                                    if (resolved.lines.any { it.episodes.size > 1 }) {
                                                        chooseEpisodeSession = detailSession
                                                        playFailure = "已切换资源，请手动选集"
                                                    }
                                                    detailWork = destination.work
                                                    sourceMetadata = null
                                                }
                                                destination.tmdb?.takeIf { resolvedSeason.confirmed }?.let {
                                                    sessionTmdbKey = "${it.kind}:${it.id}" + (destination.number?.takeIf { n -> n > 1 }?.let { n -> ":s$n" } ?: "")
                                                }
                                                val savedEpisode = history.records.firstOrNull { entry ->
                                                    !entry.finished && entry.source == resource.snapshot.id &&
                                                        entry.filmId == resource.film.id && entry.tmdbKey == sessionTmdbKey
                                                }
                                                (discovery?.positions?.get(resource.key)
                                                    ?: savedEpisode?.let { it.line to it.episodeId })?.let { (flag, id) ->
                                                    val index = resolved.lines.indexOfFirst { line ->
                                                        line.flag == flag && line.episodes.any { it.id == id }
                                                    }
                                                    if (index >= 0) {
                                                        route = index
                                                        episodeIndex = resolved.lines[index].episodes.indexOfFirst { it.id == id }
                                                        chooseEpisodeSession = -1
                                                        playFailure = null
                                                    }
                                                }
                                                if (playback.preferences.autoPreview && historical == null &&
                                                    resolved.lines.getOrNull(route)?.episodes?.getOrNull(episodeIndex) != null) {
                                                    val previewDetailSession = detailSession
                                                    val previewLine = route
                                                    val previewEpisode = episodeIndex
                                                    scope.launch {
                                                        fun stillCurrent() = navigation.page == Page.Detail && detailSession == previewDetailSession &&
                                                            sessionSource == resource.snapshot.id && !leavingPlayback &&
                                                            route == previewLine && episodeIndex == previewEpisode
                                                        while (stillCurrent() && busy) delay(40)
                                                        if (stillCurrent() && !busy && resolvingSession == null && active == null) {
                                                            startPlayback(previewLine, previewEpisode, automaticPreview = true)
                                                        }
                                                    }
                                                }
                                            } catch (error: Exception) {
                                                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                                                if (!automatic) seasonFailure = "资源加载失败，可以重试"
                                            }
                                        }
                                    }
                                    val seasonAttempts = remember(targetSeason?.key, seasonAutoLoading) {
                                        mutableSetOf<Pair<String, String>>()
                                    }
                                    var firstSeasonReadyAt by remember(targetSeason?.key, seasonAutoLoading) { mutableLongStateOf(0L) }
                                    LaunchedEffect(seasonAutoLoading, targetSeason?.key, discovery?.resources, discovery?.running,
                                        discovery?.searched, discovery?.pendingRanks, busy) {
                                        if (!seasonAutoLoading || targetSeason == null || discovery == null || busy) return@LaunchedEffect
                                        val next = discovery.resources.firstOrNull { it.ready && it.confirmed && it.key !in seasonAttempts }
                                        if (next != null) {
                                            if (firstSeasonReadyAt == 0L) firstSeasonReadyAt = SystemClock.elapsedRealtime()
                                            val grace = 2000L - (SystemClock.elapsedRealtime() - firstSeasonReadyAt)
                                            if (grace > 0 && (!discovery.searched && !discovery.running ||
                                                        discovery.pendingRanks.any { it < next.site.index } ||
                                                        next.priority < BestStationPlaybackPriority && discovery.pendingRanks.isNotEmpty())) delay(grace)
                                            val best = discovery.resources.firstOrNull { it.ready && it.confirmed && it.key !in seasonAttempts }
                                                ?: return@LaunchedEffect
                                            seasonAttempts.add(best.key)
                                            openSeasonResource(best, automatic = true)
                                        } else if (discovery.searched && !discovery.running) {
                                            seasonAutoLoading = false
                                            seasonBrowser = false
                                            resourceSearch = if (discovery.incomplete) ResourceSearch.Partial else ResourceSearch.Empty
                                        }
                                    }
                                    fun searchForCurrentWork() {
                                        if (work != null) {
                                            cancelSourceTask(lookupJob)
                                            aggregationJob?.cancel()
                                            stationJob?.cancel()
                                            playbackLogin = null
                                            detailSession++
                                            aggregating = false
                                            validatingCache = false
                                            staleCache = false
                                            closeSessionSource()
                                            val number = targetSeason?.number ?: seasonOrigin?.number
                                            fun searchTitle(title: String) = if (number != null && number > 1 && title.isNotBlank()) "$title 第${number}季" else title
                                            val query = searchTitle(work.film.title)
                                            seasonAutoLoading = false
                                            seasonBrowser = false
                                            targetSeason = null
                                            searchState.submit(query)
                                            searchState.relatedTitles = listOf(searchTitle(work.originalTitle))
                                                .filter { it.isNotBlank() && it != query }
                                            scope.launch {
                                                val names = tmdb.alternateTitles(work).map(::searchTitle)
                                                if (navigation.page == Page.Search && searchState.submitted == query) {
                                                    searchState.relatedTitles = (searchState.relatedTitles + names)
                                                        .filter { it.isNotBlank() && it != query }.distinct().take(8)
                                                }
                                            }
                                            detailWork = null
                                            sourceMetadata = null
                                            detailHero = null
                                            resourceSearch = ResourceSearch.Idle
                                            navigation.select(Page.Search)
                                        }
                                    }
                                    val detailContent: @Composable () -> Unit = {
                                    DetailScreen(
                                        title = work?.film?.title ?: filmTitle,
                                        requireEpisodeChoice = chooseEpisodeSession == detailSession,
                                        detail = data,
                                        artwork = artwork,
                                        metadataFilm = metadataFilm,
                                        tmdbScore = work?.displayRating(),
                                        episodeMarks = remember(sessionSource, sessionFilm?.id, data, route) {
                                            derivedStateOf {
                                                data.lines.getOrNull(route)?.let { line ->
                                                    history.marks(sessionSource, line.sourceFilmId ?: sessionFilm?.id, line.flag)
                                                }.orEmpty()
                                            }
                                        }.value,
                                        sourceSeason = sourceSeason,
                                        episodeSeason = targetSeason?.number ?: seasonOrigin?.number ?: data.lines.getOrNull(route)?.sourceFilmId?.let { id ->
                                            stations.firstOrNull { it.first().snapshot.id == activeDetailSite }
                                                ?.firstOrNull { it.match.film.id == id }
                                                ?.match?.film?.title?.let(::parseMatchTitle)?.season
                                        }.let { season ->
                                            if (data.lines.getOrNull(route)?.sourceFilmId != null) season
                                            else parseMatchTitle(data.sourceTitle.ifBlank { sessionFilm?.title.orEmpty() }).season
                                                ?: sessionFilm?.title?.let(::parseMatchTitle)?.season
                                        } ?: seasonWork?.number,
                                        stationNames = visibleStations.map { it.second.name },
                                        stationIds = visibleStations.map { it.first },
                                        validatingCache = validatingCache,
                                        staleCache = staleCache,
                                        selectedStation = visibleStations.indexOfFirst { it.first == (activeDetailSite ?: sessionSource) },
                                        findingStations = aggregating || seasonAutoLoading || discovery?.running == true,
                                        resourceSearch = resourceSearch,
                                        onRetrySearch = {
                                            if (targetSeason != null && discovery != null) {
                                                discovery.retry()
                                                resourceSearch = ResourceSearch.Searching
                                                seasonAutoLoading = true
                                                seasonBrowser = true
                                            } else detailWork?.let { retry -> lookupJob = runTask { playTmdb(retry, -1, retry = true) } }
                                        },
                                        canBrowseOtherResources = work != null,
                                        checkingSeries = series && seriesId == null && matchingSource,
                                        changeSeason = seasonWork?.takeIf { it.tmdb?.kind == "tv" }?.let { origin ->
                                            { season, localized ->
                                                val priorLine = data.lines.getOrNull(route)
                                                val priorEpisode = priorLine?.episodes?.getOrNull(episodeIndex)
                                                val priorKey = sessionSource?.let { source -> sessionFilm?.id?.let { source to it } }
                                                if (priorKey != null && priorLine != null && priorEpisode != null) {
                                                    currentDiscovery?.positions?.put(priorKey, priorLine.flag to priorEpisode.id)
                                                }
                                                cancelPreviousResourceSelection()
                                                aggregationJob?.cancel()
                                                aggregating = false
                                                featuredPicker = false
                                                featuredCandidates = emptyList()
                                                detailSites = emptyList()
                                                activeDetailSite = null
                                                stop()
                                                sessionSource = null
                                                sessionTmdbKey = ""
                                                pendingDetail = null
                                                val destination = origin.copy(title = localized.ifBlank { origin.title },
                                                    number = season.number, sourceYear = season.year, seasonName = season.name,
                                                    expectedEpisodes = season.episodeCount)
                                                targetSeason = destination
                                                val film = origin.work?.film ?: sessionFilm ?: Film("", destination.title, "", "", data.summary, season.year, data.genre, data.category)
                                                showSearchingDetail(film, -1)
                                                seasonAutoLoading = true
                                                seasonBrowser = true
                                            }
                                        },
                                        browseSeasons = seasonWork?.let { _ ->
                                            {
                                                usageAnalytics.action(UsageAction.Seasons)
                                                seasonAutoLoading = false
                                                seasonBrowser = true
                                                seasonFailure = null
                                            }
                                        },
                                        seasonFocus = seasonFocus,
                                        hasSourceCandidates = detailWork != null && featuredCandidates.isNotEmpty(),
                                        candidateFocus = candidateFocus,
                                        onManualSearch = {
                                            if (featuredCandidates.isNotEmpty()) featuredPicker = true
                                            else searchForCurrentWork()
                                        },
                                        onStation = { station ->
                                            val row = visibleStations.getOrNull(station)
                                            if (row != null) {
                                                val group = stations.firstOrNull { it.first().snapshot.id == row.first }
                                                if (group != null) switchStation(group)
                                                else {
                                                    val extra = moreResources.firstOrNull { it.snapshot.id == row.first }
                                                    if (extra != null) openSeasonResource(extra)
                                                }
                                            }
                                        },
                                        stationSwitchPending = switchingStation != null && showSwitchPending,
                                        stationSwitchFailed = failedStation != null,
                                        retryStationSwitch = {
                                            stations.firstOrNull { it.firstOrNull()?.snapshot?.id == failedStation }
                                                ?.let(::switchStation)
                                        },
                                        lineIndex = route,
                                        recommendedLine = remember(detailSession, data, sessionSource, hasFrame, playFailure) {
                                            preferredLine(data).takeIf { index ->
                                                val line = data.lines.getOrNull(index)
                                                line != null && data.lines.size > 1 &&
                                                    linePolicy.proven(sessionSource.orEmpty() to line.flag)
                                            }
                                        },
                                        episodeIndex = episodeIndex,
                                        loading = busy && resourceSearch != ResourceSearch.Searching,
                                        hasFrame = hasFrame,
                                        previewLoading = resolvingSession == detailSession,
                                        previewIdle = active == null && resolvingSession != detailSession,
                                        playing = hasFrame && active?.isPlaying == true,
                                        failure = playFailure,
                                        onLogin = playbackLogin.takeIf { playFailure != null && !busy },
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
                                        onSelect = { line, episode ->
                                            if (chooseEpisodeSession == detailSession && episode < 0) {
                                                route = line
                                                episodeIndex = 0
                                                playFailure = "请选择要播放的剧集"
                                            } else {
                                                cancelPreviousResourceSelection()
                                                runTask { selectPlayback(line, episode) }
                                            }
                                        },
                                        archiveKey = seriesId,
                                        cachedMetadata = seriesId?.let(tmdb::cachedDetailMetadata),
                                        mainlandTitle = remember(seriesId) { seriesId?.let(tmdb::cachedMainlandTitle) },
                                        heroLogo = detailHero?.takeIf { it.work?.id == seriesId }?.logo,
                                        heroTitle = heroFlight?.slide?.displayTitle,
                                        originalTitle = work?.originalTitle ?: detailHero?.work?.originalTitle,
                                        heroBackdrop = heroBackground,
                                        heroEntrance = sharedBackdrop,
                                        heroProgress = flightProgress.takeIf { sharedBackdrop },
                                        animateEntrance = active == null,
                                        loadMetadata = { seriesId?.let { tmdb.detailMetadata(it) } },
                                        loadGallery = { work?.id?.let { tmdb.detailGallery(it) }.orEmpty() },
                                        loadCredits = { work?.id?.let { tmdb.detailCredits(it) } },
                                        onReadingScroll = { detailReadingScroll.floatValue = it },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    }
                                    val pending = pendingDetail
                                    if (pending != null) {
                                        dev.prologue.ui.PendingFilmDetail(
                                            pending.film, pending.site ?: selectedSite, searchState, tmdb,
                                            failed = resourceSearch == ResourceSearch.DetailFailed,
                                            retry = { if (!busy) lookupJob = runTask { loadSourceDetail(pending) } },
                                        )
                                    } else detailContent()
                                    if (featuredPicker) {
                                        dev.prologue.ui.SourceCandidatesPanel(
                                            "选择片源", featuredCandidates,
                                            if (aggregating) "正在继续查找片源…" else null,
                                            remember { LazyListState() }, close = ::closeFeaturedPicker,
                                            retry = if (!aggregating && resourceSearch in listOf(ResourceSearch.Partial, ResourceSearch.Failed)) {
                                                { detailWork?.let { lookupJob = runTask { playTmdb(it, -1, retry = true) } }; Unit }
                                            } else null, manual = {
                                                featuredPicker = false
                                                searchForCurrentWork()
                                            },
                                        ) { resource -> openFeaturedCandidate(resource) }
                                    }
                                    if (seasonBrowser && !seasonAutoLoading && discovery != null) {
                                        dev.prologue.ui.MoreSourcesPicker(
                                            discovery, if (movieResources && !historySearch) 0 else seasonSites.size, targetSeason?.number, seasonList,
                                            sessionSource?.let { source -> sessionFilm?.id?.let { source to it } },
                                            ::closeSeasonBrowser,
                                        ) { resource ->
                                            openSeasonResource(resource)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (!seasonBrowser && navigation.page == Page.Detail && flight != null) {
                        OutgoingHeroContent(flight, flightProgress)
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
                        resourceSearch != ResourceSearch.LoadingDetail &&
                        !(navigation.page == Page.Detail && resolvingSession == detailSession) &&
                        !(sourcesSettingsVisible && taskLabel != null)) {
                        val label = taskLabel ?: operation ?: when {
                            resolvingSession != null -> "正在连接播放线路"
                            resourceSearch == ResourceSearch.Searching -> "正在查找片源"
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
                    if (!opening) tvToast?.let { notice ->
                        LaunchedEffect(notice) {
                            delay((notice.expires - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                            if (tvToast == notice) tvToast = null
                        }
                        dev.prologue.ui.TvNotice(notice.message,
                            Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 32.dp))
                    }
                    if (!opening && navigation.page == Page.Home) lastHomeBack?.let { requestedAt ->
                        LaunchedEffect(requestedAt) {
                            delay((2_000L - (SystemClock.elapsedRealtime() - requestedAt)).coerceAtLeast(0L))
                            if (lastHomeBack == requestedAt) lastHomeBack = null
                        }
                        HomeExitHint(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(bottom = 32.dp))
                    }
                }
            }
            }
            } // Main shell; keep the launch layer as its independent sibling.
            if (opening) BrandOpening(openingProgress, shellFrameReady,
                selectedOpening?.bitmaps?.get("splash"), selectedOpening?.bitmaps?.get("logo"), selectedOpening,
                selectionReady = selectionReady, preparedTheme = openingImages) {
                opening = false
                OpeningPresentationGate.finish(this@MainActivity)
                android.util.Log.i("PrologueMotion", "brand opening finished")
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
    override fun onStop() {
        sourceDialog?.dismiss()
        super.onStop()
        playback.pause()
        if (ArtworkCache.lowMemoryDevice) ArtworkCache.trimMemory()
    }
    override fun onLowMemory() {
        super.onLowMemory()
        ArtworkCache.trimMemory(critical = true)
        usageAnalytics.action(UsageAction.LowMemory)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            ArtworkCache.trimMemory(critical = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        }
    }

    override fun onDestroy() {
        if (BuildConfig.DEBUG) android.util.Log.i("PrologueExit",
            "destroy page=${navigation.page} finishing=$isFinishing changing=$isChangingConfigurations rendered=$rendered")
        startupScope.cancel()
        OpeningPresentationGate.finish(this)
        playback.stop()
        closeSources(detachSessionSources() + adapter)
        super.onDestroy()
    }
}
