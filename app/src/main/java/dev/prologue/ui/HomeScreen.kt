package dev.prologue.ui

import android.graphics.BitmapFactory
import dev.prologue.displayRating
import dev.prologue.upcoming
import dev.prologue.playback.WatchHistory
import dev.prologue.playback.WatchRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import dev.prologue.R
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.basicMarquee
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntSize
import androidx.tv.material3.*
import dev.prologue.model.Film
import dev.prologue.navigation.*

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun TopNavigation(
    page: Page,
    requestFocus: Boolean,
    onFocusRestored: () -> Unit,
    tabFocus: List<FocusRequester>,
    homeContentFocus: FocusRequester?,
    onNavigationFocusChanged: (Boolean) -> Unit,
    homeScroll: ScrollState,
    modifier: Modifier = Modifier,
    catalogContentFocus: FocusRequester? = null,
    updateFocus: FocusRequester? = null,
    settingsFocus: FocusRequester? = null,
    searchContentFocus: FocusRequester? = null,
    onSelect: (Page) -> Unit,
) {
    val tabs = Page.tabs
    val isHome = page == Page.Home
    val spacing = PrologueTokens.Space4
    val textWidth = PrologueTokens.NavItemWidth
    val height = PrologueTokens.ControlHeight
    var activeIndex by remember { mutableIntStateOf(0) }
    var navigationFocused by remember { mutableStateOf(false) }
    BoxWithConstraints(
        modifier.fillMaxWidth().height(TopNavigationHeight)
            .drawWithCache {
                val gradient = Brush.verticalGradient(listOf(
                    PrologueTokens.Background.copy(alpha = .78f), PrologueTokens.Background.copy(alpha = .46f), Color.Transparent,
                ))
                val shadeDistance = 72.dp.toPx()
                onDrawBehind {
                    if (isHome) {
                        val shade = (homeScroll.value / shadeDistance).coerceIn(0f, 1f)
                        if (shade > 0f) drawRect(gradient, alpha = shade)
                    }
                }
            }
            .padding(horizontal = PrologueTokens.Space40)
            .padding(top = PrologueTokens.Space16)
            .onFocusChanged {
                navigationFocused = it.hasFocus
                onNavigationFocusChanged(it.hasFocus)
            }
            .focusGroup(),
        contentAlignment = Alignment.CenterStart,
    ) {
        val centerStart = (maxWidth - (textWidth * 3 + spacing * 2)) / 2
        val settingsStart = maxWidth - height
        val settingsFocused = activeIndex == tabs.lastIndex
        val settingsDiameter = height * if (isHome) .82f else .90f
        val textPillWidth = if (isHome) textWidth - 12.dp else textWidth
        val targetOffset = if (settingsFocused) settingsStart + (height - settingsDiameter) / 2
            else centerStart + (textWidth + spacing) * activeIndex + (textWidth - textPillWidth) / 2
        val targetWidth = if (settingsFocused) settingsDiameter else textPillWidth
        val targetHeight = if (settingsFocused) settingsDiameter else if (isHome) 36.dp else height
        NavigationFocusIndicator(navigationFocused, targetOffset, targetWidth, targetHeight)
        Image(
            painter = painterResource(R.drawable.prologue_wordmark_light),
            contentDescription = "PROLOGUE 序幕",
            modifier = Modifier.size(width = 132.dp, height = 36.dp),
            contentScale = ContentScale.Fit,
        )
        for ((index, tab) in tabs.withIndex()) {
            val selected = page == tab
            val settings = tab == Page.Settings
            val ink by animateColorAsState(if (selected) Color.White else Color(0xFFBEC5D0),
                TvMotion.navigation(), label = "tab text")
            val start = if (settings) settingsStart else centerStart + (textWidth + spacing) * index
            Button(
                modifier = Modifier.offset(x = start).size(if (settings) height else textWidth, height)
                    .pageFocus(requestFocus && selected, tabFocus[index], onFocusRestored)
                    .onFocusChanged {
                        if (it.isFocused) {
                            activeIndex = index
                            onSelect(tab)
                        }
                    }
                    .focusProperties {
                        left = tabFocus.getOrNull(index - 1) ?: FocusRequester.Cancel
                        right = tabFocus.getOrNull(index + 1) ?: updateFocus ?: FocusRequester.Cancel
                        up = FocusRequester.Cancel
                        down = when (tab) {
                            Page.Home -> homeContentFocus ?: FocusRequester.Cancel
                            Page.Catalog -> catalogContentFocus ?: FocusRequester.Default
                            Page.Search -> searchContentFocus ?: FocusRequester.Cancel
                            Page.Settings -> settingsFocus ?: FocusRequester.Default
                            else -> FocusRequester.Default
                        }
                    }
                    .semantics { this.selected = selected },
                onClick = { onSelect(tab) },
                shape = ButtonDefaults.shape(shape = CircleShape),
                border = ButtonDefaults.border(focusedBorder = Border.None),
                colors = ButtonDefaults.colors(
                    containerColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    pressedContainerColor = Color.Transparent,
                    contentColor = ink,
                    focusedContentColor = Color.White,
                    pressedContentColor = Color.White,
                ),
                scale = ButtonDefaults.scale(focusedScale = 1f),
                contentPadding = PaddingValues(0.dp),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (settings) {
                        Icon(painterResource(R.drawable.ic_action_settings), tab.label, Modifier.size(if (isHome) PrologueTokens.NavigationIcons.HomeSettingsSize else PrologueTokens.NavigationIcons.SettingsSize))
                    } else {
                        Text(tab.label, fontSize = if (isHome) 15.sp else PrologueTokens.Control,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }
        val selectedIndex = tabs.indexOf(page)
        val indicatorWidth = 20.dp
        val indicatorX by animateDpAsState(
            centerStart + (textWidth + spacing) * selectedIndex.coerceIn(0, 2) + (textWidth - indicatorWidth) / 2,
            TvMotion.navigation(), label = "selected tab position",
        )
        val indicatorAlpha by animateFloatAsState(
            if (selectedIndex in 0..2) .8f else 0f, TvMotion.navigation(), label = "selected tab visibility",
        )
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(indicatorX.roundToPx(), 18.dp.roundToPx()) }
            .size(indicatorWidth, 2.dp).background(Color.White.copy(alpha = indicatorAlpha), CircleShape))
    }
}

internal const val HomeBackdropHeightFraction = .73f

@Composable
internal fun HomeBackdrop(slide: HomeSlide, modifier: Modifier) {
    slide.stack?.let {
        SourceStackBackdrop(it, modifier)
        return
    }
    Box(modifier.background(PrologueTokens.Background)) {
        AnimatedContent(
            targetState = slide.image,
            modifier = Modifier.matchParentSize(),
            transitionSpec = {
                // Keep the outgoing backdrop opaque until the incoming image covers it.
                (fadeIn(TvMotion.hero()) togetherWith ExitTransition.KeepUntilTransitionsFinished)
                    .using(null)
            },
            label = "hero artwork",
        ) { layer ->
            if (layer == null) {
                Spacer(Modifier.fillMaxSize().background(PrologueTokens.Background))
            } else {
                val portrait = layer.origin == ArtworkOrigin.Poster
                if (portrait) {
                    BoxWithConstraints(Modifier.fillMaxSize().background(PrologueTokens.Background).padding(
                        top = PrologueTokens.Space48 + PrologueTokens.Space8,
                        end = PrologueTokens.Space48 + PrologueTokens.Space24,
                        bottom = PrologueTokens.Space32,
                    ), contentAlignment = Alignment.TopEnd) {
                        val ratio = layer.bitmap.width.toFloat() / layer.bitmap.height
                        val width = minOf(maxWidth * .38f, maxHeight * ratio)
                        Image(layer.bitmap.asImageBitmap(), null,
                            Modifier.size(width, width / ratio).clip(PrologueTokens.CardShape),
                            contentScale = ContentScale.Fit)
                    }
                } else {
                    Image(layer.bitmap.asImageBitmap(), null, Modifier.fillMaxSize(),
                        alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
                }
            }
        }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to PrologueTokens.Background.copy(alpha = .93f), .24f to PrologueTokens.Background.copy(alpha = .82f),
            .44f to PrologueTokens.Background.copy(alpha = .66f), .68f to PrologueTokens.Background.copy(alpha = .08f),
            .78f to Color.Transparent,
        )))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to PrologueTokens.Background.copy(alpha = .68f), .12f to PrologueTokens.Background.copy(alpha = .43f),
            .20f to Color.Transparent,
            .62f to Color.Transparent, .82f to PrologueTokens.Background.copy(alpha = .45f),
            .94f to PrologueTokens.Background.copy(alpha = .88f), 1f to PrologueTokens.Background,
        )))
    }
}

internal fun homeHeroHeight(viewportHeight: Dp) = (viewportHeight * .74f).coerceAtLeast(270.dp)

internal const val HOME_HISTORY_FOCUS = -2
private const val HomePosterCount = 6
private val HomePosterGap = 20.dp
private val HomeSectionGap = 48.dp
private val HomeFocusInset = 4.dp

internal data class HomeRow(
    val key: String,
    val title: String,
    val films: List<Film>,
    val works: Map<String, dev.prologue.TmdbWork> = emptyMap(),
) {
    companion object {
        fun tmdb(key: String, title: String, works: List<dev.prologue.TmdbWork>) =
            HomeRow(key, title, works.map { it.film }, works.associateBy { it.film.id })
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun HomeScreen(
    rowScroll: MutableMap<String, LazyListState>,
    rows: List<HomeRow>,
    open: (Film, dev.prologue.TmdbWork?, Int, String) -> Unit,
    hero: HomeSlide?,
    returningMotion: State<Float>? = null,
    history: WatchHistory,
    continueTitles: Map<Pair<String, String>, String>,
    configurationSite: Boolean,
    resumeKey: String?,
    resume: (WatchRecord) -> Unit,
    site: String?,
    loading: Boolean,
    error: Boolean,
    scrollState: ScrollState,
    returnKey: String?,
    returnIndex: Int?,
    focusRestored: () -> Unit,
    play: (Film) -> Unit,
    moveHero: (Int) -> Unit,
    homeTabFocus: FocusRequester,
    homeContentFocus: FocusRequester,
    configure: () -> Unit,
    retry: () -> Unit,
) {
    val records = history.continueRecords
    val historyState = rememberLazyListState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var removing by remember { mutableStateOf<WatchRecord?>(null) }
    var focusAfterRemoval by remember { mutableStateOf(false) }
    LaunchedEffect(focusAfterRemoval) {
        if (focusAfterRemoval) {
            withFrameNanos { }
            homeTabFocus.requestFocus()
            focusAfterRemoval = false
        }
    }
    val pendingRemoval = removing
    androidx.compose.runtime.DisposableEffect(pendingRemoval) {
        val dialog = pendingRemoval?.let { record ->
            android.app.AlertDialog.Builder(context, R.style.PrologueDialog)
                .setTitle("移除观看记录")
                .setMessage(record.title)
                .setNegativeButton("取消", null)
                .setPositiveButton("移除") { _, _ ->
                    history.remove(record)
                    focusAfterRemoval = true
                }
                .setOnDismissListener { removing = null }
                .show()
        }
        onDispose {
            dialog?.setOnDismissListener(null)
            dialog?.dismiss()
        }
    }
    val historyFocus = remember(records.map { it.groupKey }) { List(records.size) { FocusRequester() } }
    var lastHistory by remember(historyState) { mutableIntStateOf(-1) }
    val restoreHistory = records.indexOfFirst { it.groupKey == resumeKey }.takeIf { returnIndex == HOME_HISTORY_FOCUS && it >= 0 }
    val indexedRow = returnIndex?.takeIf { it < HOME_HISTORY_FOCUS }
        ?.let { (-it + 999) / 1_000 - 1 }
    val restoreRow = returnKey?.let { target ->
        rows.indexOfFirst { row -> row.films.any { "${row.key}:${it.id}" == target } }.takeIf { it >= 0 }
            ?: rows.indexOfFirst { it.films.isNotEmpty() && target.startsWith("${it.key}:") }.takeIf { it >= 0 }
    } ?: indexedRow?.takeIf { it in rows.indices && rows[it].films.isNotEmpty() }
    val restoreEntry = (indexedRow != null && restoreRow == null) || returnIndex == -1 || (returnIndex == HOME_HISTORY_FOCUS && restoreHistory == null)
    fun rowTarget(state: LazyListState, requesters: List<FocusRequester>, last: Int): FocusRequester? {
        val visible = state.layoutInfo.visibleItemsInfo
        return (visible.firstOrNull { it.index == last } ?: visible.firstOrNull())
            ?.let { requesters.getOrNull(it.index) }
    }
    if (hero == null && records.isEmpty() && rows.none { it.films.isNotEmpty() }) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space16),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    when {
                        loading && site == "TMDB" -> "正在加载 TMDB 推荐"
                        loading -> "正在加载影片"
                        error -> "暂时无法加载影片"
                        site == null -> "选择影视源"
                        else -> "这个站点暂无影片"
                    },
                    color = if (error) PrologueTokens.Error else PrologueTokens.TextPrimary,
                    fontSize = PrologueTokens.PageTitle,
                )
                if (loading) DetailSpinner(24) else HomeButton(
                    label = if (error && site != null) "重试" else "打开设置",
                    modifier = Modifier.pageFocus(restoreEntry, homeContentFocus, focusRestored)
                        .focusProperties {
                            up = homeTabFocus
                            down = FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        },
                    primary = true,
                    onClick = if (error && site != null) retry else configure,
                )
            }
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val heroHeight = homeHeroHeight(maxHeight)
        val posterWidth = ((maxWidth - PrologueTokens.Space40 * 2 - HomePosterGap * (HomePosterCount - 1))
            / HomePosterCount).coerceAtLeast(1.dp)
        Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
            val hasEntry = hero != null || !configurationSite && !loading
            if (hasEntry) {
                val entryModifier = Modifier.pageFocus(restoreEntry, homeContentFocus, focusRestored)
                    .focusProperties {
                        up = homeTabFocus
                        left = FocusRequester.Cancel
                        right = FocusRequester.Cancel
                        down = rowTarget(historyState, historyFocus, lastHistory)
                            ?: FocusRequester.Default
                    }
                if (hero != null) {
                    HomeHero(hero, Modifier.fillMaxWidth().height(heroHeight).homeFlightLayer(returningMotion, returning = true), entryModifier,
                        move = moveHero) { play(hero.film) }
                } else {
                    Box(Modifier.fillMaxWidth().padding(PrologueTokens.Space40)) {
                        HomeButton(if (error) "重试" else "打开设置", entryModifier, true,
                            if (error && site != null) retry else configure)
                    }
                }
            }
            if (records.isNotEmpty()) {
                Box(Modifier.padding(start = PrologueTokens.Space40, end = PrologueTokens.Space40, top = PrologueTokens.Space8)) {
                    SectionTitle("继续观看")
                }
                Spacer(Modifier.height(15.dp))
                RestoreListFocus(historyState, restoreHistory, records.size)
                LazyRow(
                    state = historyState,
                    modifier = Modifier.focusGroup(),
                    contentPadding = PaddingValues(horizontal = PrologueTokens.Space40, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    itemsIndexed(records, key = { _, record -> record.groupKey }) { index, record ->
                        val title = continueTitles[record.source to record.filmId] ?: record.title
                        ContinueCard(record, title, history, Modifier.pageFocus(index == restoreHistory, historyFocus[index], focusRestored)
                            .focusProperties {
                                up = if (hasEntry) homeContentFocus else homeTabFocus
                                down = FocusRequester.Default
                                if (index == 0) left = FocusRequester.Cancel
                                if (index == records.lastIndex) right = FocusRequester.Cancel
                            }.onFocusChanged { if (it.isFocused) lastHistory = index },
                            onLongClick = { removing = record }, onClick = { resume(record) })
                    }
                }
            }
            val visibleRows = rows.withIndex().filter { it.value.films.isNotEmpty() }
            visibleRows.forEachIndexed { position, (index, row) ->
                val gap = if (position > 0 || records.isNotEmpty()) HomeSectionGap else PrologueTokens.Space8
                Spacer(Modifier.height(gap))
                key(row.key) {
                    val base = -1_000 * (index + 1)
                    val restore = if (index == restoreRow && row.films.isNotEmpty()) {
                        row.films.indexOfFirst { "${row.key}:${it.id}" == returnKey }.takeIf { it >= 0 }
                            ?: ((returnIndex ?: base) + 1_000 * ((indexedRow ?: index) + 1)).coerceIn(row.films.indices)
                    } else null
                    // Lazy layout info changes on each layout pass. Resolve the
                    // visible history target when Compose searches for focus.
                    val above: (() -> FocusRequester)? = if (position == 0) {
                        {
                            rowTarget(historyState, historyFocus, lastHistory)
                                ?: if (hasEntry) homeContentFocus else homeTabFocus
                        }
                    } else null
                    HomePosterRow(row, rowScroll.getOrPut(row.key) { LazyListState() }, posterWidth, base, restore, above, position == visibleRows.lastIndex,
                        focusRestored, open)
                }
            }
            Spacer(Modifier.height(PrologueTokens.Space48))
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun HomePosterRow(
    row: HomeRow,
    state: LazyListState,
    posterWidth: Dp,
    focusBase: Int,
    returnIndex: Int?,
    above: (() -> FocusRequester)?,
    lastRow: Boolean,
    focusRestored: () -> Unit,
    open: (Film, dev.prologue.TmdbWork?, Int, String) -> Unit,
) {
    Box(Modifier.padding(horizontal = PrologueTokens.Space40)) { SectionTitle(row.title) }
    Spacer(Modifier.height(15.dp))
    RestoreListFocus(state, returnIndex, row.films.size)
    var visible by remember { mutableStateOf(false) }
    val load = LocalHomeArtworkRequests.current && visible
    if (load) PrefetchHomePosters(state, posterWidth, row.films, row.works)
    LazyRow(
        state = state,
        modifier = Modifier.onGloballyPositioned { coordinates ->
            val y = coordinates.positionInRoot().y
            visible = y < coordinates.findRootCoordinates().size.height && y + coordinates.size.height > 0
        }.padding(horizontal = PrologueTokens.Space40 - HomeFocusInset).focusGroup(),
        contentPadding = PaddingValues(start = HomeFocusInset, end = HomeFocusInset, top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(HomePosterGap),
    ) {
        itemsIndexed(row.films, key = { _, film -> film.id }) { index, film ->
            val work = row.works[film.id]
            Poster(
                film, posterWidth, Modifier.pageFocus(returnIndex == index, focusRestored)
                    .focusProperties {
                        if (above != null) up = above()
                        if (lastRow) down = FocusRequester.Cancel
                        if (index == 0) left = FocusRequester.Cancel
                        if (index == row.films.lastIndex) right = FocusRequester.Cancel
                    },
                rating = work?.displayRating(), image = work?.poster, homeStyle = true, loadPoster = load,
                bottomFocusInset = if (lastRow) PrologueTokens.Space48 else 0.dp,
                onClick = { open(film, work, focusBase + index, row.key) },
            )
        }
    }
}

@Composable
private fun SectionTitle(label: String) {
    Text(
        label, Modifier.semantics { heading() }, color = PrologueTokens.TextPrimary,
        fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeHero(
    slide: HomeSlide, modifier: Modifier, playModifier: Modifier = Modifier,
    move: (Int) -> Unit = {}, interactive: Boolean = true, departure: State<Float>? = null, play: () -> Unit = {},
) {
    val titleSlotHeight = with(LocalDensity.current) {
        maxOf(72.dp + 12.dp + 40.sp.toDp(), 88.sp.toDp())
    }
    val heroBounds = remember { BringIntoViewRequester() }
    var actionsFocused by remember { mutableStateOf(false) }
    LaunchedEffect(actionsFocused) {
        if (actionsFocused) heroBounds.bringIntoView()
    }
    Box(modifier.bringIntoViewRequester(heroBounds)) {
        val actionLabel = when {
            slide.work != null -> "查找片源"
            slide.film.category.contains("剧") -> "播放剧集"
            else -> "播放影片"
        }
        val bottomSpace = 42.dp
        Column(Modifier.align(Alignment.BottomStart)
            .padding(start = PrologueTokens.Space40, top = PrologueTokens.Space16, bottom = bottomSpace)
            .fillMaxWidth(.46f)) {
            if (slide.stack != null) SourceStackInfo(slide.film) else Crossfade(Triple(slide.film, slide.logo, if (slide.titlePending) "" else slide.displayTitle), animationSpec = TvMotion.hero(),
                label = "hero information") { (film, bitmap, title) ->
                Column {
                    Box(Modifier.fillMaxWidth().height(titleSlotHeight).homeFlightLayer(departure, end = .54f), contentAlignment = Alignment.BottomStart) {
                        if (bitmap != null) {
                            Column(Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                LogoArtwork(bitmap, null, maxHeight = 128.dp, home = true)
                                Text(title, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Metadata,
                                    lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else if (title.isNotEmpty()) {
                            HeroTitle(title)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    val metadata = listOf(film.year, film.genre.ifBlank { film.category })
                        .filter { it.isNotBlank() }.joinToString("  ·  ")
                    val density = LocalDensity.current
                    Row(Modifier.homeFlightLayer(departure, end = .44f).height(with(density) { (PrologueTokens.Metadata * 1.35f).toDp() }),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        slide.work?.takeIf { it.film.id == film.id }?.displayRating()?.let { TmdbScore(it) }
                        Text(metadata, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Metadata,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    val lineHeight = 21.sp
                    Text(film.summary, Modifier.homeFlightLayer(departure, end = .44f).widthIn(max = 410.dp).height(with(density) { (lineHeight * 2).toDp() }),
                        color = PrologueTokens.TextPrimary.copy(alpha = .87f), fontSize = PrologueTokens.Body,
                        lineHeight = lineHeight, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (interactive) HeroPlayButton(
                Modifier.padding(top = 18.dp).then(playModifier)
                    .onPreviewKeyEvent { event ->
                        val direction = when (event.key) {
                            Key.DirectionLeft -> -1
                            Key.DirectionRight -> 1
                            else -> return@onPreviewKeyEvent false
                        }
                        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) move(direction)
                        true
                    }.onFocusChanged { actionsFocused = it.isFocused },
                focused = actionsFocused, label = actionLabel, onClick = play,
            ) else Row(
                Modifier.padding(top = 18.dp).homeFlightLayer(departure, end = .32f).size(PrologueTokens.HeroPlay.Width, PrologueTokens.ButtonHeight)
                    .background(mistFocus(false), CircleShape),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(if (slide.work == null) R.drawable.ic_action_play else R.drawable.ic_action_search), null, Modifier.size(PrologueTokens.ButtonIcon),
                    tint = mistOnFocus(false))
                Text(actionLabel, color = mistOnFocus(false), fontSize = PrologueTokens.ButtonText)
            }
        }
        if (interactive && slide.count > 1) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(end = PrologueTokens.Space40, bottom = 26.dp)
                    .clearAndSetSemantics { contentDescription = "轮播第 ${slide.slot + 1} 张，共 ${slide.count} 张" },
                horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(64.dp).height(2.dp).background(Color.White.copy(alpha = .26f))) {
                    Box(Modifier.fillMaxWidth((slide.slot + 1f) / slide.count).fillMaxHeight()
                        .background(PrologueTokens.Accent))
                }
                Text("${slide.slot + 1} / ${slide.count}", color = PrologueTokens.TextSecondary,
                    fontSize = PrologueTokens.Caption, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ContinueCard(
    record: WatchRecord, title: String, history: WatchHistory, modifier: Modifier,
    onLongClick: () -> Unit, onClick: () -> Unit,
) {
    val cover = remember(history, record.key, record.line, record.episodeId) { history.cover(record) }
    val version = history.coverVersion
    val frame by produceState<android.graphics.Bitmap?>(null, cover, version) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(cover.path) }
    }
    val progress = if (record.duration > 0 && record.position > 0) {
        (record.position.toFloat() / record.duration).coerceAtMost(1f)
    } else null
    var focused by remember { mutableStateOf(false) }
    val focusAmount = animateFloatAsState(
        if (focused) 1f else 0f, TvMotion.focus(focused), label = "watch cover focus",
    )
    val shape = PrologueTokens.CardShape
    Column(Modifier.width(204.dp).keepHomeCardVisible(focused)) {
        Surface(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier.fillMaxWidth().aspectRatio(16f / 9f)
                .semantics {
                    contentDescription = listOf(title, record.episode).filter(String::isNotBlank).distinct().joinToString("，")
                    progress?.let { stateDescription = "已观看 ${(it * 100).toInt()}%" }
                }.onFocusChanged { focused = it.isFocused }
                .graphicsLayer {
                    scaleX = 1f + (PrologueTokens.FocusScale - 1f) * focusAmount.value
                    scaleY = scaleX
                },
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(containerColor = PrologueTokens.Surface,
                focusedContainerColor = PrologueTokens.Surface),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        ) {
            Box(Modifier.fillMaxSize().clip(shape)) {
                frame?.let { Image(it.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                if (progress != null) {
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp)
                        .background(Color.Black.copy(alpha = .55f)))
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(progress).height(PrologueTokens.CardProgressHeight)
                        .background(Color.White.copy(alpha = .72f)))
                }
                if (frame == null) {
                    Text(title, Modifier.align(Alignment.CenterStart).padding(horizontal = 16.dp),
                        color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Body,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                CardFocusRim(Modifier.matchParentSize(), focusAmount, shape)
            }
        }
        HomeCardTitle(title, focused)
        val subtitle = remember(record, title) {
            val remaining = (record.duration - record.position).coerceAtLeast(0)
            val time = when {
                record.duration <= 0 -> null
                remaining == 0L -> "已看完"
                remaining < 60_000 -> "还剩不到 1 分钟"
                else -> "还剩 ${(remaining + 59_999) / 60_000} 分钟"
            }
            listOfNotNull(record.episode.takeIf { it.isNotBlank() && it != title && it != record.title }, time)
                .joinToString(" · ")
        }
        if (subtitle.isNotEmpty()) {
            Text(subtitle, Modifier.padding(top = 3.dp), color = PrologueTokens.TextSecondary,
                fontSize = PrologueTokens.Metadata, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeCardTitle(title: String, focused: Boolean, top: Dp = 12.dp) {
    var scrolling by remember(title, focused) { mutableStateOf(false) }
    LaunchedEffect(title, focused) {
        if (focused) {
            delay(600)
            scrolling = true
        }
    }
    Text(
        title,
        Modifier.fillMaxWidth().padding(top = top)
            .then(if (scrolling) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 0)
                else Modifier),
        color = if (focused) Color.White else PrologueTokens.TextPrimary,
        fontSize = PrologueTokens.Body, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
        maxLines = 1, softWrap = false,
        overflow = if (scrolling) TextOverflow.Clip else TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.keepHomeCardVisible(focused: Boolean, bottomInset: Dp = 0.dp): Modifier {
    val bounds = remember { BringIntoViewRequester() }
    var cardSize by remember { mutableStateOf(IntSize.Zero) }
    val inset = with(LocalDensity.current) { 6.dp.toPx() }
    val bottom = with(LocalDensity.current) { maxOf(inset, bottomInset.toPx()) }
    LaunchedEffect(focused, inset, bottom) {
        if (focused) {
            val size = snapshotFlow { cardSize }.first { it != IntSize.Zero }
            bounds.bringIntoView(Rect(-inset, -inset, size.width + inset, size.height + bottom))
        }
    }
    return onSizeChanged { cardSize = it }.bringIntoViewRequester(bounds)
}

@Composable
private fun HeroTitle(title: String) {
    val display = remember(title) { title.replace(Regex("\\s+"), " ").trim() }
    val length = remember(display) { display.length + display.count { it.code > 0x7f } }
    val size = when {
        length <= 12 -> 54.sp
        length <= 18 -> 46.sp
        length <= 24 -> PrologueTokens.HeroTitle
        else -> PrologueTokens.HeroTitleCompact
    }
    Text(
        display, color = PrologueTokens.TextPrimary, fontSize = size, lineHeight = size * 1.1f,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HeroPlayButton(modifier: Modifier, focused: Boolean, label: String, onClick: () -> Unit) {
    val shape = CircleShape
    val focusAmount by animateFloatAsState(
        if (focused) 1f else 0f, TvMotion.buttonFocus(focused), label = "play focus",
    )
    val fill = lerp(mistRest(MistRole.Primary), mistFocus(false), focusAmount)
    val ink = lerp(PrologueTokens.TextPrimary, mistOnFocus(false), focusAmount)
    Button(
        onClick = onClick,
        modifier = modifier.size(PrologueTokens.HeroPlay.Width, PrologueTokens.ButtonHeight).graphicsLayer {
            scaleX = 1f + PrologueTokens.HeroPlay.FocusScaleIncrease * focusAmount
            scaleY = scaleX
            this.shape = shape
        },
        shape = ButtonDefaults.shape(shape = shape),
        border = ButtonDefaults.border(focusedBorder = Border.None, pressedBorder = Border.None),
        colors = ButtonDefaults.colors(containerColor = fill, focusedContainerColor = fill,
            pressedContainerColor = mistPressed(false), contentColor = ink, focusedContentColor = ink,
            pressedContentColor = mistOnFocus(false)),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        contentPadding = PaddingValues(horizontal = PrologueTokens.ButtonPadding),
    ) {
        Row(
            Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(if (label == "查找片源") R.drawable.ic_action_search else R.drawable.ic_action_play),
                null, Modifier.size(PrologueTokens.ButtonIcon))
            Text(label, fontSize = PrologueTokens.ButtonText, fontWeight = FontWeight.Normal)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HomeButton(label: String, modifier: Modifier, primary: Boolean, onClick: () -> Unit) {
    MistButton(onClick, modifier, role = if (primary) MistRole.Primary else MistRole.Secondary,
        focusedScale = PrologueTokens.FocusScale) {
        Text(label, fontSize = PrologueTokens.ButtonText, fontWeight = FontWeight.Normal)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun Poster(
    film: Film,
    width: Dp,
    modifier: Modifier,
    rating: String?,
    image: dev.prologue.TmdbImage?,
    showMetadata: Boolean = true,
    portraitOnly: Boolean = false,
    homeStyle: Boolean = false,
    loadPoster: Boolean = true,
    bottomFocusInset: Dp = 0.dp,
    supporting: (@Composable () -> Unit)? = null,
    posterContent: (@Composable () -> Unit)? = null,
    catalogCard: Boolean = false,
    placement: Modifier = Modifier,
    showPlaceholderTitle: Boolean = true,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = if (homeStyle) PrologueTokens.Poster.HomeShape else PrologueTokens.CardShape
    val navigation = LocalRapidNavigation.current
    val fastFocus = remember(focused) { navigation.value }
    val focusAmount = animateFloatAsState(
        if (focused) 1f else 0f, if (fastFocus) androidx.compose.animation.core.snap() else TvMotion.focus(focused), label = "poster focus",
    )
    val imageFrame: @Composable (Modifier) -> Unit = { frame ->
        Box(frame.clip(shape)) {
            if (showPlaceholderTitle) Text(
                film.title, Modifier.align(Alignment.Center).padding(PrologueTokens.Space8)
                    .then(if (catalogCard) Modifier.clearAndSetSemantics { } else Modifier),
                color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Metadata,
                maxLines = 4, overflow = TextOverflow.Ellipsis,
            )
            if (posterContent != null) {
                posterContent()
            } else {
                Artwork(film.poster, posterDecodeSize(width), Modifier.matchParentSize(), preferred = image, home = true, portraitOnly = portraitOnly,
                    allowLoad = loadPoster && (!homeStyle || LocalHomeArtworkRequests.current))
            }
            val today = LocalPosterDate.current
            if (!homeStyle && remember(film.year, film.premiere, today) { film.upcoming(today) }) {
                Text(if (film.category.contains("剧")) "即将开播" else "即将上映",
                    Modifier.align(Alignment.TopStart).padding(6.dp)
                        .background(PrologueTokens.BackgroundDeep.copy(alpha = .88f), PrologueTokens.ControlShape)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    color = PrologueTokens.TextPrimary, fontSize = PrologueTokens.Caption)
            }
            CardFocusRim(Modifier.matchParentSize(), focusAmount, shape)
        }
    }
    if (catalogCard) {
        // Including the label and focus bleed in the target lets the grid reveal the entire card.
        Surface(onClick = onClick, modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            shape = ClickableSurfaceDefaults.shape(RectangleShape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent, focusedContainerColor = Color.Transparent,
                pressedContainerColor = Color.Transparent,
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.width(width).padding(vertical = 5.dp)) {
                    imageFrame(Modifier.fillMaxWidth().aspectRatio(PrologueTokens.PosterRatio).graphicsLayer {
                        scaleX = 1f + (PrologueTokens.FocusScale - 1f) * focusAmount.value
                        scaleY = scaleX
                    }.background(PrologueTokens.Surface, shape))
                    HomeCardTitle(film.title, focused, top = 8.dp)
                }
            }
        }
        return
    }
    val column = placement.width(width)
    Column(if (homeStyle) column.keepHomeCardVisible(focused, bottomFocusInset) else column) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth().aspectRatio(PrologueTokens.PosterRatio)
                .onFocusChanged { focused = it.isFocused }
                .graphicsLayer {
                    scaleX = 1f + (PrologueTokens.FocusScale - 1f) * focusAmount.value
                    scaleY = scaleX
                },
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = PrologueTokens.Surface,
                focusedContainerColor = PrologueTokens.Surface,
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        ) { imageFrame(Modifier.fillMaxSize()) }
        HomeCardTitle(film.title, focused)
        val year = film.year.trim().take(4).takeIf { it.length == 4 && it.all(Char::isDigit) && it != "0000" }
        val score = rating?.takeIf { it.toDoubleOrNull()?.let { value -> value > 0 && value <= 10 } == true }
        if (showMetadata && (year != null || score != null)) {
            Row(Modifier.padding(top = if (homeStyle) PrologueTokens.Space4 else 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (year != null) Text(year, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Caption)
                if (score != null) TmdbScore(score, compact = true)
            }
        }
        supporting?.invoke()
    }
}

@Composable
private fun CardFocusRim(modifier: Modifier, amount: State<Float>, shape: androidx.compose.ui.graphics.Shape) {
    val opacity = .9f * amount.value
    if (opacity > 0f) {
        Box(modifier.border(PrologueTokens.FocusBorder, PrologueTokens.FocusOutline.copy(alpha = opacity), shape))
    }
}

@Composable
internal fun HomeExitHint(modifier: Modifier = Modifier) {
    TvNotice("再按一次返回键退出 PROLOGUE", modifier)
}

@Composable
internal fun TvNotice(message: String, modifier: Modifier = Modifier, loading: Boolean = false) {
    Row(modifier
        .background(PrologueTokens.BackgroundDeep.copy(alpha = .94f), PrologueTokens.ControlShape)
        .semantics { liveRegion = LiveRegionMode.Polite }
        .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (loading) DetailSpinner(16)
        Text(message, color = PrologueTokens.TextPrimary,
            fontSize = PrologueTokens.Body, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun TmdbScore(score: String, compact: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Image(androidx.compose.ui.res.painterResource(dev.prologue.R.drawable.tmdb_attribution), "TMDB",
            Modifier.width(if (compact) 44.dp else 68.dp).aspectRatio(273f / 36f))
        Text(score, color = PrologueTokens.TextPrimary, fontWeight = FontWeight.Medium,
            fontSize = if (compact) PrologueTokens.Caption else PrologueTokens.Metadata, maxLines = 1)
    }
}

internal val LocalPosterDate = staticCompositionLocalOf { dev.prologue.homeDates().today }
