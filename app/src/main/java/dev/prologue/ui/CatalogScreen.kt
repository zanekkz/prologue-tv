package dev.prologue.ui

import androidx.tv.material3.Icon
import androidx.compose.ui.res.painterResource
import dev.prologue.R

import android.util.Log
import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.*
import dev.prologue.SourceAdapter
import dev.prologue.model.Film
import dev.prologue.model.Site
import dev.prologue.navigation.rememberGridFocus
import dev.prologue.navigation.pageFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class CatalogCategory(val id: String, val name: String, val parent: String?) {
    companion object {
        fun parse(metadata: JSONObject) = metadata.optJSONArray("class").objects().mapNotNull { row ->
            val id = row.optString("type_id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = row.optString("type_name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            CatalogCategory(id, name, row.optString("type_pid").takeIf { it.isNotBlank() && it != id })
        }.distinctBy { it.id }
    }
}

private fun org.json.JSONArray?.objects(): List<JSONObject> =
    (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }

internal data class CatalogFilter(val key: String, val name: String, val options: List<Pair<String, String>>) {
    companion object {
        fun parse(metadata: JSONObject): Map<String, List<CatalogFilter>> {
            val raw = metadata.opt("filters")
            val filters = when (raw) {
                is JSONObject -> raw
                is String -> runCatching { JSONObject(raw) }.getOrNull()
                else -> null
            } ?: return emptyMap()
            return filters.keys().asSequence().associateWith { category ->
                filters.optJSONArray(category).objects().mapNotNull { group ->
                    val key = group.optString("key").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val options = group.optJSONArray("value").objects().mapNotNull option@{ option ->
                        val name = option.optString("n").takeIf { it.isNotBlank() } ?: return@option null
                        if (option.isNull("v")) null else option.optString("v") to name
                    }.distinctBy { it.first }
                    if (options.isEmpty()) null else CatalogFilter(key, group.optString("name", key), options)
                }.distinctBy { it.key }
            }
        }
    }
}

internal class CatalogState {
    var categories by mutableStateOf<List<CatalogCategory>?>(null)
    var filters = emptyMap<String, List<CatalogFilter>>()
    var selections by mutableStateOf<Map<String, String>>(emptyMap())
    var categoryError by mutableStateOf(false)
    var rootId by mutableStateOf<String?>(null)
    var categoryId by mutableStateOf<String?>(null)
    var films by mutableStateOf<List<Film>>(emptyList())
    var requestedPage by mutableIntStateOf(1)
    var loadedPage by mutableIntStateOf(0)
    var pageError by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var firstPageAt by mutableStateOf(0L)
        private set
    var focusedFilmId by mutableStateOf<String?>(null)

    var sourceGeneration by mutableIntStateOf(0)
        private set
    private var replaceSourcePage = false

    fun reloadAfterSourceRefresh() {
        categories = null
        categoryError = false
        pageError = false
        requestedPage = 1
        loadedPage = 0
        ended = false
        firstPageAt = 0L
        replaceSourcePage = true
        sourceGeneration++
    }

    fun applyPage(response: SourceAdapter.CategoryPage, page: Int, refresh: Boolean = false) {
        val incoming = response.items
        val existing = films.mapTo(hashSetOf()) { it.id }
        val added = incoming.filterNot { it.id in existing }
        if (replaceSourcePage && page == 1) {
            films = incoming
            loadedPage = 1
            ended = incoming.isEmpty() || response.lastPage?.let { it <= 1 } == true
            replaceSourcePage = false
        } else if (refresh) {
            val updates = incoming.associateBy { it.id }
            films = films.map { updates[it.id] ?: it } + added
        } else {
            films = films + added
            loadedPage = page
            ended = added.isEmpty() || response.lastPage?.let { page >= it } == true
        }
        if (page == 1) firstPageAt = SystemClock.elapsedRealtime()
    }
    var grid by mutableStateOf(LazyGridState())
    val categoriesScroll = LazyListState()
    var childrenScroll by mutableStateOf(LazyListState())

    fun select(root: String, category: String) {
        if (categoryId == category) return
        if (rootId != root) childrenScroll = LazyListState()
        rootId = root
        categoryId = category
        selections = emptyMap()
        resetPage()
    }

    fun selectFilter(key: String, value: String) {
        val next = if (value.isEmpty()) selections - key else selections + (key to value)
        if (next == selections) return
        selections = next
        resetPage()
    }

    private fun resetPage() {
        films = emptyList()
        requestedPage = 1
        loadedPage = 0
        pageError = false
        ended = false
        grid = LazyGridState()
        firstPageAt = 0L
        focusedFilmId = null
    }
}

@Composable
internal fun CatalogRequests(
    state: CatalogState,
    site: Site?,
    ready: Boolean,
    visible: Boolean,
    loadCategories: suspend () -> JSONObject,
    loadPage: suspend (String, Int, Map<String, String>) -> SourceAdapter.CategoryPage,
) {
    LaunchedEffect(state, state.sourceGeneration, ready, state.categoryError) {
        if (!ready || state.categories != null || state.categoryError) return@LaunchedEffect
        try {
            val metadata = withTimeout(22_000L) { loadCategories() }
            currentCoroutineContext().ensureActive()
            val categories = CatalogCategory.parse(metadata)
            state.filters = CatalogFilter.parse(metadata)
            state.categories = categories
            Log.i("PrologueCatalog", "metadata site=${site?.index} count=${categories.size}")
            val ids = categories.map { it.id }.toSet()
            if (state.categoryId !in ids || state.rootId !in ids) {
                categories.firstOrNull { it.parent !in ids }?.let { first ->
                    state.select(first.id, categories.firstOrNull { it.parent == first.id }?.id ?: first.id)
                }
            }
        } catch (error: Exception) {
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            Log.w("PrologueCatalog", "categories failed: ${error.javaClass.simpleName}")
            state.categoryError = true
        }
    }
    val categoryId = state.categoryId
    val page = state.requestedPage
    val selections = state.selections
    val categoryReady = state.categories != null
    LaunchedEffect(state, state.sourceGeneration, ready, categoryReady, categoryId, page, selections, state.pageError) {
        if (!ready || !categoryReady || categoryId == null || page <= state.loadedPage || state.pageError) return@LaunchedEffect
        try {
            val response = withTimeout(22_000L) { loadPage(categoryId, page, selections) }
            currentCoroutineContext().ensureActive()
            state.applyPage(response, page)
            Log.i("PrologueCatalog", "page site=${site?.index} page=$page count=${response.items.size}")
        } catch (error: Exception) {
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            Log.w("PrologueCatalog", "site=${site?.name} category=$categoryId page=$page failed: ${error.javaClass.simpleName}")
            state.pageError = true
        }
    }
    var refreshGeneration by remember(state) { mutableIntStateOf(0) }
    LaunchedEffect(state, visible, ready, categoryId, selections) {
        if (visible && ready && categoryId != null && state.loadedPage >= 1 &&
            SystemClock.elapsedRealtime() - state.firstPageAt >= 10 * 60_000L) refreshGeneration++
    }
    LaunchedEffect(state, refreshGeneration, ready, categoryId, selections) {
        if (refreshGeneration == 0 || !ready || categoryId == null || state.loadedPage < 1 ||
            SystemClock.elapsedRealtime() - state.firstPageAt < 10 * 60_000L) return@LaunchedEffect
        try {
            val previousGrid = state.grid
            val response = loadPage(categoryId, 1, selections)
            currentCoroutineContext().ensureActive()
            if (state.grid === previousGrid) state.applyPage(response, 1, refresh = true)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.w("PrologueCatalog", "stale refresh failed: ${error.javaClass.simpleName}")
        }
    }
}

private val CatalogGridInset = 6.dp
private val CatalogGridGap = 14.dp
private val CatalogGridRowGap = 8.dp

internal data class CatalogGridLayout(val columns: Int, val posterWidth: Dp)

internal fun catalogGridLayout(width: Dp, screenHeight: Dp, fontScale: Float): CatalogGridLayout {
    val usableWidth = (width - CatalogGridInset * 2).coerceAtLeast(1.dp)
    // Budget for three complete portrait rows, including the title and focus bleed.
    val rowExtras = 18.dp * fontScale + 18.dp
    val posterBudget = ((screenHeight - 12.dp - CatalogGridRowGap * 2) / 3 - rowExtras) * PrologueTokens.PosterRatio
    val maxColumns = ((usableWidth + CatalogGridGap) / (66.dp + CatalogGridGap)).toInt().coerceIn(1, 10)
    val columns = ceil((usableWidth + CatalogGridGap) / (posterBudget.coerceAtLeast(58.dp) + 8.dp + CatalogGridGap))
        .toInt().coerceIn(minOf(6, maxColumns), maxColumns)
    val cellWidth = (usableWidth - CatalogGridGap * (columns - 1)) / columns
    val bleed = maxOf(4.dp, cellWidth * ((PrologueTokens.FocusScale - 1f) / 2) + 1.dp)
    return CatalogGridLayout(columns, (cellWidth - bleed * 2).coerceAtLeast(1.dp))
}

/** Keep header focus targets attached while the grid takes over their space. */
internal fun Modifier.catalogHeader(expansion: State<Float>): Modifier =
    clipToBounds().layout { measurable, constraints ->
        val child = measurable.measure(constraints.copy(minHeight = 0))
        val visible = (child.height * expansion.value).roundToInt()
        layout(child.width, visible) { child.placeRelative(0, visible - child.height) }
    }

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun CatalogScreen(
    state: CatalogState,
    site: Site?,
    sites: List<Site>,
    ready: Boolean,
    connecting: Boolean,
    busy: Boolean,
    tabFocus: FocusRequester,
    entryFocus: FocusRequester,
    headerExpansion: State<Float>,
    onGridFocus: (Boolean) -> Unit,
    gridLayout: CatalogGridLayout,
    returnKey: String?,
    returnIndex: Int?,
    focusRestored: () -> Unit,
    chooseSite: (Site) -> Unit,
    retrySite: () -> Unit,
    checkSourceUpdates: (() -> Unit)? = null,
    updateLabel: String = "检查更新",
    openSettings: () -> Unit,
    openFilm: (Film, Int) -> Unit,
) {
    val childrenFocus = remember { FocusRequester() }
    val filtersFocus = remember { FocusRequester() }
    var choosing by remember { mutableStateOf(false) }
    var restoreSourceFocus by remember { mutableStateOf(false) }
    fun closeSourcePicker() {
        choosing = false
        restoreSourceFocus = true
    }
    val categoryId = state.categoryId
    val selections = state.selections
    val grid = state.grid
    val (columns, width) = gridLayout
    LaunchedEffect(state, grid, columns, state.loadedPage, state.pageError, state.ended) {
        if (state.loadedPage == 0 || state.pageError || state.ended || state.requestedPage != state.loadedPage) {
            return@LaunchedEffect
        }
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: -1 }
            .first { it >= 0 && it >= state.films.lastIndex - columns }
        state.requestedPage++
    }
    val restore = returnIndex?.takeIf { state.films.isNotEmpty() }?.let { index ->
        state.films.indexOfFirst { it.id == returnKey }.takeIf { it >= 0 }
            ?: index.coerceIn(state.films.indices)
    }
    val target = restore
    LaunchedEffect(grid, target) {
        if (target != null && grid.layoutInfo.visibleItemsInfo.isEmpty()) androidx.compose.runtime.withFrameNanos { }
        if (target != null && target in state.films.indices &&
            grid.layoutInfo.visibleItemsInfo.none { it.index == target }) grid.scrollToItem(target)
    }

    Column(Modifier.fillMaxSize().background(PrologueTokens.Background).padding(horizontal = PrologueTokens.Space40)) {
        val categories = state.categories.orEmpty()
        val ids = categories.map { it.id }.toSet()
        val roots = categories.filter { it.parent !in ids }
        val children = categories.filter { it.parent == state.rootId }
        val filters = state.filters[categoryId].orEmpty()
        Column(Modifier.fillMaxWidth().catalogHeader(headerExpansion)) {
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CatalogTabs(roots, state.rootId, state.categoriesScroll, Modifier.weight(1f)
                    .then(if (roots.isNotEmpty()) Modifier.focusRequester(entryFocus) else Modifier), topFocus = tabFocus) { root ->
                    state.select(root.id, categories.firstOrNull { it.parent == root.id }?.id ?: root.id)
                }
                CatalogButton(
                    site?.name ?: "选择影视源",
                    modifier = Modifier.widthIn(max = 216.dp)
                        .then(if (roots.isEmpty()) Modifier.focusRequester(entryFocus) else Modifier)
                        .focusProperties { up = tabFocus }
                        .pageFocus(restoreSourceFocus || returnIndex != null && state.films.isEmpty()) {
                            restoreSourceFocus = false
                            if (returnIndex != null && state.films.isEmpty()) focusRestored()
                        },
                    marquee = true, dropdown = true,
                ) {
                    if (!busy) {
                        if (sites.isEmpty()) openSettings() else choosing = true
                    }
                }
            }
            if (children.isNotEmpty()) CatalogTabs(children, state.categoryId, state.childrenScroll,
                Modifier.fillMaxWidth().focusRequester(childrenFocus), secondary = true) { child ->
                state.select(state.rootId ?: child.id, child.id)
            }
            if (filters.isNotEmpty()) {
                var openFilter by remember(state, categoryId) { mutableStateOf<CatalogFilter?>(null) }
                var restoreFilter by remember(state, categoryId) { mutableStateOf<String?>(null) }
                fun closeFilter() {
                    restoreFilter = openFilter?.key
                    openFilter = null
                }
                CatalogNavigationRow(
                    entries = filters,
                    key = { it.key },
                    state = rememberLazyListState(),
                    style = CatalogNavigationStyle.Filter,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(filtersFocus),
                ) { filter, focused, focusModifier ->
                    val selected = selections[filter.key]
                    val value = filter.options.firstOrNull { it.first == selected }?.second
                    CatalogCategoryTab(
                        title = if (value == null) filter.name else "${filter.name} · $value",
                        selected = selected != null,
                        style = CatalogNavigationStyle.Filter,
                        focused = focused,
                        modifier = focusModifier.pageFocus(restoreFilter == filter.key) { restoreFilter = null },
                    ) { openFilter = filter }
                }
                openFilter?.let { filter ->
                    val options = if (filter.options.any { it.first.isEmpty() }) filter.options
                        else listOf("" to "不限") + filter.options
                    val selected = selections[filter.key].orEmpty()
                    Dialog(onDismissRequest = ::closeFilter) {
                        Column(Modifier.width(420.dp).heightIn(max = 380.dp).clip(PrologueTokens.PanelShape)
                            .contentArrival(filter.key)
                            .background(PrologueTokens.Surface, PrologueTokens.PanelShape).padding(20.dp)) {
                            Text(filter.name, color = Color.White, fontSize = PrologueTokens.SectionTitle)
                            LazyColumn(state = remember(filter) {
                                LazyListState(options.indexOfFirst { it.first == selected }.coerceAtLeast(0))
                            }) {
                                items(options, key = { it.first }) { (value, label) ->
                                    CatalogButton(label, Modifier.fillMaxWidth().pageFocus(value == selected),
                                        selected = value == selected) {
                                        state.selectFilter(filter.key, value)
                                        closeFilter()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            when {
                filters.isNotEmpty() -> Spacer(Modifier.height(PrologueTokens.Space12))
                children.isNotEmpty() -> Spacer(Modifier.height(PrologueTokens.Space8))
            }
        }
        val showingCachedFilms = !ready && state.films.isNotEmpty()
        val initialLoading = site != null && !showingCachedFilms && (
            connecting && !ready || ready && !state.categoryError &&
                (state.categories == null || categoryId != null && state.loadedPage == 0 && !state.pageError)
            )
        var showInitialLoading by remember(state, initialLoading) { mutableStateOf(false) }
        LaunchedEffect(state, initialLoading) {
            if (initialLoading) {
                delay(300)
                showInitialLoading = true
            }
        }
        if (showingCachedFilms && !ready) {
            CatalogStatus(if (connecting) "正在连接当前站点…" else "影视源连接失败", retry = if (connecting) null else retrySite)
        }
        when {
            site == null -> CatalogStatus("请选择支持分类浏览的影视源")
            initialLoading -> if (showInitialLoading) CatalogStatus("正在加载影视…")
            !ready && !showingCachedFilms -> CatalogStatus("影视源连接失败", checkUpdates = checkSourceUpdates, updateLabel = updateLabel, retry = retrySite)
            state.categoryError -> CatalogStatus("分类加载失败", checkUpdates = checkSourceUpdates, updateLabel = updateLabel) { state.categoryError = false }
            roots.isEmpty() -> CatalogStatus("当前影视源未提供分类") { state.categories = null }
            state.films.isEmpty() && state.pageError -> CatalogStatus("影片加载失败", checkUpdates = checkSourceUpdates, updateLabel = updateLabel) { state.pageError = false }
            state.films.isEmpty() -> CatalogStatus("这个分类暂无影片")
            else -> {
                PrefetchGridPosters(grid, width, state.films.size, columns) { state.films.getOrNull(it) }
                val gridFocus = rememberGridFocus(grid, columns, state.films.size, state.pageError)
                val priorFocus = remember(state) { FocusRequester() }
                val priorId = state.focusedFilmId
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = grid,
                    modifier = with(gridFocus) { Modifier.fillMaxSize().focusProperties {
                        enter = {
                            if (priorId != null && grid.layoutInfo.visibleItemsInfo.any { it.key == priorId }) priorFocus
                            else FocusRequester.Default
                        }
                    }.onFocusChanged {
                        if (it.hasFocus || restore == null) onGridFocus(it.hasFocus)
                    }.focusGroup().gridKeys() },
                    contentPadding = PaddingValues(start = CatalogGridInset, end = CatalogGridInset, top = 4.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(CatalogGridGap),
                    verticalArrangement = Arrangement.spacedBy(CatalogGridRowGap),
                ) {
                    itemsIndexed(state.films, key = { _, film -> film.id }) { index, film ->
                        val above = when {
                            filters.isNotEmpty() -> filtersFocus
                            children.isNotEmpty() -> childrenFocus
                            else -> entryFocus
                        }
                        val direction = Modifier.focusProperties {
                            if (index < columns) up = above
                        }
                        val remembered = if (film.id == priorId) direction.focusRequester(priorFocus) else direction
                        val focus = gridFocus.item(remembered, index, index == target, focusRestored)
                            .onFocusChanged { if (it.isFocused) state.focusedFilmId = film.id }
                        Poster(film, width, focus,
                            rating = null, image = null, showMetadata = false, portraitOnly = true,
                            catalogCard = true, onClick = { openFilm(film, index) })
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        when {
                            state.pageError -> CatalogStatus("更多影片加载失败") { state.pageError = false }
                            state.ended -> CatalogStatus("没有更多影片")
                            state.requestedPage > state.loadedPage -> CatalogStatus("正在加载更多…")
                        }
                    }
                }
            }
        }
    }
    if (choosing) {
        Dialog(onDismissRequest = ::closeSourcePicker) {
            Column(Modifier.width(360.dp).heightIn(max = 370.dp).clip(PrologueTokens.PanelShape)
                .contentArrival("catalog source").background(PrologueTokens.Surface, PrologueTokens.PanelShape)
                .padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("选择影视源", color = Color.White, fontSize = PrologueTokens.SectionTitle)
                val current = sites.indexOf(site).coerceAtLeast(0)
                LazyColumn(state = remember(sites, site) { LazyListState(current) },
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(sites, key = { it.index }) { option ->
                        CatalogButton(option.name, selected = option == site, marquee = true,
                            modifier = Modifier.fillMaxWidth().pageFocus(option == sites.getOrNull(current))) {
                            closeSourcePicker()
                            if (option != site || !ready) chooseSite(option)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogTabs(
    categories: List<CatalogCategory>, selected: String?, state: LazyListState,
    modifier: Modifier = Modifier.fillMaxWidth(),
    topFocus: FocusRequester? = null,
    secondary: Boolean = false,
    choose: (CatalogCategory) -> Unit,
) {
    LaunchedEffect(selected, categories) {
        val index = categories.indexOfFirst { it.id == selected }
        if (index >= 0 && state.layoutInfo.visibleItemsInfo.none {
                it.index == index && it.offset >= state.layoutInfo.viewportStartOffset &&
                    it.offset + it.size <= state.layoutInfo.viewportEndOffset
            }) {
            state.scrollToItem(index)
        }
    }
    val style = if (secondary) CatalogNavigationStyle.Secondary else CatalogNavigationStyle.Primary
    CatalogNavigationRow(categories, { it.id }, state, style, modifier) { category, focused, focusModifier ->
        CatalogCategoryTab(
            title = category.name,
            selected = category.id == selected,
            style = style,
            focused = focused,
            modifier = focusModifier.focusProperties { if (topFocus != null) up = topFocus },
        ) { choose(category) }
    }
}

private enum class CatalogNavigationStyle(
    val height: Dp,
    val indicatorHeight: Dp,
    val padding: Dp,
    val fontSize: TextUnit,
) {
    Primary(PrologueTokens.ControlHeight, PrologueTokens.ControlHeight, 12.dp, 15.sp),
    Secondary(PrologueTokens.ControlHeight, 32.dp, 10.dp, 13.sp),
    Filter(PrologueTokens.ControlHeight - PrologueTokens.Space8, 32.dp, 12.dp, PrologueTokens.Caption),
}

@Composable
private fun <T> CatalogNavigationRow(
    entries: List<T>,
    key: (T) -> String,
    state: LazyListState,
    style: CatalogNavigationStyle,
    modifier: Modifier,
    content: @Composable (T, Boolean, Modifier) -> Unit,
) {
    var focusedId by remember(state) { mutableStateOf<String?>(null) }
    val focusedItem by remember(state) {
        derivedStateOf(structuralEqualityPolicy()) {
            val id = focusedId ?: return@derivedStateOf null
            state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.let { it.offset to it.size }
        }
    }
    val density = LocalDensity.current
    Box(modifier.clipToBounds(), contentAlignment = Alignment.CenterStart) {
        NavigationFocusIndicator(
            navigationFocused = focusedItem != null,
            targetOffset = with(density) { (focusedItem?.first ?: 0).toDp() },
            targetWidth = with(density) { (focusedItem?.second ?: 0).toDp() },
            targetHeight = style.indicatorHeight,
        )
        LazyRow(state = state, modifier = Modifier.focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(entries, key = key) { entry ->
                val id = key(entry)
                content(entry, focusedId == id, Modifier.onFocusChanged {
                    if (it.isFocused) focusedId = id
                    else if (focusedId == id) focusedId = null
                })
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun CatalogCategoryTab(
    title: String,
    selected: Boolean,
    style: CatalogNavigationStyle,
    focused: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val primary = style == CatalogNavigationStyle.Primary
    val textColor = if (selected || focused) PrologueTokens.TextPrimary else PrologueTokens.TextSecondary

    Button(
        onClick = onClick,
        modifier = modifier.height(style.height)
            .semantics { this.selected = selected },
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
            pressedContainerColor = Color.Transparent,
        ),
        scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        shape = ButtonDefaults.shape(PrologueTokens.ControlShape),
        border = ButtonDefaults.border(focusedBorder = Border.None, pressedBorder = Border.None),
    ) {
        Box(Modifier.height(style.indicatorHeight),
            contentAlignment = Alignment.Center) {
            if (!primary && selected) {
                Box(Modifier.matchParentSize()
                    .background(Color.White.copy(alpha = .06f), PrologueTokens.ControlShape))
            }
            Box(Modifier.padding(horizontal = style.padding)) {
                if (primary) {
                    // Reserve the bold label width across selection changes.
                    Text(title, Modifier.alpha(0f).clearAndSetSemantics {},
                        fontSize = style.fontSize, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                }
                Text(
                    title,
                    color = textColor,
                    fontSize = style.fontSize,
                    fontWeight = if (selected && primary) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (selected && primary) {
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
                        .size(width = 20.dp, height = 2.dp)
                        .background(PrologueTokens.TextPrimary, CircleShape),
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun CatalogButton(
    title: String, modifier: Modifier = Modifier, selected: Boolean = false,
    marquee: Boolean = false, dropdown: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    MistButton(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused }.semantics { this.selected = selected },
        shape = if (dropdown) CircleShape else PrologueTokens.ControlShape,
    ) {
        val scrolling = marquee && focused
        val label = if (dropdown) Modifier.weight(1f, fill = false) else Modifier
        if (selected) {
            Icon(painterResource(R.drawable.ic_panel_check), null, Modifier.size(PrologueTokens.AuxiliaryIcon))
            Spacer(Modifier.width(PrologueTokens.Space4))
        }
        Text(title, modifier = label.then(
            if (scrolling) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier
        ), fontSize = PrologueTokens.ButtonText, fontWeight = FontWeight.Normal,
            maxLines = 1, softWrap = false, overflow = if (scrolling) TextOverflow.Clip else TextOverflow.Ellipsis)
        if (dropdown) Icon(painterResource(R.drawable.ic_chevron_down), null,
            Modifier.padding(start = PrologueTokens.Space8).size(PrologueTokens.AuxiliaryIcon))
    }
}

@Composable
private fun CatalogStatus(
    text: String, checkUpdates: (() -> Unit)? = null, updateLabel: String = "检查更新", retry: (() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        TvFeedback(text, error = retry != null)
        if (retry != null) CatalogButton("重试", onClick = retry)
        if (checkUpdates != null) CatalogButton(updateLabel, onClick = checkUpdates)
    }
}
