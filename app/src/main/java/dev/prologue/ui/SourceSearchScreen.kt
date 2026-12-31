package dev.prologue.ui

import android.content.SharedPreferences
import android.os.SystemClock
import android.util.LruCache
import android.util.Log
import android.view.KeyEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.BackHandler
import dev.prologue.TmdbArtwork
import dev.prologue.TmdbImage
import dev.prologue.BackdropQuery
import dev.prologue.artworkQuery
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlin.math.abs
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import dev.prologue.R
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import dev.prologue.matchYear
import dev.prologue.parseMatchTitle
import dev.prologue.model.Film
import dev.prologue.model.Site
import dev.prologue.navigation.rememberGridFocus
import dev.prologue.navigation.pageFocus
import dev.prologue.readOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class SourceSearchResult(
    val site: Site,
    val film: Film,
    val groupKey: String? = null,
    val alternates: List<SourceSearchResult> = emptyList(),
) {
    val sourceKey get() = "${site.index}:${film.id}"
    val key get() = groupKey ?: sourceKey
    fun variants() = listOf(copy(alternates = emptyList())) + alternates
}

// The last selection survives a trip to the header. Only the actual owner is highlighted.
private class SearchFocus {
    var owner by mutableStateOf<String?>(null)
        private set

    fun update(key: String, focused: Boolean) {
        if (focused) owner = key else if (owner == key) owner = null
    }

    companion object { const val BACK = "back" }
}

internal class SourceSearchState {
    var query by mutableStateOf("")
        private set
    var submitted by mutableStateOf("")
        private set
    // Preserve the exact list and selected title across detail navigation and Back.
    var suggestionInput = ""
    var suggestedTitles = emptyList<String>()
    var selectedSuggestion: String? = null
    var relatedTitles by mutableStateOf(emptyList<String>())
    var scannedAliases: List<String> = emptyList()

    var results by mutableStateOf(emptyList<SourceSearchResult>())
    var completed by mutableIntStateOf(0)
    var failures by mutableIntStateOf(0)
    var finished by mutableStateOf(false)
    var grid by mutableStateOf(LazyGridState())
    private var preserveResultOrder = false
    private val displayedKeys = hashSetOf<String>()

    fun lockResultOrder() {
        if (preserveResultOrder) return
        results.mapTo(displayedKeys) { it.key }
        preserveResultOrder = true
    }

    fun acceptRanked(ranked: List<SourceSearchResult>) {
        if (!preserveResultOrder) {
            results = ranked
            return
        }
        // Keep the focused card's position and representative. Late stations add choices in place.
        val latest = ranked.associateBy { it.key }
        val retained = results.map { result ->
            latest[result.key]?.let { update ->
                result.copy(alternates = (result.alternates + update.variants())
                    .distinctBy { it.sourceKey }.filterNot { it.sourceKey == result.sourceKey })
            } ?: result
        }
        val additions = ranked.filter { displayedKeys.add(it.key) }
        results = retained + additions
    }

    var keyboardExit by mutableStateOf<Char?>('F')
    var lastFocusedResult by mutableStateOf<String?>(null)
    private data class PosterMatch(val image: TmdbImage?, val expiresAt: Long)
    private val posterMatches = LruCache<Pair<Int, BackdropQuery>, PosterMatch>(100)
    private val posterPermits = Semaphore(2)
    private val posterLocks = List(8) { Mutex() }

    private fun posterKey(film: Film, tmdb: TmdbArtwork): Pair<Int, BackdropQuery> {
        val query = film.artworkQuery
        val title = parseMatchTitle(query.title)
        return tmdb.credentialRevision to query.copy(
            title = "${title.key}:${title.season}:${title.taggedYear}", genre = "",
        )
    }

    fun cachedPoster(film: Film, tmdb: TmdbArtwork, size: Int): android.graphics.Bitmap? =
        ArtworkCache.memory(film.poster, size)?.takeIf { it.height > it.width }
            ?: posterMatches.get(posterKey(film, tmdb))?.image?.let { ArtworkCache.memory(it, size) }

    suspend fun poster(film: Film, tmdb: TmdbArtwork): TmdbImage? {
        val query = film.artworkQuery
        val key = posterKey(film, tmdb)
        return posterLocks[(key.hashCode() and Int.MAX_VALUE) % posterLocks.size].withLock {
            val now = SystemClock.elapsedRealtime()
            posterMatches.get(key)?.takeIf { it.expiresAt > now }?.let { return@withLock it.image }
            val image = posterPermits.withPermit { tmdb.searchResultPoster(query) }
            val ttl = if (image == null) 120_000L else 3_600_000L
            posterMatches.put(key, PosterMatch(image, SystemClock.elapsedRealtime() + ttl))
            image
        }
    }

    fun edit(value: String) {
        if (value == query && submitted.isEmpty()) return
        if (value.trim() != query.trim() || submitted.isNotEmpty()) {
            selectedSuggestion = null
            relatedTitles = emptyList()
            submitted = ""
            reset()
        }
        query = value
    }

    fun submit(value: String, fromSuggestion: Boolean = false) {
        val title = value.trim()
        if (title.isEmpty()) return
        selectedSuggestion = title.takeIf { fromSuggestion }
        query = title
        submitted = title
        reset()
    }

    private fun reset() {
        results = emptyList()
        completed = 0
        failures = 0
        finished = false
        preserveResultOrder = false
        displayedKeys.clear()
        lastFocusedResult = null
        grid = LazyGridState()
    }
}

@Composable
internal fun RunSourceSearch(
    state: SourceSearchState,
    sites: List<Site>,
    active: Boolean,
    scan: suspend (Site, SearchQuery, suspend (List<Film>) -> Unit) -> StationSearchOutcome<Film>,
) {
    val keyword = state.submitted
    val grid = state.grid
    val aliases = state.relatedTitles
    val currentScan = rememberUpdatedState(scan)
    LaunchedEffect(state, keyword, sites, grid, active, aliases) {
        if (!active || keyword.isEmpty() || state.finished && state.scannedAliases == aliases) return@LaunchedEffect
        val scanSite = currentScan.value
        state.completed = 0
        state.failures = 0
        val query = withContext(Dispatchers.Default) { SearchQuery(keyword, aliases) }
        data class Batch(val site: Site, val films: List<Film>, val done: Boolean, val failure: String? = null)
        val batches = Channel<Batch>(Channel.BUFFERED)
        val received = state.results.flatMap { it.variants() }.groupBy({ it.site }, { it.film }).toMutableMap()
        coroutineScope {
            for ((index, site) in sites.withIndex()) launch {
                if (index >= 3) delay(180)
                val outcome = scanSite(site, query) { matches ->
                    batches.send(Batch(site, matches, done = false))
                }
                batches.send(Batch(site, outcome.matches, done = true, failure = outcome.failureKind))
            }
            var done = 0
            while (done < sites.size) {
                val batch = batches.receive()
                if (batch.done) done++
                if (state.grid !== grid) continue
                if (batch.done) {
                    state.completed++
                    if (batch.failure != null) {
                        state.failures++
                        Log.w("PrologueSearch", "site=${batch.site.index} incomplete: ${batch.failure}")
                    }
                    if (dev.prologue.BuildConfig.DEBUG) Log.d("PrologueSearch", "completed=${state.completed}/${sites.size}")
                }
                if (batch.films.isNotEmpty() && received[batch.site] != batch.films) {
                    received[batch.site] = (received[batch.site].orEmpty() + batch.films).distinctBy(Film::id)
                    val ranked = withContext(Dispatchers.Default) {
                        val candidates = sites.flatMap { target ->
                            received[target].orEmpty().map { SourceSearchResult(target, it) }
                        }
                        query.rank(candidates)
                    }
                    if (state.grid === grid) state.acceptRanked(ranked)
                }
            }
        }
        batches.close()
        if (state.grid === grid) { state.scannedAliases = aliases; state.finished = true }
    }

}

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun SourceSearchScreen(
    state: SourceSearchState,
    tmdb: TmdbArtwork,
    sites: List<Site>,
    history: SharedPreferences,
    queryFocus: FocusRequester,
    headerFocus: FocusRequester,
    restoreHeader: Boolean,
    returnKey: String?,
    returnIndex: Int?,
    focusRestored: () -> Unit,
    onSubmit: () -> Unit,
    open: (SourceSearchResult, Int) -> Unit,
) {
    var recent by remember(history) {
        mutableStateOf(runCatching {
            val values = JSONArray(history.getString("queries", "[]"))
            (0 until values.length()).asSequence().map { values.optString(it).trim() }
                .filter(String::isNotEmpty).distinctBy { it.lowercase(Locale.ROOT) }.take(20).toList()
        }.getOrDefault(emptyList()))
    }
    fun saveHistory(values: List<String>) {
        recent = values
        history.edit().putString("queries", JSONArray(values).toString()).apply()
    }
    val input = state.query.trim()
    val keyword = state.submitted
    var suggestions by remember(input, keyword) { mutableStateOf(emptyList<String>()) }
    var loadingTitles by remember(input, keyword) { mutableStateOf(input.isNotEmpty() && keyword.isEmpty()) }
    var restoreSuggestion by remember { mutableStateOf<String?>(null) }
    var choosingTitle by remember(input, keyword) { mutableStateOf(false) }
    var enterResults by remember { mutableStateOf(keyword.isNotEmpty() && returnIndex == null && !restoreHeader) }
    var phoneOpen by remember { mutableStateOf(false) }
    LaunchedEffect(input, keyword) {
        if (input.isEmpty() || keyword.isNotEmpty()) return@LaunchedEffect
        if (input == state.suggestionInput && state.suggestedTitles.isNotEmpty()) {
            suggestions = state.suggestedTitles
            loadingTitles = false
            return@LaunchedEffect
        }
        delay(260)
        val titles = suggestTitles(input).orEmpty()
        ensureActive()
        suggestions = (titles + recent.filter { it.startsWith(input, true) })
            .filterNot { it.equals(input, true) }.distinct().take(12)
        state.suggestionInput = input
        state.suggestedTitles = suggestions
        loadingTitles = false
    }
    val grid = state.grid

    val restore = returnIndex?.takeIf { state.results.isNotEmpty() }?.let { index ->
        state.results.indexOfFirst { it.key == returnKey }.takeIf { it >= 0 }
            ?: index.coerceIn(state.results.indices)
    }
    val target = restore
    LaunchedEffect(grid, target) {
        if (target != null && grid.layoutInfo.visibleItemsInfo.isEmpty()) androidx.compose.runtime.withFrameNanos { }
        if (target != null && grid.layoutInfo.visibleItemsInfo.none { it.index == target }) grid.scrollToItem(target)
    }
    val keyboardFocus = remember { FocusRequester() }
    var browsing by remember(grid) { mutableStateOf(target != null || enterResults) }
    val headerReturnsToGrid = browsing && state.results.isNotEmpty()
    val characters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    // Return to the key that led into the grid, including after a detail round trip.
    val characterFocus = remember { characters.associateWith { FocusRequester() } }
    val clearInputFocus = remember { FocusRequester() }
    val phoneFocus = remember { FocusRequester() }
    val returnToKeyboard = when (val key = state.keyboardExit) {
        null -> phoneFocus
        else -> characterFocus.getValue(key)
    }
    val backFocus = remember { FocusRequester() }
    val searchFocus = remember(grid) { SearchFocus() }
    fun returnToSearch() {
        enterResults = false
        browsing = false
        returnToKeyboard.requestFocus()
        state.selectedSuggestion?.let { selected ->
            restoreSuggestion = selected
            enterResults = false
            state.edit(state.suggestionInput)
        }
    }
    BackHandler(enabled = browsing || choosingTitle || (keyword.isNotEmpty() && state.selectedSuggestion != null),
        onBack = ::returnToSearch)
    val progress = animateFloatAsState(if (browsing) 1f else 0f, TvMotion.control(), label = "search columns")
    val expanded = browsing
    LaunchedEffect(Unit) {
        if (target == null && !restoreHeader && !enterResults) {
            withFrameNanos { }
            keyboardFocus.requestFocus()
        }
    }
    val resultFocus = remember { FocusRequester() }
    val deleteFocus = remember { FocusRequester() }
    val clearHistoryFocus = remember { FocusRequester() }
    var clearHistory by remember { mutableStateOf(false) }
    var providerPicker by remember(grid) { mutableStateOf<Pair<SourceSearchResult, Int>?>(null) }
    LaunchedEffect(grid, state.results.isNotEmpty(), enterResults) {
        if (enterResults && keyword.isNotEmpty()) {
            withFrameNanos { }
            if (state.grid !== grid || !enterResults) return@LaunchedEffect
            if (state.results.isEmpty()) backFocus.requestFocus()
            else {
                if (searchFocus.owner == SearchFocus.BACK || searchFocus.owner == null && !restoreHeader) {
                    resultFocus.requestFocus()
                }
                enterResults = false
            }
        }
    }
    LaunchedEffect(input) { if (keyword.isEmpty()) enterResults = false }
    val allFailed = state.finished && sites.isNotEmpty() && state.failures == sites.size && state.results.isEmpty()
    val retryIncomplete = state.finished && state.failures > 0 && state.results.isEmpty()
    val rightPanelAvailable = state.results.isNotEmpty() || keyword.isEmpty() &&
        (if (input.isNotEmpty()) !loadingTitles else recent.isNotEmpty()) || retryIncomplete
    fun submit(value: String, record: Boolean = true) {
        val title = value.trim()
        if (title.isEmpty()) return
        val fromSuggestion = if (record) keyword.isBlank() && input.isNotBlank() && !phoneOpen
            else state.selectedSuggestion != null
        if (record) {
            saveHistory((listOf(title) + recent).distinctBy { it.lowercase(Locale.ROOT) }.take(20))
            state.relatedTitles = emptyList()
            onSubmit()
        }
        enterResults = true
        state.submit(title, fromSuggestion)
    }
    if (phoneOpen) PhoneSearchDialog(close = { phoneOpen = false }) { title ->
        submit(title)
        phoneOpen = false
    }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .padding(start = 45.dp, end = 50.dp, top = 24.dp, bottom = 16.dp),
    ) {
        val keyboardHeight = tvRow(48.dp) + tvRow(PrologueTokens.SearchKey.Height) * 7
        val keyGap = ((maxHeight - keyboardHeight - 12.dp) / 7).coerceIn(4.dp, 5.5.dp)
        Column(Modifier.width(320.dp).offset(x = if (expanded) (-380).dp else 0.dp)
            .graphicsLayer { alpha = (1f - 2f * progress.value).coerceIn(0f, 1f) }
            .onFocusChanged { if (it.hasFocus) browsing = false }.focusGroup()
            .verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(keyGap)) {
            Row(Modifier.fillMaxWidth().height(tvRow(48.dp)).drawBehind {
                val y = size.height - 1.dp.toPx() / 2
                drawLine(Color.White.copy(alpha = .15f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_action_search), null, Modifier.size(20.dp), tint = PrologueTokens.TextSecondary)
                Spacer(Modifier.width(12.dp))
                Text(if (input.isEmpty()) "输入拼音首字母" else input.takeLast(22),
                    color = if (input.isEmpty()) PrologueTokens.TextSecondary else Color.White,
                    fontSize = tvControlText(21.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            characters.chunked(6).forEachIndexed { row, letters ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    letters.forEachIndexed { column, letter ->
                        val requester = if (letter == 'A') keyboardFocus else characterFocus.getValue(letter)
                        SearchKey(letter.toString(), Modifier.weight(1f).focusRequester(requester)
                            .then(if (letter == 'A' && !headerReturnsToGrid) Modifier.focusRequester(queryFocus) else Modifier)
                            .onFocusChanged { if (column == 5 && it.isFocused) state.keyboardExit = letter }
                            .focusProperties {
                                if (row == 0) up = headerFocus
                                if (row == 5) down = when (column) { 0, 1 -> deleteFocus; 2, 3 -> clearInputFocus; else -> phoneFocus }
                                if (column == 5) right = if (rightPanelAvailable) resultFocus else FocusRequester.Cancel
                            }, centered = true) {
                            if (keyword.isNotEmpty()) state.edit(letter.toString())
                            else if (state.query.length < 100) state.edit(state.query + letter)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().drawBehind {
                drawLine(Color.White.copy(alpha = .09f), Offset.Zero, Offset(size.width, 0f), 1f)
            }.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SearchKey("退格", Modifier.weight(1f).focusRequester(deleteFocus).focusProperties {
                    up = characterFocus.getValue('5')
                    right = clearInputFocus
                }, centered = true, icon = R.drawable.ic_search_backspace, action = true) {
                    state.edit(state.query.dropLast(1))
                }
                SearchKey("清空", Modifier.weight(1f).focusRequester(clearInputFocus).focusProperties {
                    up = characterFocus.getValue('7')
                    left = deleteFocus
                    right = phoneFocus
                }, centered = true, icon = R.drawable.ic_search_clear, action = true) { state.edit("") }
                SearchKey("手机搜索", Modifier.weight(1.5f).focusRequester(phoneFocus)
                    .onFocusChanged { if (it.isFocused) state.keyboardExit = null }
                    .focusProperties {
                        up = characterFocus.getValue('9')
                        left = clearInputFocus
                        right = if (rightPanelAvailable) resultFocus else FocusRequester.Cancel
                    }, centered = true, icon = R.drawable.ic_search_phone, action = true) { phoneOpen = true }
            }
        }
        Column(Modifier.fillMaxSize().padding(start = if (expanded) 0.dp else 379.dp)
            .graphicsLayer {
                val blend = 1f - kotlin.math.abs(2f * progress.value - 1f)
                alpha = 1f - .90f * blend
                translationX = (if (expanded) 12.dp else (-12).dp).toPx() * blend
            }.focusGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (keyword.isEmpty()) {
                if (input.isEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("最近搜索", Modifier.weight(1f), fontSize = PrologueTokens.SectionTitle,
                            fontWeight = FontWeight.SemiBold, color = Color.White)
                        if (recent.isNotEmpty()) {
                            MistButton({ clearHistory = true }, Modifier.focusRequester(clearHistoryFocus).focusProperties {
                                left = keyboardFocus
                                up = headerFocus
                                down = resultFocus
                            }, height = 32.dp, containerColor = PrologueTokens.Surface) {
                                Text("清空历史", fontSize = PrologueTokens.Caption)
                            }
                        }
                    }
                    if (recent.isEmpty()) {
                        TvFeedback("输入关键词开始搜索")
                    } else {
                        SearchTags(recent, resultFocus, keyboardFocus, clearHistoryFocus, ::submit)
                    }
                } else {
                    Text(if (loadingTitles) "正在查找片名…" else if (suggestions.isEmpty()) "暂无联想片名" else "选择片名",
                        fontSize = PrologueTokens.SectionTitle, fontWeight = FontWeight.SemiBold, color = Color.White)
                    if (!loadingTitles) {
                        val restoreFocus = remember { FocusRequester() }
                        val options = suggestions + input
                        LaunchedEffect(restoreSuggestion) {
                            val previous = restoreSuggestion ?: return@LaunchedEffect
                            withFrameNanos { }
                            if (previous in options) restoreFocus.requestFocus() else resultFocus.requestFocus()
                            restoreSuggestion = null
                        }
                        Column(Modifier.padding(top = 10.dp).widthIn(max = 455.dp)
                            .onFocusChanged { choosingTitle = it.hasFocus }.focusGroup()
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                            options.forEachIndexed { index, value ->
                                var entry = if (index == 0) Modifier.focusRequester(resultFocus) else Modifier
                                if (value == restoreSuggestion) entry = entry.focusRequester(restoreFocus)
                                val directSearch = index == options.lastIndex
                                Surface(onClick = { submit(value) }, modifier = entry.fillMaxWidth()
                                    .then(if (directSearch && suggestions.isNotEmpty()) Modifier.padding(top = 10.dp) else Modifier)
                                    .height(tvRow(if (directSearch) 46.dp else 61.dp))
                                    .then(if (directSearch) Modifier else Modifier.groupDivider()).focusProperties {
                                    left = returnToKeyboard
                                    if (index == 0) up = headerFocus
                                    if (index == options.lastIndex) down = FocusRequester.Cancel
                                }, shape = ClickableSurfaceDefaults.shape(PrologueTokens.ControlShape),
                                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                                    colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent,
                                        focusedContainerColor = Color(0xFF353639), pressedContainerColor = Color(0xFF454649))) {
                                    Row(Modifier.fillMaxSize().padding(start = 14.dp, end = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (directSearch) "直接搜索「$input」" else value,
                                            Modifier.weight(1f), color = if (directSearch) PrologueTokens.TextSecondary else PrologueTokens.TextPrimary,
                                            fontSize = tvControlText(if (directSearch) 14.5.sp else 17.5.sp),
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Icon(painterResource(R.drawable.ic_panel_chevron), null,
                                            Modifier.size(tvIcon(13.dp)), tint = PrologueTokens.TextMuted)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val count = state.results.size
                val message = when {
                    sites.isEmpty() -> "当前影视源没有可搜索的站点"
                    !state.finished && count == 0 -> "正在搜索… ${state.completed}/${sites.size}"
                    !state.finished -> "已找到 ${count} 个结果 · 搜索中"
                    allFailed -> "搜索失败"
                    count == 0 && state.failures > 0 -> "部分站点未响应，未找到相关资源"
                    count == 0 -> "未找到相关资源"
                    state.failures > 0 -> "共 ${count} 个结果 · ${state.failures} 个站点未完成"
                    else -> "共 ${count} 个结果"
                }
                Row(Modifier.fillMaxWidth().height(tvRow(42.dp)), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (browsing) {
                        Surface(onClick = ::returnToSearch,
                            modifier = Modifier.size(40.dp).focusRequester(backFocus)
                                .onFocusChanged { searchFocus.update(SearchFocus.BACK, it.isFocused) }
                                .focusProperties {
                                up = headerFocus
                                down = if (count > 0 || retryIncomplete) resultFocus else FocusRequester.Cancel
                            },
                            shape = ClickableSurfaceDefaults.shape(CircleShape),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = Color.Transparent, contentColor = PrologueTokens.TextSecondary,
                                focusedContainerColor = Color.Transparent, focusedContentColor = Color.White,
                                pressedContainerColor = Color.White.copy(alpha = .24f), pressedContentColor = Color.White,
                            )) {
                            val backSelected = searchFocus.owner == SearchFocus.BACK
                            Box(Modifier.fillMaxSize().background(
                                if (backSelected) Color.White.copy(alpha = .16f) else Color.Transparent, CircleShape),
                                contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_action_back), "返回搜索", Modifier.size(32.dp),
                                    tint = if (backSelected) Color.White else PrologueTokens.TextSecondary)
                            }
                        }
                        Text(keyword, Modifier.widthIn(max = 420.dp), color = Color.White,
                            fontSize = PrologueTokens.PageTitle, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (count > 0 || !state.finished) {
                        Text(message, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Body)
                    }
                }
                if (count == 0 && state.finished) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            TvFeedback(message)
                            if (retryIncomplete) {
                                MistButton({ submit(keyword, record = false) }, Modifier.focusRequester(resultFocus).focusProperties {
                                    left = keyboardFocus
                                    up = headerFocus
                                }, height = 34.dp) {
                                    Text("重试搜索", fontSize = PrologueTokens.Body)
                                }
                            }
                        }
                    }
                }
                if (state.relatedTitles.isNotEmpty()) {
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.relatedTitles, key = { it }) { title ->
                            SearchKey(title, Modifier.widthIn(max = 180.dp).focusProperties {
                                up = if (browsing && count > 0) backFocus else headerFocus
                            }) { submit(title) }
                        }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val gap = 16.dp
                    val inset = 4.dp
                    // Reserve ten full-width title characters at the current interface scale.
                    val titleWidth = with(LocalDensity.current) { PrologueTokens.FilmTitle.toDp() * 10 }
                    val minCardWidth = SearchCardInsets + titleWidth
                    val columns = ((maxWidth - inset * 2 + gap) / (minCardWidth + gap)).toInt().coerceIn(1, 6)
                    val results = state.results
                    val preferredKey = state.lastFocusedResult
                    val preferredIndex = remember(results, preferredKey) {
                        results.indexOfFirst { it.key == preferredKey }
                    }
                    val cardWidth = (maxWidth - inset * 2 - gap * (columns - 1)) / columns
                    val compact = cardWidth - SearchCardInsets < titleWidth * 1.2f
                    // Keep the last result visible when the keyboard reduces the column count.
                    LaunchedEffect(grid, expanded) {
                        if (!expanded && preferredIndex >= 0) grid.scrollToItem(preferredIndex)
                    }
                    val entryKey by remember(grid, preferredKey) {
                        derivedStateOf {
                            val visible = grid.layoutInfo.visibleItemsInfo
                            when {
                                visible.any { it.key == preferredKey } -> preferredKey
                                else -> visible.firstOrNull()?.key as? String ?: state.results.firstOrNull()?.key
                            }
                        }
                    }
                    if (state.results.isNotEmpty()) {
                        PrefetchGridPosters(grid, SearchPosterWidth, state.results.size, columns, 320) { state.results.getOrNull(it)?.film }
                    }
                    val gridFocus = rememberGridFocus(grid, columns, state.results.size, keepFocusOnReflow = true)
                    LazyVerticalGrid(GridCells.Fixed(columns), state = grid,
                        modifier = with(gridFocus) { Modifier.fillMaxSize().onFocusChanged {
                            if (it.hasFocus) {
                                state.lockResultOrder()
                                browsing = true
                            }
                        }
                            .focusGroup().gridKeys() },
                        contentPadding = PaddingValues(inset),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(results, key = { _, result -> result.key }) { index, result ->
                            val direction = Modifier.focusProperties {
                                if (index % columns == 0) left = returnToKeyboard
                                if (index % columns == columns - 1 || index == results.lastIndex) right = FocusRequester.Cancel
                                if (index < columns && state.relatedTitles.isEmpty()) up = if (browsing) backFocus else headerFocus
                            }
                            val card = remember { BringIntoViewRequester() }
                            val focused by remember(searchFocus, result.key) {
                                derivedStateOf { searchFocus.owner == result.key }
                            }
                            // The top bar returns to the same visible result without reopening the keyboard.
                            val entry = (if (result.key == entryKey) direction.focusRequester(resultFocus)
                                .then(if (headerReturnsToGrid) Modifier.focusRequester(queryFocus) else Modifier)
                                else direction)
                                .onFocusChanged {
                                    searchFocus.update(result.key, it.isFocused)
                                    if (it.isFocused) state.lastFocusedResult = result.key
                                }
                            LaunchedEffect(focused, columns) {
                                if (focused) {
                                    withFrameNanos { }
                                    card.bringIntoView()
                                }
                            }
                            val focus = gridFocus.item(entry, index, index == target) {
                                focusRestored()
                            }
                            SearchResultCard(result, state, tmdb, focus.bringIntoViewRequester(card), focused, compact) {
                                if (result.alternates.isEmpty()) open(result, index)
                                else providerPicker = result to index
                            }
                        }
                    }
                }
            }
        }
    }
    providerPicker?.let { (picked, index) ->
        val variants = state.results.firstOrNull { it.key == picked.key }?.variants() ?: picked.variants()
        SettingsPicker("选择片源", variants.map { variant -> variant.site.name + " · " + variant.film.title },
            selected = 0, close = { providerPicker = null }) { choice ->
            variants.getOrNull(choice)?.let { open(it, index) }
        }
    }
    if (clearHistory) SettingsConfirmation("清空搜索历史？", "将删除本机保存的搜索词", "清空",
        close = { clearHistory = false }) {
        saveHistory(emptyList())
        keyboardFocus.requestFocus()
    }

}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchTags(
    titles: List<String>, entry: FocusRequester, keyboard: FocusRequester, header: FocusRequester?,
    submit: (String) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        titles.forEachIndexed { index, title ->
            key(title) {
                val first = if (index == 0) Modifier.focusRequester(entry).focusProperties {
                    left = keyboard
                    if (header != null) up = header
                } else Modifier
                MistButton({ submit(title) }, first.widthIn(max = 290.dp), height = 34.dp,
                    containerColor = PrologueTokens.Surface, padding = PaddingValues(horizontal = 14.dp)) {
                    Text(title, fontSize = PrologueTokens.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val SearchPosterWidth = 60.dp
private val SearchPosterHeight = SearchPosterWidth * 1.5f
private val SearchCardPadding = 10.dp
private val SearchPosterGap = 10.dp
private val SearchTextEnd = 6.dp
private val SearchCardInsets = SearchCardPadding * 2 + SearchPosterWidth + SearchPosterGap + SearchTextEnd
private val searchPosterShape = RoundedCornerShape(7.dp)
private val sourceDecorations = Regex("""[\x{1F000}-\x{1FAFF}\u2600-\u27BF\uFE0F\u200D\u20E3]""")
private val sourceSuffix = Regex("""(?i)\s*[|｜┃│·]\s*(?:4K|8K|UHD|HD|1080P|秒播|直连|高清|超清)$""")
internal val episodeStatus = Regex("""(?:更新至|更新到|已更新至|全|第)?\s*\d+\s*(?:集|期|话)(?:全|完结)?|已完结|已完結|完结|完結|已完播|连载中|更新中|大结局""")
private val hanTitle = Regex("""[一-鿿]""")

// Cosmetic labels only. The provider key and original film continue into detail and playback.
internal fun sourceLabel(site: Site): String {
    val plain = sourceDecorations.replace(site.name, "").trim(' ', '|', '｜', '┃', '│', '·')
    return sourceSuffix.replace(plain, "").trim().ifBlank { "站点 ${site.index + 1}" }
}

private val titlePrefix = Regex("""^(?:【(?:国剧|国产剧|电视剧|电影|综艺|动漫)】|豆瓣评分\s*\d+(?:\.\d+)?\s+|大陆\s+电视剧\s+|[A-Z]\s+(?=[一-鿿]))\s*""")
private val releaseDetails = Regex("""(?i)\s+(?:2160p|1080p|web[ .-]?dl|bluray|h[.]?26[45])\b.*$""")
private val sizeSuffix = Regex("""(?i)\s*【\d+(?:\.\d+)?\s*(?:G|GB|MB)】$""")

internal fun Film.searchDisplayTitle(): String {
    val clean = title.replace(titlePrefix, "").replace(sizeSuffix, "").replace(releaseDetails, "")
        .trim().ifBlank { title }
    if (hanTitle.containsMatchIn(clean)) return clean
    val season = parseMatchTitle(title).season
    val alias = searchNames.firstOrNull {
        hanTitle.containsMatchIn(it) && (parseMatchTitle(it).season?.let { n -> n == season } ?: true)
    } ?: return clean
    return if (season != null && parseMatchTitle(alias).season == null) "$alias 第${season}季" else alias
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SearchResultCard(
    result: SourceSearchResult, state: SourceSearchState, tmdb: TmdbArtwork,
    modifier: Modifier, focused: Boolean, compact: Boolean, open: () -> Unit,
) {
    val film = result.film
    val title = film.title
    val metadata = remember(film, compact) {
        val year = matchYear.find(film.year)?.value
        val status = film.remarks?.let { episodeStatus.find(it)?.value?.trim() }
        if (compact && status != null) status else listOfNotNull(year, status).joinToString(" · ")
    }
    val subtitle = remember(result.site, result.alternates, metadata) {
        val providers = result.variants().distinctBy { it.site.index }.size
        val source = if (providers > 1) "${result.site.name} 等 ${providers} 个站点" else result.site.name
        listOf(source, metadata).filter { it.isNotBlank() }.joinToString(" · ")
    }
    val shape = PrologueTokens.CardShape
    val sourceLine = PrologueTokens.Body * 1.4f
    val height = with(LocalDensity.current) {
        maxOf(SearchPosterHeight + 12.dp, PrologueTokens.FilmTitleLine.toDp() + sourceLine.toDp() + 19.dp)
    }
    val emphasis = animateFloatAsState(if (focused) 1f else 0f,
        if (focused) TvMotion.focus(true) else androidx.compose.animation.core.snap(), label = "search highlight")
    Surface(
        onClick = open,
        modifier = modifier.fillMaxWidth().height(height).groupDivider(),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, focusedContainerColor = Color.Transparent,
            pressedContainerColor = Color(0xFF38393B),
        ),
    ) {
        // Draw the glow inside the clipped surface so focus never consumes layout space.
        Box(Modifier.matchParentSize().graphicsLayer { alpha = emphasis.value }.drawWithCache {
            val glow = Brush.horizontalGradient(listOf(Color(0xFF414347), Color(0xFF353639)))
            onDrawBehind { drawRect(glow) }
        })
        Row(Modifier.fillMaxSize().padding(horizontal = SearchCardPadding),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(SearchPosterGap)) {
            Box(Modifier.size(SearchPosterWidth, SearchPosterHeight).clip(searchPosterShape)) {
                SearchResultPoster(film, state, tmdb, useMonogram = true)
            }
            Column(Modifier.weight(1f).padding(end = SearchTextEnd), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                var scrolling by remember(title, focused) { mutableStateOf(false) }
                if (focused) LaunchedEffect(title) {
                    delay(600)
                    scrolling = true
                }
                Text(title, Modifier.fillMaxWidth().then(
                    if (scrolling) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 0)
                    else Modifier
                ), fontSize = PrologueTokens.FilmTitle, lineHeight = PrologueTokens.FilmTitleLine,
                    fontWeight = FontWeight.SemiBold, color = if (focused) Color.White else PrologueTokens.TextPrimary,
                    maxLines = 1, softWrap = false,
                    overflow = if (scrolling) TextOverflow.Clip else TextOverflow.Ellipsis)
                if (subtitle.isNotEmpty()) {
                    Text(subtitle, modifier = if (scrolling) Modifier.basicMarquee(iterations = Int.MAX_VALUE,
                        initialDelayMillis = 350) else Modifier, color = if (focused) Color(0xFFE6E9EF) else Color(0xFFC4C9D2),
                        fontSize = PrologueTokens.Body, lineHeight = sourceLine,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun SearchResultPoster(film: Film, state: SourceSearchState, tmdb: TmdbArtwork, useMonogram: Boolean = false) {
    val size = 320
    val cached = remember(film, state, tmdb.credentialRevision) { state.cachedPoster(film, tmdb, size) }
    val rapid = LocalRapidNavigation.current.value
    val artwork by key(film, tmdb.credentialRevision) {
        produceState<PosterArtwork>(cached?.let { PosterArtwork.Image(it) } ?: PosterArtwork.Loading, rapid) {
            if (rapid || value is PosterArtwork.Image) return@produceState
            val source = cached ?: ArtworkCache.load(film.poster, size)?.takeIf { it.height > it.width }
            val bitmap = source ?: run {
                delay(180)
                state.poster(film, tmdb)
            }?.let { image ->
                ArtworkCache.loadTmdb(image, size)?.also {
                    if (dev.prologue.BuildConfig.DEBUG) Log.d("PrologueSearchPoster", "fallback ${image.path}")
                }
            }
            value = bitmap?.let { PosterArtwork.Image(it) } ?: PosterArtwork.Missing
        }
    }
    when (artwork) {
        PosterArtwork.Loading, PosterArtwork.Missing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (!useMonogram) {
                if (artwork is PosterArtwork.Loading) {
                    Spacer(Modifier.fillMaxSize().background(Color(0xFF1C2028)))
                } else {
                    Icon(painterResource(R.drawable.ic_search_movie), null, Modifier.size(27.dp),
                        tint = PrologueTokens.TextSecondary.copy(alpha = .30f))
                }
                return@Box
            }
            val initial = remember(film.title) {
                film.title.firstOrNull { it.isLetterOrDigit() }?.toString() ?: "·"
            }
            Box(Modifier.fillMaxSize().background(Color(0xFF202326)), contentAlignment = Alignment.Center) {
                Text(initial, color = Color(0xFFAAB2BF), fontSize = PrologueTokens.SectionTitle, maxLines = 1)
            }
        }
        is PosterArtwork.Image -> Unit
    }
    val bitmap = (artwork as? PosterArtwork.Image)?.bitmap
    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
}

private sealed interface PosterArtwork {
    data object Loading : PosterArtwork
    data object Missing : PosterArtwork
    data class Image(val bitmap: android.graphics.Bitmap) : PosterArtwork
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun SearchKey(
    label: String, modifier: Modifier = Modifier, centered: Boolean = false,
    icon: Int? = null, action: Boolean = false,
    background: Color = Color.Transparent,
    onClick: () -> Unit,
) {
    MistButton(onClick, modifier, height = PrologueTokens.SearchKey.Height,
        shape = PrologueTokens.ControlShape, padding = PaddingValues(horizontal = if (action) 3.dp else 8.dp),
        containerColor = background, fillContentWidth = action) {
        if (action) {
            if (icon != null) {
                Icon(painterResource(icon), null, Modifier.size(tvIcon(18.dp)))
                Spacer(Modifier.width(tvGap(6.dp)))
            }
            Text(label, fontSize = tvControlText(15.5.sp), maxLines = 1, softWrap = false)
        } else if (centered) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(label, fontSize = tvControlText(19.sp), fontWeight = FontWeight.Medium, maxLines = 1)
            }
        } else {
            Text(label, fontSize = tvControlText(PrologueTokens.Body), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val suggestionClient = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()

private suspend fun suggestTitles(input: String): List<String>? {
    val url = requireNotNull(HttpUrl.parse(
        "https://tv.aiseet.atianqi.com/i-tvbin/qtv_video/search/get_search_smart_box"
    )).newBuilder()
        .addQueryParameter("format", "json")
        .addQueryParameter("page_num", "0")
        .addQueryParameter("page_size", "12")
        .addQueryParameter("key", input.lowercase(Locale.ROOT))
        .build()
    return suggestionClient.newCall(Request.Builder().url(url).build()).readOrNull { response ->
        val body = response.body() ?: return@readOrNull null
        if (body.source().request(256L * 1024 + 1)) return@readOrNull null
        val groups = JSONObject(body.string()).getJSONObject("data")
            .getJSONObject("search_data").optJSONArray("vecGroupData")
        buildList {
            for (group in 0 until (groups?.length() ?: 0)) {
                val entries = groups?.optJSONObject(group)?.optJSONArray("group_data") ?: continue
                for (index in 0 until entries.length()) {
                    val title = entries.optJSONObject(index)?.optJSONObject("dtReportInfo")
                        ?.optJSONObject("reportData")?.optString("keyword_txt")?.trim()
                    if (!title.isNullOrBlank()) add(title)
                }
            }
        }.distinct().take(12)
    }
}

@Composable
private fun PhoneSearchDialog(close: () -> Unit, search: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val phone = remember(context) { dev.prologue.PhoneSource(context.applicationContext) }
    val onSearch by rememberUpdatedState(search)
    DisposableEffect(phone) { onDispose { phone.close() } }
    InterfaceDialog(onDismissRequest = close) {
        Column(Modifier.width(PrologueTokens.Panels.CompactWidth).panelSurface().padding(tvGap(PrologueTokens.Panels.Inset)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PrologueTokens.Panels.SectionGap)) {
            Text("手机搜索", color = Color.White, fontSize = PrologueTokens.SectionTitle, fontWeight = FontWeight.SemiBold)
            androidx.compose.ui.viewinterop.AndroidView(factory = { ctx ->
                val qr = android.widget.ImageView(ctx).apply { contentDescription = "手机搜索二维码" }
                val hint = android.widget.TextView(ctx).apply {
                    text = "正在生成二维码…"
                    gravity = android.view.Gravity.CENTER
                    setTextColor(android.graphics.Color.LTGRAY)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                }
                android.widget.LinearLayout(ctx).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    gravity = android.view.Gravity.CENTER_HORIZONTAL
                    val edge = (192 * resources.displayMetrics.density).toInt()
                    addView(qr, edge, edge)
                    addView(hint, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = edge / 14 })
                    phone.open(qr, hint, search = true) { onSearch(it) }
                }
            }, modifier = Modifier.width(330.dp))
            val exit = remember { FocusRequester() }
            MistButton(close, Modifier.focusRequester(exit)) { Text("关闭", fontSize = PrologueTokens.Body) }
            LaunchedEffect(Unit) { exit.requestFocus() }
        }
    }
}
