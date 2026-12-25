package dev.prologue.ui

import android.content.SharedPreferences
import android.os.SystemClock
import android.util.LruCache
import android.util.Log
import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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

internal data class SourceSearchResult(val site: Site, val film: Film) {
    val key get() = "${site.index}:${film.id}"
}

internal class SourceSearchState {
    var query by mutableStateOf("")
        private set
    var submitted by mutableStateOf("")
        private set
    var relatedTitles by mutableStateOf(emptyList<String>())
    private data class Cached(val films: List<Film>, val at: Long)
    private val cache = LruCache<Pair<Site, String>, Cached>(48)
    private val permits = Semaphore(3)

    var results by mutableStateOf(emptyList<SourceSearchResult>())
    var completed by mutableIntStateOf(0)
    var failures by mutableIntStateOf(0)
    var finished by mutableStateOf(false)
    var grid by mutableStateOf(LazyGridState())
    var browsing by mutableStateOf(false)
    var preserveResultOrder = false
    var lastFocusedResult: String? = null
    private data class PosterMatch(val image: TmdbImage?, val expiresAt: Long)
    private val posterMatches = LruCache<Pair<Int, BackdropQuery>, PosterMatch>(100)
    private val posterPermits = Semaphore(2)
    private val posterLocks = List(8) { Mutex() }

    suspend fun poster(film: Film, tmdb: TmdbArtwork): TmdbImage? {
        val query = film.artworkQuery
        val title = parseMatchTitle(query.title)
        val key = tmdb.credentialRevision to query.copy(
            title = "${title.key}:${title.season}:${title.taggedYear}", genre = "",
        )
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
        if (value == query) return
        if (value.trim() != query.trim()) {
            submitted = ""
            reset()
        }
        query = value
    }

    fun submit(value: String) {
        val title = value.trim()
        if (title.isEmpty()) return
        query = title
        submitted = title
        reset()
    }

    suspend fun find(site: Site, keyword: String, search: suspend (Site, String) -> List<Film>): List<Film> =
        permits.withPermit {
            val key = site to keyword
            val cached = cache.get(key)
            if (cached != null && SystemClock.elapsedRealtime() - cached.at <
                if (cached.films.isEmpty()) 45_000L else 300_000L
            ) return@withPermit cached.films
            search(site, keyword).also {
                currentCoroutineContext().ensureActive()
                cache.put(key, Cached(it, SystemClock.elapsedRealtime()))
            }
        }

    private fun reset() {
        results = emptyList()
        completed = 0
        failures = 0
        finished = false
        browsing = false
        preserveResultOrder = false
        lastFocusedResult = null
        grid = LazyGridState()
    }
}

@Composable
internal fun RunSourceSearch(
    state: SourceSearchState,
    sites: List<Site>,
    search: suspend (Site, String) -> List<Film>,
) {
    val keyword = state.submitted
    val grid = state.grid
    val currentSearch = rememberUpdatedState(search)
    LaunchedEffect(state, keyword, sites, grid) {
        if (keyword.isEmpty() || state.finished) return@LaunchedEffect
        val searchSite = currentSearch.value
        state.completed = 0
        state.failures = 0
        val query = withContext(Dispatchers.Default) { SearchQuery(keyword) }
        val batches = Channel<Pair<Site, List<Film>?>>(Channel.BUFFERED)
        val received = state.results.groupBy({ it.site }, { it.film }).toMutableMap()
        coroutineScope {
            for (site in sites) launch {
                val films = try {
                    val matches = mutableListOf<Film>()
                    for (request in query.requests) {
                        matches += state.find(site, request, searchSite)
                        if (matches.any(query::satisfies)) break
                    }
                    matches
                } catch (error: Exception) {
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    Log.w("PrologueSearch", "site=${site.index} failed: ${error.javaClass.simpleName}")
                    null
                }
                batches.send(site to films)
            }
            repeat(sites.size) {
                val (site, films) = batches.receive()
                if (state.grid !== grid) return@repeat
                state.completed++
                if (dev.prologue.BuildConfig.DEBUG) Log.d("PrologueSearch", "completed=${state.completed}/${sites.size}")
                if (films == null) {
                    state.failures++
                } else if (films.isNotEmpty()) {
                    received[site] = films
                    val ranked = withContext(Dispatchers.Default) {
                        val candidates = sites.flatMap { target ->
                            received[target].orEmpty().map { SourceSearchResult(target, it) }
                        }
                        query.rank(candidates)
                    }
                    if (state.grid === grid) {
                        state.results = if (state.preserveResultOrder) {
                            val shown = state.results.mapTo(hashSetOf()) { it.key }
                            state.results + ranked.filterNot { it.key in shown }
                        } else ranked
                    }
                }
            }
        }
        batches.close()
        if (state.grid === grid) state.finished = true
    }

}

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun SourceSearchScreen(
    state: SourceSearchState,
    tmdb: TmdbArtwork,
    sites: List<Site>,
    history: SharedPreferences,
    tabFocus: FocusRequester,
    queryFocus: FocusRequester,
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
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(input, keyword) {
        if (input.isBlank() || keyword.isNotEmpty()) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(300)
        val titles = suggestTitles(input).orEmpty()
        ensureActive()
        suggestions = titles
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
    val characters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    val characterFocus = remember { characters.associateWith { FocusRequester() } }
    val resultFocus = remember { FocusRequester() }
    val deleteFocus = remember { FocusRequester() }
    val submitFocus = remember { FocusRequester() }
    val clearInputFocus = remember { FocusRequester() }
    val clearHistoryFocus = remember { FocusRequester() }
    var clearHistory by remember { mutableStateOf(false) }
    var editingWithIme by remember { mutableStateOf(false) }
    val ime = LocalSoftwareKeyboardController.current
    val inputView = LocalView.current
    fun closeIme() {
        editingWithIme = false
        ime?.hide()
    }
    BackHandler(enabled = editingWithIme) { closeIme() }
    LaunchedEffect(editingWithIme, inputView) {
        if (!editingWithIme) return@LaunchedEffect
        withFrameNanos { }
        ime?.show()
        var shown = false
        while (true) {
            delay(80)
            val visible = ViewCompat.getRootWindowInsets(inputView)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            if (shown && !visible) {
                editingWithIme = false
                break
            }
            shown = shown || visible
        }
    }
    val browsing = state.browsing || target != null
    // Keep a single keyed grid. Fade down around the column change so items
    // never travel through other rows or render on top of each other.
    val reflow = animateFloatAsState(if (browsing) 1f else 0f,
        tween(280, easing = FastOutSlowInEasing), label = "search grid reflow")
    val fullWidth by remember { derivedStateOf { reflow.value >= .5f } }
    val showKeys = !browsing && !fullWidth && !editingWithIme
    val allFailed = state.finished && sites.isNotEmpty() && state.failures == sites.size
    val rightPanelAvailable = state.results.isNotEmpty() || keyword.isEmpty() &&
        (if (input.isNotEmpty()) suggestions.isNotEmpty() else recent.isNotEmpty()) || allFailed
    fun submit(value: String, record: Boolean = true) {
        val title = value.trim()
        if (title.isEmpty()) return
        closeIme()
        queryFocus.requestFocus()
        if (record) saveHistory((listOf(title) + recent).distinctBy { it.lowercase(Locale.ROOT) }.take(20))
        if (record) onSubmit()
        state.submit(title)
    }
    Box(
        Modifier.fillMaxSize().background(PrologueTokens.Background).padding(horizontal = PrologueTokens.Space40, vertical = 14.dp),
    ) {
        Column(Modifier.width(274.dp).focusGroup(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            var fieldFocused by remember { mutableStateOf(false) }
            var clearFocused by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().height(42.dp)
                .background(if (fieldFocused) Color(0xFF353A43) else PrologueTokens.Surface, PrologueTokens.ControlShape),
                verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    state.query, { state.edit(it.take(100)) },
                    modifier = Modifier.weight(1f).focusRequester(queryFocus).focusProperties {
                        up = tabFocus
                        down = if (browsing) FocusRequester.Cancel else keyboardFocus
                        right = when {
                            state.query.isNotEmpty() -> clearInputFocus
                            rightPanelAvailable -> resultFocus
                            else -> FocusRequester.Cancel
                        }
                    }.onFocusChanged {
                        fieldFocused = it.isFocused
                        if (it.isFocused) state.browsing = false
                        else if (editingWithIme) {
                            editingWithIme = false
                            ime?.hide()
                        }
                    }.onPreviewKeyEvent {
                        val event = it.nativeKeyEvent
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                if (event.action == KeyEvent.ACTION_DOWN) {
                                    when (event.keyCode) {
                                        KeyEvent.KEYCODE_DPAD_UP -> tabFocus.requestFocus()
                                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                                            if (editingWithIme) closeIme()
                                            if (browsing && rightPanelAvailable) resultFocus.requestFocus()
                                            else if (showKeys) keyboardFocus.requestFocus()
                                        }
                                        KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                                            state.query.isNotEmpty() -> clearInputFocus.requestFocus()
                                            rightPanelAvailable -> resultFocus.requestFocus()
                                            else -> Unit
                                        }
                                    }
                                }
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                                if (event.action == KeyEvent.ACTION_UP) {
                                    if (editingWithIme) ime?.show() else editingWithIme = true
                                }
                                true
                            }
                            else -> false
                        }
                    }.padding(start = 12.dp, end = 4.dp),
                    readOnly = !editingWithIme,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (state.query.isNotBlank()) submit(state.query) else closeIme()
                    }),
                    textStyle = TextStyle(color = PrologueTokens.TextPrimary, fontSize = PrologueTokens.Body),
                    cursorBrush = SolidColor(PrologueTokens.TextPrimary),
                    decorationBox = { inputField ->
                        Box {
                            if (state.query.isEmpty()) Text("输入片名或拼音首字母", color = PrologueTokens.TextSecondary,
                                fontSize = PrologueTokens.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            inputField()
                        }
                    },
                )
                if (state.query.isNotEmpty()) {
                    Box(Modifier.size(35.dp, 32.dp).clip(PrologueTokens.ControlShape)
                        .background(if (clearFocused) Color.White.copy(alpha = .12f) else Color.Transparent)
                        .focusRequester(clearInputFocus).focusProperties {
                            left = queryFocus
                            up = tabFocus
                            down = if (showKeys) keyboardFocus else queryFocus
                            right = if (rightPanelAvailable) resultFocus else FocusRequester.Cancel
                        }.onFocusChanged { clearFocused = it.isFocused }
                        .clickable {
                            closeIme()
                            queryFocus.requestFocus()
                            state.edit("")
                        }, contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_search_clear), "清空输入", Modifier.size(14.dp),
                            tint = if (clearFocused) Color.White else PrologueTokens.TextSecondary.copy(alpha = .75f))
                    }
                }
            }
            AnimatedVisibility(
                visible = showKeys,
                modifier = Modifier.graphicsLayer { alpha = (1f - reflow.value * 2.5f).coerceIn(0f, 1f) },
                enter = fadeIn(tween(250)) + slideInVertically(tween(280, easing = FastOutSlowInEasing)) { -16 },
                exit = fadeOut(tween(if (editingWithIme) 90 else 230)) +
                    slideOutVertically(tween(280, easing = FastOutSlowInEasing)) { -16 },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    characters.chunked(6).forEachIndexed { row, letters ->
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            letters.forEachIndexed { column, letter ->
                                val requester = if (letter == 'A') keyboardFocus else characterFocus.getValue(letter)
                                SearchKey(letter.toString(), Modifier.weight(1f).focusRequester(requester)
                                    .focusProperties {
                                        canFocus = showKeys
                                        if (row == 0) up = queryFocus
                                        if (row == 5) down = when {
                                            state.query.isNotEmpty() && (column < 2 || input.isEmpty()) -> deleteFocus
                                            input.isNotEmpty() -> submitFocus
                                            else -> FocusRequester.Cancel
                                        }
                                        if (column == 5) right = when {
                                            keyword.isEmpty() && rightPanelAvailable -> FocusRequester.Default
                                            rightPanelAvailable -> resultFocus
                                            else -> FocusRequester.Cancel
                                        }
                                    }, centered = true) {
                                    if (state.query.length < 100) state.edit(state.query + letter)
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MistButton({
                            if (state.query.length == 1) queryFocus.requestFocus()
                            state.edit(state.query.dropLast(1))
                        }, Modifier.weight(2f).focusRequester(deleteFocus).focusProperties {
                            canFocus = showKeys
                            up = characterFocus.getValue('5')
                            right = if (input.isNotEmpty()) submitFocus else FocusRequester.Cancel
                        }, enabled = state.query.isNotEmpty(), containerColor = Color(0xFF272B32), height = 38.dp) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_search_backspace), "删除", Modifier.size(19.dp))
                            }
                        }
                        MistButton({ submit(input) }, Modifier.weight(4f).focusRequester(submitFocus).focusProperties {
                            canFocus = showKeys
                            up = characterFocus.getValue('8')
                            left = deleteFocus
                            right = if (rightPanelAvailable) resultFocus else FocusRequester.Cancel
                        }, role = MistRole.Primary, height = 38.dp, enabled = input.isNotEmpty(),
                            containerColor = Color(0xFF535B68)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(painterResource(R.drawable.ic_action_search), null, Modifier.size(15.dp))
                                Text("搜索", fontSize = PrologueTokens.Body, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(start = if (fullWidth) 0.dp else 304.dp).focusGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (keyword.isEmpty()) {
                if (input.isEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("最近搜索", Modifier.weight(1f), fontSize = PrologueTokens.SectionTitle,
                            fontWeight = FontWeight.SemiBold, color = Color.White)
                        if (recent.isNotEmpty()) {
                            MistButton({ clearHistory = true }, Modifier.focusRequester(clearHistoryFocus).focusProperties {
                                left = keyboardFocus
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
                } else if (suggestions.isNotEmpty()) {
                    Text("搜索建议", fontSize = PrologueTokens.SectionTitle,
                        fontWeight = FontWeight.SemiBold, color = Color.White)
                    SearchTags(suggestions, resultFocus, keyboardFocus, null) { submit(it) }
                }
            } else {
                val count = state.results.size
                val message = when {
                    !state.finished && count == 0 -> "正在搜索…"
                    !state.finished -> "已找到 ${count} 个结果 · 搜索中"
                    allFailed -> "搜索失败"
                    count == 0 -> "未找到相关资源"
                    else -> "共 ${count} 个结果"
                }
                Box(Modifier.fillMaxWidth().height(42.dp), contentAlignment = Alignment.CenterStart) {
                    if (count > 0 || !state.finished) {
                        Text(message, Modifier.padding(start = if (fullWidth) 304.dp else 0.dp),
                            color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Body)
                    }
                }
                if (count == 0 && state.finished) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            TvFeedback(message)
                            if (allFailed) {
                                MistButton({ submit(keyword, record = false) }, Modifier.focusRequester(resultFocus).focusProperties {
                                    left = queryFocus
                                    up = tabFocus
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
                            SearchKey(title, Modifier.widthIn(max = 180.dp)) { submit(title) }
                        }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val columns = if (fullWidth) (maxWidth.value / 135).toInt().coerceIn(4, 6) else 4
                    val gap = 16.dp
                    val width = ((maxWidth - 10.dp - gap * (columns - 1)) / columns).coerceAtLeast(1.dp)
                    val firstVisible = grid.firstVisibleItemIndex.coerceIn(0, state.results.lastIndex.coerceAtLeast(0))
                    val preferredIndex = state.results.indexOfFirst { it.key == state.lastFocusedResult }
                    val entryIndex = if (grid.layoutInfo.visibleItemsInfo.any { it.index == preferredIndex }) {
                        preferredIndex
                    } else firstVisible
                    if (state.results.isNotEmpty()) {
                        PrefetchGridPosters(grid, width, state.results.size, columns, 320) { state.results.getOrNull(it)?.film }
                    }
                    val gridFocus = rememberGridFocus(grid, columns, state.results.size, keepFocusOnReflow = true)
                    LazyVerticalGrid(GridCells.Fixed(columns), state = grid,
                        modifier = with(gridFocus) { Modifier.fillMaxSize().graphicsLayer {
                            val progress = reflow.value
                            val blend = 1f - abs(2f * progress - 1f)
                            alpha = 1f - .87f * blend
                            translationX = (if (fullWidth) 16.dp else (-16).dp).toPx() * blend
                        }.onFocusChanged {
                            if (it.hasFocus) {
                                state.preserveResultOrder = true
                                state.browsing = true
                            }
                        }
                            .focusGroup().gridKeys() },
                        contentPadding = PaddingValues(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        itemsIndexed(state.results, key = { _, result -> result.key }) { index, result ->
                            val direction = Modifier.focusProperties {
                                if (index % columns == 0) left = queryFocus
                                if (index < columns && state.relatedTitles.isEmpty()) up = if (browsing) queryFocus else tabFocus
                            }
                            val card = remember { BringIntoViewRequester() }
                            var focused by remember { mutableStateOf(false) }
                            val entry = (if (index == entryIndex) direction.focusRequester(resultFocus) else direction)
                                .onFocusChanged {
                                    focused = it.isFocused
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
                            Poster(result.film, width, focus.semantics { contentDescription = result.film.title }, rating = null, image = null, showMetadata = false,
                                placement = Modifier.bringIntoViewRequester(card),
                                showPlaceholderTitle = false,
                                posterContent = { SearchResultPoster(result.film, state, tmdb) },
                                supporting = {
                                    val year = matchYear.find(result.film.year)?.value
                                        ?: parseMatchTitle(result.film.title).taggedYear?.toString()
                                    val type = result.film.category.ifBlank { result.film.genre }.ifBlank { null }
                                    val metadata = listOfNotNull(year, type).joinToString(" · ")
                                    if (metadata.isNotEmpty()) {
                                        Text(metadata, color = PrologueTokens.TextSecondary,
                                            fontSize = PrologueTokens.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(result.site.name, color = PrologueTokens.TextSecondary,
                                        fontSize = PrologueTokens.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }) { open(result, index) }
                        }
                    }
                }
            }
        }
    }
    if (clearHistory) SettingsConfirmation("清空搜索历史？", "将删除本机保存的搜索词", "清空",
        close = { clearHistory = false }) {
        saveHistory(emptyList())
        queryFocus.requestFocus()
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

@Composable
private fun SearchResultPoster(film: Film, state: SourceSearchState, tmdb: TmdbArtwork) {
    val size = 320
    val cached = ArtworkCache.memory(film.poster, size)?.takeIf { it.height > it.width }
    val rapid = LocalRapidNavigation.current.value
    val artwork by key(film, tmdb.credentialRevision) {
        produceState<PosterArtwork>(cached?.let { PosterArtwork.Image(it) } ?: PosterArtwork.Loading, rapid) {
            if (rapid || value is PosterArtwork.Image) return@produceState
            val source = cached ?: ArtworkCache.load(film.poster, size)?.takeIf { it.height > it.width }
            val bitmap = source ?: run {
                delay(180)
                state.poster(film, tmdb)
            }?.let { image ->
                ArtworkCache.loadTmdb(image, size, home = true)?.also {
                    if (dev.prologue.BuildConfig.DEBUG) Log.d("PrologueSearchPoster", "fallback ${image.path}")
                }
            }
            value = bitmap?.let { PosterArtwork.Image(it) } ?: PosterArtwork.Missing
        }
    }
    when (artwork) {
        PosterArtwork.Loading -> Spacer(Modifier.fillMaxSize().background(Color(0xFF1C2028)))
        PosterArtwork.Missing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_search_movie), null, Modifier.size(27.dp),
                tint = PrologueTokens.TextSecondary.copy(alpha = .30f))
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
    background: Color = if (centered) Color(0xFF1B1E25) else Color.Transparent,
    onClick: () -> Unit,
) {
    MistButton(onClick, modifier, height = PrologueTokens.SearchKey.Height,
        shape = PrologueTokens.ControlShape, padding = PaddingValues(horizontal = 8.dp),
        containerColor = background) {
        if (centered) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(label, fontSize = PrologueTokens.Body, maxLines = 1)
            }
        } else {
            Text(label, fontSize = PrologueTokens.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
