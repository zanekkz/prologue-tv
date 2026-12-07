package dev.prologue.v2.ui

import android.content.SharedPreferences
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import dev.prologue.v2.matchYear
import dev.prologue.v2.parseMatchTitle
import dev.prologue.v2.model.Film
import dev.prologue.v2.model.Site
import dev.prologue.v2.navigation.rememberGridFocus
import dev.prologue.v2.navigation.pageFocus
import dev.prologue.v2.readOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    var allSites by mutableStateOf(false)
        private set
    private data class Cached(val films: List<Film>, val at: Long)
    private val cache = LruCache<Pair<Site, String>, Cached>(48)
    private val permits = Semaphore(3)

    var results by mutableStateOf(emptyList<SourceSearchResult>())
    var completed by mutableIntStateOf(0)
    var failures by mutableIntStateOf(0)
    var finished by mutableStateOf(false)
    var grid by mutableStateOf(LazyGridState())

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

    fun scope(all: Boolean) {
        if (all == allSites) return
        allSites = all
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
        grid = LazyGridState()
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SourceSearchScreen(
    state: SourceSearchState,
    current: Site?,
    sites: List<Site>,
    history: SharedPreferences,
    tabFocus: FocusRequester,
    returnKey: String?,
    returnIndex: Int?,
    focusRestored: () -> Unit,
    search: suspend (Site, String) -> List<Film>,
    open: (SourceSearchResult, Int) -> Unit,
) {
    var recent by remember(history) {
        mutableStateOf(runCatching {
            val values = JSONArray(history.getString("queries", "[]"))
            List(values.length().coerceAtMost(8)) { values.getString(it) }
                .filter(String::isNotBlank).distinct()
        }.getOrDefault(emptyList()))
    }
    fun saveHistory(values: List<String>) {
        recent = values
        history.edit().putString("queries", JSONArray(values).toString()).apply()
    }
    val input = state.query.trim()
    val keyword = state.submitted
    var suggestions by remember(input, keyword) { mutableStateOf<List<String>?>(null) }
    var suggestionFailed by remember(input, keyword) { mutableStateOf(false) }
    LaunchedEffect(input, keyword) {
        if (input.isBlank() || keyword.isNotEmpty()) return@LaunchedEffect
        delay(350)
        val titles = suggestTitles(input)
        suggestions = titles.orEmpty()
        suggestionFailed = titles == null
    }
    LaunchedEffect(keyword) {
        if (keyword.isNotEmpty()) {
            saveHistory((listOf(keyword) + recent).distinctBy { it.lowercase(Locale.ROOT) }.take(8))
        }
    }
    val targets = if (state.allSites) sites else listOfNotNull(current)
    val grid = state.grid
    var resultsFocused by remember(grid) { mutableStateOf(false) }
    LaunchedEffect(state, keyword, targets, grid) {
        if (keyword.isEmpty() || state.finished) return@LaunchedEffect
        state.completed = 0
        state.failures = 0
        val query = withContext(Dispatchers.Default) { SearchQuery(keyword) }
        val batches = Channel<Pair<Site, List<Film>?>>(Channel.BUFFERED)
        val received = state.results.groupBy({ it.site }, { it.film }).toMutableMap()
        coroutineScope {
            for (site in targets) launch {
                val films = try {
                    val matches = mutableListOf<Film>()
                    for (request in query.requests) {
                        matches += state.find(site, request, search)
                        if (matches.any(query::satisfies)) break
                    }
                    matches
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    null
                }
                batches.send(site to films)
            }
            repeat(targets.size) {
                val (site, films) = batches.receive()
                if (state.grid !== grid) return@repeat
                state.completed++
                if (films == null) {
                    state.failures++
                } else if (films.isNotEmpty()) {
                    received[site] = films
                    val ranked = withContext(Dispatchers.Default) {
                        val candidates = targets.flatMap { target ->
                            received[target].orEmpty().map { SourceSearchResult(target, it) }
                        }
                        query.rank(candidates)
                    }
                    if (state.grid === grid) {
                        state.results = if (resultsFocused || returnIndex != null) {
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

    val restore = returnIndex?.takeIf { state.results.isNotEmpty() }?.let { index ->
        state.results.indexOfFirst { it.key == returnKey }.takeIf { it >= 0 }
            ?: index.coerceIn(state.results.indices)
    }
    val target = restore
    LaunchedEffect(grid, target) {
        if (target != null && grid.layoutInfo.visibleItemsInfo.none { it.index == target }) grid.scrollToItem(target)
    }
    val keyboardFocus = remember { FocusRequester() }
    val resultFocus = remember { FocusRequester() }
    var keyboardEntered by remember { mutableStateOf(restore != null) }
    val defaultFocus = returnIndex == null || restore == null && (state.finished || targets.isEmpty())
    val rightPanelAvailable = state.results.isNotEmpty() || keyword.isEmpty() &&
        (input.isNotEmpty() || recent.isNotEmpty()) || state.finished && state.failures > 0
    fun submit(title: String) {
        if (title.isBlank()) return
        keyboardFocus.requestFocus()
        state.submit(title)
    }
    Row(
        Modifier.fillMaxSize().background(PrologueTokens.Background).padding(horizontal = PrologueTokens.Space40, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(Modifier.width(286.dp).focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(state.query.ifBlank { "输入片名或拼音首字母" },
                Modifier.fillMaxWidth().heightIn(min = PrologueTokens.ButtonHeight).background(PrologueTokens.Surface, PrologueTokens.ControlShape).padding(12.dp),
                color = if (state.query.isBlank()) PrologueTokens.TextSecondary else Color.White,
                maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = PrologueTokens.Body)
            "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".chunked(6).forEachIndexed { row, letters ->
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    letters.forEachIndexed { column, letter ->
                        val focus = if (row == 0 && column == 0) {
                            Modifier.pageFocus(defaultFocus && !keyboardEntered, keyboardFocus) {
                                keyboardEntered = true
                                if (returnIndex != null) focusRestored()
                            }
                        } else Modifier
                        SearchKey(letter.toString(), focus.weight(1f).then(
                            Modifier.focusProperties {
                                if (row == 0) up = tabFocus
                                if (column == 5) right = if (rightPanelAvailable) resultFocus else FocusRequester.Cancel
                            }
                        )) { if (state.query.length < 100) state.edit(state.query + letter) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                SearchKey("空格", Modifier.weight(1f)) { if (state.query.length < 100) state.edit(state.query + " ") }
                SearchKey("删除", Modifier.weight(1f)) { state.edit(state.query.dropLast(1)) }
                SearchKey("清空", Modifier.weight(1f)) { state.edit("") }
                SearchKey("搜索", Modifier.weight(1f).focusProperties {
                    right = if (rightPanelAvailable) resultFocus else FocusRequester.Cancel
                }) { submit(input) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                SearchKey(if (state.allSites) "仅搜索当前站点" else "搜索全部站点", Modifier.weight(2f)) {
                    state.scope(!state.allSites)
                }
                SearchKey("历史", Modifier.weight(1f).focusProperties {
                    right = if (rightPanelAvailable) resultFocus else FocusRequester.Cancel
                }) {
                    state.edit("")
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().focusGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (keyword.isEmpty()) {
                TvFeedback(when {
                    input.isEmpty() && recent.isEmpty() -> "输入关键词开始搜索"
                    input.isEmpty() -> "搜索历史"
                    suggestions == null -> "正在查找片名联想…"
                    suggestionFailed -> "片名联想暂不可用"
                    suggestions.isNullOrEmpty() -> "暂无片名联想"
                    else -> "猜你想搜"
                })
                if (input.isNotEmpty()) {
                    SearchKey("直接搜索「$input」", Modifier.fillMaxWidth()
                        .focusRequester(resultFocus).focusProperties { left = keyboardFocus }) { submit(input) }
                }
                val historyScroll = rememberLazyListState()
                val historyEntry = recent.getOrNull(historyScroll.firstVisibleItemIndex.coerceAtMost(recent.lastIndex))
                LazyColumn(state = historyScroll, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (input.isNotEmpty()) {
                        items(suggestions.orEmpty(), key = { "suggestion:$it" }) { title ->
                            SearchKey(title, Modifier.fillMaxWidth().focusProperties { left = keyboardFocus }) {
                                submit(title)
                            }
                        }
                    }
                    if (input.isEmpty()) {
                        items(recent, key = { "history:$it" }) { title ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val entry = if (title == historyEntry) Modifier.focusRequester(resultFocus) else Modifier
                                SearchKey(title, entry.weight(1f).focusProperties { left = keyboardFocus }) {
                                    submit(title)
                                }
                                SearchKey("删除", Modifier.semantics { contentDescription = "删除历史：$title" }) {
                                    keyboardFocus.requestFocus()
                                    saveHistory(recent.filterNot { it == title })
                                }
                            }
                        }
                        if (recent.isNotEmpty()) item(key = "clear-history") {
                            SearchKey("清空历史", Modifier.focusProperties { left = keyboardFocus }) {
                                keyboardFocus.requestFocus()
                                saveHistory(emptyList())
                            }
                        }
                    }
                }
            } else {
                val message = when {
                    targets.isEmpty() -> if (state.allSites) "没有支持搜索的影视源" else "请选择默认影视源，或搜索全部站点"
                    !state.finished -> listOfNotNull(
                        "${state.results.size} 个结果".takeIf { state.results.isNotEmpty() },
                        "搜索中 ${state.completed}/${targets.size}",
                    ).joinToString(" · ")
                    state.failures == targets.size -> "搜索失败"
                    state.failures > 0 -> if (state.results.isEmpty()) "未找到结果 · 部分站点失败" else "${state.results.size} 个结果 · 部分站点搜索失败"
                    state.results.isEmpty() -> "未找到搜索结果"
                    else -> "${state.results.size} 个结果"
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = PrologueTokens.SearchKey.Height),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvFeedback(message, Modifier.weight(1f),
                        error = state.finished && targets.isNotEmpty() && state.failures == targets.size, maxLines = 1)
                    if (state.finished && state.failures > 0) {
                        val entry = if (state.results.isEmpty()) Modifier.focusRequester(resultFocus) else Modifier
                        SearchKey("重试搜索", entry.focusProperties { left = keyboardFocus }) { submit(keyword) }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val columns = (maxWidth.value / 125).toInt().coerceAtLeast(1)
                    val gap = 16.dp
                    val width = ((maxWidth - 10.dp - gap * (columns - 1)) / columns).coerceAtLeast(1.dp)
                    val firstVisible = grid.firstVisibleItemIndex.coerceIn(0, state.results.lastIndex.coerceAtLeast(0))
                    PrefetchGridPosters(grid, width, state.results.size, columns) { state.results[it].film }
                    val gridFocus = rememberGridFocus(grid, columns, state.results.size)
                    LazyVerticalGrid(GridCells.Fixed(columns), state = grid,
                        modifier = with(gridFocus) { Modifier.fillMaxSize().onFocusChanged { resultsFocused = it.hasFocus }
                            .focusGroup().gridKeys() },
                        contentPadding = PaddingValues(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        itemsIndexed(state.results, key = { _, result -> result.key }) { index, result ->
                            val direction = Modifier.focusProperties {
                                if (index % columns == 0) left = keyboardFocus
                            }
                            val entry = if (index == firstVisible) direction.focusRequester(resultFocus) else direction
                            val focus = gridFocus.item(entry, index, index == target) {
                                keyboardEntered = true
                                focusRestored()
                            }
                            Poster(result.film, width, focus, rating = null, image = null, showMetadata = false,
                                supporting = {
                                    val year = matchYear.find(result.film.year)?.value
                                        ?: parseMatchTitle(result.film.title).taggedYear?.toString()
                                    val type = result.film.category.ifBlank { result.film.genre }.ifBlank { null }
                                    Text(listOfNotNull(year, type).joinToString(" · ").ifBlank { "资料待补充" },
                                        color = PrologueTokens.TextSecondary,
                                        fontSize = PrologueTokens.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(result.site.name, color = PrologueTokens.TextSecondary,
                                        fontSize = PrologueTokens.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }) { open(result, index) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun SearchKey(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    MistButton(onClick, modifier, height = PrologueTokens.SearchKey.Height,
        shape = PrologueTokens.ControlShape, padding = PaddingValues(horizontal = 6.dp)) {
        Text(label, fontSize = PrologueTokens.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
