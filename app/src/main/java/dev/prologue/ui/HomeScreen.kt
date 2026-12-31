package dev.prologue.ui

import android.graphics.BitmapFactory
import dev.prologue.displayRating
import dev.prologue.upcoming
import dev.prologue.playback.WatchHistory
import dev.prologue.playback.WatchRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.res.painterResource
import dev.prologue.R
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntSize
import androidx.tv.material3.*
import dev.prologue.model.Film
import dev.prologue.navigation.*

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun TopNavigation(
    page: Page,
    requestFocus: Boolean,
    restoreControl: Page?,
    onFocusRestored: () -> Unit,
    tabFocus: List<FocusRequester>,
    homeContentFocus: FocusRequester?,
    onNavigationFocusChanged: (Boolean) -> Unit,
    homeScroll: ScrollState,
    modifier: Modifier = Modifier,
    catalogContentFocus: FocusRequester? = null,
    updateFocus: FocusRequester? = null,
    updateAvailable: Boolean = false,
    campaignLogo: android.graphics.Bitmap? = null,
    campaignDecoration: android.graphics.Bitmap? = null,
    campaignFade: Boolean = false,
    holiday: dev.prologue.OperationsSnapshot? = null,
    holidayMotion: Boolean = false,
    onSelect: (Page) -> Unit,
) {
    val tabs = Page.controls
    val isHome = page == Page.Home
    val spacing = 18.dp
    val tabWidth = tvRow(76.dp)
    val tabHeight = tvRow(36.dp)
    val height = tvRow(34.dp)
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
            .onFocusChanged {
                onNavigationFocusChanged(it.hasFocus)
            }
            .focusGroup(),
        contentAlignment = Alignment.CenterStart,
    ) {
        val centerStart = (maxWidth - tabWidth * 2 - spacing) / 2
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterStart) {
            val theme = holiday?.themeArtwork?.takeIf { it.theme.navEnabled }
            val themeFull = theme?.theme?.nav?.fullBrand == true
            val fullDecoration = holiday?.campaign?.fullBrandDecoration == true
            if (theme == null && campaignDecoration != null && fullDecoration) {
                BrandDecoration(campaignDecoration, Modifier.size(244.dp, 54.dp), campaignFade, opacity = .38f)
            }
            val scene = holiday?.campaign?.scene
            val sceneNavigation = scene?.layers?.any { !it.opening } == true
            if (theme == null && holiday != null && sceneNavigation && scene?.fullBrand == true) {
                HolidayCanvas(holiday, Modifier.align(Alignment.TopStart).offset(y = (-10).dp)
                    .requiredSize(244.dp, 54.dp), animate = holidayMotion)
            }
            if (theme != null && themeFull) ThemeNavigationCanvas(theme,
                Modifier.align(Alignment.TopStart).offset(y = 2.dp).requiredSize(244.dp, 68.dp), holidayMotion)
            if (campaignLogo != null) Image(
                bitmap = remember(campaignLogo) { campaignLogo.asImageBitmap() },
                contentDescription = "PROLOGUE 序幕",
                modifier = Modifier.size(width = 132.dp, height = 36.dp),
                contentScale = ContentScale.Fit,
            ) else Image(
                painter = painterResource(R.drawable.prologue_wordmark_light),
                contentDescription = "PROLOGUE 序幕",
                modifier = Modifier.size(width = 132.dp, height = 36.dp),
                contentScale = ContentScale.Fit,
            )
            if (theme != null && !themeFull) {
                ThemeNavigationCanvas(theme,
                    Modifier.align(Alignment.TopStart).offset(y = 2.dp).requiredSize(244.dp, 68.dp), holidayMotion)
            } else if (theme == null && holiday != null && sceneNavigation && scene?.fullBrand != true) {
                HolidayCanvas(holiday, Modifier.align(Alignment.TopStart).offset(y = (-10).dp).requiredSize(244.dp, 54.dp), animate = holidayMotion)
            } else if (theme == null && campaignDecoration != null && !fullDecoration) {
                BrandDecoration(campaignDecoration, Modifier.offset(x = 144.dp).size(84.dp, 30.dp), campaignFade)
            }
        }
        for ((index, tab) in tabs.withIndex()) {
            val selected = page == tab
            val action = tab !in Page.tabs
            var focused by remember(tab) { mutableStateOf(false) }
            val focusScale by animateFloatAsState(if (action && focused) 1.04f else 1f,
                animationSpec = TvMotion.navigation(), label = "navigation focus scale")
            val focusShadow by animateDpAsState(if (action && focused) 3.dp else 0.dp,
                animationSpec = TvMotion.navigation(), label = "navigation focus shadow")
            val mainTabInk by animateColorAsState(
                Color.White.copy(alpha = if (selected || focused) 1f else .55f),
                animationSpec = TvMotion.navigation(), label = "main tab text",
            )
            val buttonFill by animateColorAsState(
                if (focused) Color(0xFFF4F4F1).copy(alpha = .93f)
                else if (action && selected) Color.White.copy(alpha = .12f) else Color.Transparent,
                animationSpec = TvMotion.navigation(), label = "navigation surface")
            val buttonInk by animateColorAsState(
                if (focused) Color(0xFF15171A)
                else Color.White.copy(alpha = if (selected) 1f else if (action) .65f else .55f),
                animationSpec = TvMotion.navigation(), label = "navigation text")
            val interactionSource = remember(tab) { androidx.compose.foundation.interaction.MutableInteractionSource() }
            val pressed by interactionSource.collectIsPressedAsState()
            val mainGlow = if (!action) animateFloatAsState(
                if (focused) if (pressed) .22f else .15f else 0f,
                animationSpec = TvMotion.indicatorVisibility(focused), label = "navigation focus glow",
            ) else null
            val start = if (action) maxWidth - height - (height + 8.dp) * (tabs.lastIndex - index)
                else centerStart + (tabWidth + spacing) * index
            Button(
                modifier = Modifier.offset(x = start)
                    .size(if (action) height else tabWidth, if (action) height else tabHeight)
                    .then(if (mainGlow != null) Modifier.navigationFocusGlow(mainGlow) else Modifier)
                    .pageFocus(requestFocus && tab == (restoreControl ?: page), tabFocus[index], onFocusRestored)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused && !action && !selected) onSelect(tab)
                    }
                    .graphicsLayer {
                        scaleX = focusScale
                        scaleY = focusScale
                        shape = CircleShape
                        shadowElevation = if (TvMotion.compact) 0f else focusShadow.toPx()
                        clip = false
                    }
                    .focusProperties {
                        left = tabFocus.getOrNull(index - 1) ?: FocusRequester.Cancel
                        right = tabFocus.getOrNull(index + 1) ?: updateFocus ?: FocusRequester.Cancel
                        up = if (tab == Page.Home && updateAvailable)
                            updateFocus ?: tabFocus[Page.controls.indexOf(Page.Settings)] else FocusRequester.Cancel
                        down = if (isHome) homeContentFocus ?: FocusRequester.Cancel
                            else catalogContentFocus ?: FocusRequester.Default
                    }.semantics { this.selected = selected },
                onClick = { onSelect(tab) },
                interactionSource = interactionSource,
                shape = ButtonDefaults.shape(shape = CircleShape),
                border = ButtonDefaults.border(focusedBorder = Border.None, focusedDisabledBorder = Border.None),
                colors = ButtonDefaults.colors(
                    containerColor = if (action) buttonFill else Color.Transparent,
                    focusedContainerColor = if (action) buttonFill else Color.Transparent,
                    pressedContainerColor = if (action) Color(0xFFE1E1DF) else Color.Transparent,
                    contentColor = if (action) buttonInk else mainTabInk,
                    focusedContentColor = if (action) buttonInk else mainTabInk,
                    pressedContentColor = if (action) Color(0xFF15171A) else mainTabInk,
                ),
                scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f), contentPadding = PaddingValues(0.dp),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (action) {
                        val icon = if (tab == Page.Search) R.drawable.ic_action_search else R.drawable.ic_action_settings
                        Icon(painterResource(icon), tab.label, Modifier.size(tvIcon(19.dp)))
                    } else {
                        Text(tab.label, fontSize = tvControlText(17.sp), color = mainTabInk,
                            fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1)
                    }
                }
            }
            if (tab == Page.Settings && updateAvailable) {
                UpdateLight(Modifier.offset(x = start + height - 12.dp, y = -height / 2 + 5.dp))
            }
        }
    }
}

@Composable
private fun BrandDecoration(
    bitmap: android.graphics.Bitmap, modifier: Modifier, fade: Boolean, opacity: Float = 1f,
) = key(bitmap) {
    val alpha = remember { androidx.compose.animation.core.Animatable(if (fade) 0f else 1f) }
    LaunchedEffect(fade) {
        if (fade) alpha.animateTo(1f, TvMotion.control()) else alpha.snapTo(1f)
    }
    Image(remember(bitmap) { bitmap.asImageBitmap() }, null, modifier.graphicsLayer { this.alpha = alpha.value * opacity },
        contentScale = ContentScale.Fit)
}

internal const val HomeBackdropHeightFraction = .73f

@Composable
internal fun HomeBackdrop(slide: HomeSlide, modifier: Modifier) {
    slide.stack?.let {
        SourceStackBackdrop(it, modifier)
        return
    }
    val homeBackground = LocalHomeBackground.current
    Box(modifier.background(homeBackground)) {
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
                Spacer(Modifier.fillMaxSize().background(homeBackground))
            } else {
                val portrait = layer.origin == ArtworkOrigin.Poster
                if (portrait) {
                    BoxWithConstraints(Modifier.fillMaxSize().background(homeBackground).padding(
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
            0f to homeBackground.copy(alpha = .93f), .24f to homeBackground.copy(alpha = .82f),
            .44f to homeBackground.copy(alpha = .66f), .68f to homeBackground.copy(alpha = .08f),
            .78f to Color.Transparent,
        )))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to homeBackground.copy(alpha = .68f), .12f to homeBackground.copy(alpha = .43f),
            .20f to Color.Transparent,
            .62f to Color.Transparent, .82f to homeBackground.copy(alpha = .45f),
            .94f to homeBackground.copy(alpha = .88f), 1f to homeBackground,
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
    focusResume: (String?) -> Unit,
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
    val latestRows by rememberUpdatedState(rows)
    var focusedCampaignRow by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(rows, focusedCampaignRow) {
        val row = focusedCampaignRow ?: return@LaunchedEffect
        if (rows.any { it.key == row && it.films.isNotEmpty() }) return@LaunchedEffect
        withFrameNanos { }
        if (hero != null) homeContentFocus.requestFocus() else homeTabFocus.requestFocus()
        focusedCampaignRow = null
    }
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
    } ?: indexedRow?.takeIf { returnKey?.startsWith("operations:") != true && it in rows.indices && rows[it].films.isNotEmpty() }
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
        val cardScale = LocalTvSizeProfile.current.height
        val posterWidth = (((maxWidth - PrologueTokens.Space40 * 2 - HomePosterGap * HomePosterCount)
            / (HomePosterCount + .36f)) * cardScale).coerceAtLeast(1.dp)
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
                            }.onFocusChanged {
                                if (it.isFocused) lastHistory = index
                                if (it.isFocused || lastHistory == index) focusResume(if (it.isFocused) record.source else null)
                            },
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
                        focusRestored, open, onRowFocus = if (row.key.startsWith("operations:")) { hasFocus ->
                            if (hasFocus) focusedCampaignRow = row.key
                            else if (focusedCampaignRow == row.key && latestRows.any { it.key == row.key && it.films.isNotEmpty() }) {
                                focusedCampaignRow = null
                            }
                        } else null)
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
    onRowFocus: ((Boolean) -> Unit)? = null,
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
        }.padding(horizontal = PrologueTokens.Space40 - HomeFocusInset)
            .then(if (onRowFocus != null) Modifier.onFocusChanged { onRowFocus(it.hasFocus) } else Modifier)
            .focusGroup(),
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
                rating = null, image = work?.poster, homeStyle = true, loadPoster = load,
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
    val preferredTitleSlotHeight = with(LocalDensity.current) {
        // The alpha layer must contain the whole logo, gap and caption during crossfade.
        maxOf(128.dp + PrologueTokens.Space12 + 22.sp.toDp(), 88.sp.toDp())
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
        val bottomSpace = PrologueTokens.Space48
        Column(Modifier.align(Alignment.BottomStart)
            .padding(start = PrologueTokens.Space40, top = PrologueTokens.Space16, bottom = bottomSpace)
            .fillMaxWidth(.46f)) {
            // Non-weighted action is measured first, ensuring its full intended height
            // even with a tall title logo or enlarged accessibility font.
            BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                val density = LocalDensity.current
                val metadataHeight = with(density) { 20.sp.toDp() + 6.dp }
                val summaryLineHeight = with(density) { 24.sp.toDp() }
                val spacious = maxHeight >= preferredTitleSlotHeight + metadataHeight + summaryLineHeight * 2 + 28.dp
                val metaGap = if (spacious) PrologueTokens.Space16 else PrologueTokens.Space12
                val summaryGap = if (spacious) PrologueTokens.Space12 else PrologueTokens.Space8
                val titleMinimum = with(density) { 44.sp.toDp() + 6.dp }
                val summaryLines = heroSynopsisLines(maxHeight, titleMinimum, metadataHeight + metaGap + summaryGap, summaryLineHeight)
                val titleSlotHeight = minOf(preferredTitleSlotHeight,
                    (maxHeight - metadataHeight - metaGap - summaryGap - summaryLineHeight * summaryLines).coerceAtLeast(0.dp))
                if (slide.stack != null) SourceStackInfo(slide.film) else AnimatedContent(
                    targetState = slide,
                    contentKey = { it.film.id },
                    transitionSpec = { (fadeIn(TvMotion.hero()) togetherWith fadeOut(TvMotion.hero())).using(null) },
                    label = "hero information",
                ) { shown ->
                    val film = shown.film
                    val bitmap = shown.logo
                    val title = shown.displayTitle
                    val subtitle = title.takeIf { shown.work != null }.orEmpty()
                    val captionHeight = if (subtitle.isNotBlank()) with(density) {
                        22.sp.toDp() + PrologueTokens.Space12
                    } else 0.dp
                    Column {
                        Box(Modifier.fillMaxWidth().height(titleSlotHeight).homeFlightLayer(departure, end = .54f), contentAlignment = Alignment.BottomStart) {
                            if (bitmap != null && titleSlotHeight >= captionHeight + 20.dp) {
                                Column(Modifier.wrapContentHeight(Alignment.Bottom),
                                    verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space12)) {
                                    LogoArtwork(bitmap, film.title,
                                        maxHeight = minOf(128.dp, titleSlotHeight - captionHeight), home = true)
                                    if (subtitle.isNotBlank()) Text(subtitle, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Metadata,
                                        lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            } else if (title.isNotEmpty()) HeroTitle(title)
                        }
                        Spacer(Modifier.height(metaGap))
                        val metadata = listOf(film.year, film.genre.ifBlank { film.category })
                            .filter { it.isNotBlank() }.joinToString("  ·  ")
                        Row(Modifier.height(metadataHeight).homeFlightLayer(departure, end = .44f),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            shown.work?.takeIf { it.film.id == film.id }?.displayRating()?.let { TmdbScore(it) }
                            Text(metadata, Modifier.weight(1f), color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Body, lineHeight = 20.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(summaryGap))
                        val lineHeight = 24.sp
                        Text(film.summary, Modifier.homeFlightLayer(departure, end = .44f).widthIn(max = 448.dp),
                            color = PrologueTokens.TextPrimary.copy(alpha = .87f), fontSize = PrologueTokens.Body,
                            lineHeight = lineHeight, minLines = summaryLines, maxLines = summaryLines, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (interactive) HeroPlayButton(
                Modifier.padding(top = PrologueTokens.Space24).then(playModifier)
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
                Modifier.padding(top = 18.dp).homeFlightLayer(departure, end = .32f).size(heroActionWidth(), tvRow(PrologueTokens.ButtonHeight))
                    .background(mistFocus(false), CircleShape),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(if (slide.work == null) R.drawable.ic_action_play else R.drawable.ic_action_search), null, Modifier.size(tvIcon(PrologueTokens.ButtonIcon)),
                    tint = mistOnFocus(false))
                Text(actionLabel, maxLines = 1, color = mistOnFocus(false), fontSize = tvControlText(PrologueTokens.ButtonText))
            }
        }
        if (interactive && slide.count > 1) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(end = PrologueTokens.Space40, bottom = PrologueTokens.Space32)
                    .clearAndSetSemantics { contentDescription = "轮播第 ${slide.slot + 1} 张，共 ${slide.count} 张" },
                horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(64.dp).height(2.dp).background(Color.White.copy(alpha = .26f))) {
                    Box(Modifier.fillMaxWidth((slide.slot + 1f) / slide.count).fillMaxHeight()
                        .background(PrologueTokens.Accent))
                }
                Text("${slide.slot + 1} / ${slide.count}", color = PrologueTokens.TextSecondary,
                    fontSize = tvCaptionText(PrologueTokens.Caption), maxLines = 1)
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
    Column(Modifier.width(tvRow(204.dp)).keepHomeCardVisible(focused, PrologueTokens.Space24)) {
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
                CardFocusRim(Modifier.matchParentSize(), focusAmount)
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
private fun HomeCardTitle(title: String, focused: Boolean, catalog: Boolean = false) {
    var scrolling by remember(title, focused) { mutableStateOf(false) }
    if (focused) {
        LaunchedEffect(title) {
            delay(600)
            scrolling = true
        }
    }
    Text(
        title,
        Modifier.fillMaxWidth().padding(top = PrologueTokens.Space12)
            .then(if (scrolling) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 0)
                else Modifier),
        color = if (focused) Color.White else PrologueTokens.TextPrimary,
        fontSize = tvCaptionText(if (catalog) PrologueTokens.Body else PrologueTokens.FilmTitle),
        lineHeight = tvCaptionText(if (catalog) 20.sp else PrologueTokens.FilmTitleLine),
        fontWeight = if (catalog) FontWeight.Normal else FontWeight.Medium,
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
    if (focused) {
        LaunchedEffect(inset, bottom) {
            val size = snapshotFlow { cardSize }.first { it != IntSize.Zero }
            bounds.bringIntoView(Rect(-inset, -inset * 4, size.width + inset, size.height + bottom))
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
    val measure = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val bounds = Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)
        val style = remember(display, size, bounds, measure) {
            val options = listOf(1f, .9f, .8f, .7f).map { scale ->
                androidx.compose.ui.text.TextStyle(fontSize = size * scale, lineHeight = size * (scale * 1.1f),
                    fontWeight = FontWeight.SemiBold)
            }
            options.firstOrNull { !measure.measure(display, it, maxLines = 2, constraints = bounds).hasVisualOverflow }
                ?: options.last()
        }
        Text(display, color = PrologueTokens.TextPrimary, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun heroActionWidth() = with(LocalDensity.current) {
    maxOf(PrologueTokens.HeroPlay.Width, PrologueTokens.ButtonPadding * 2 +
        PrologueTokens.ButtonIcon + 12.dp + tvControlText(PrologueTokens.ButtonText).toDp() * 4)
}

@Composable
private fun HeroPlayButton(modifier: Modifier, focused: Boolean, label: String, onClick: () -> Unit) {
    val shape = CircleShape
    val focusAmount = animateFloatAsState(
        if (focused) 1f else 0f, TvMotion.buttonFocus(focused), label = "play focus",
    )
    val tint = if (TvMotion.compact) (if (focused) 1f else 0f) else focusAmount.value
    val fill = lerp(Color(0xFF24262B).copy(alpha = .82f), Color.White, tint)
    val ink = lerp(PrologueTokens.TextPrimary, mistOnFocus(false), tint)
    Button(
        onClick = onClick,
        modifier = modifier.size(heroActionWidth(), tvRow(PrologueTokens.ButtonHeight)).graphicsLayer {
            scaleX = 1f + PrologueTokens.HeroPlay.FocusScaleIncrease * focusAmount.value
            scaleY = scaleX
            this.shape = shape
        },
        shape = ButtonDefaults.shape(shape = shape),
        border = ButtonDefaults.border(focusedBorder = Border.None, pressedBorder = Border.None, focusedDisabledBorder = Border.None),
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
                null, Modifier.size(tvIcon(PrologueTokens.ButtonIcon)))
            Text(label, maxLines = 1, fontSize = tvControlText(PrologueTokens.ButtonText), fontWeight = FontWeight.Normal)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun HomeButton(label: String, modifier: Modifier, primary: Boolean, onClick: () -> Unit) {
    MistButton(onClick, modifier, role = if (primary) MistRole.Primary else MistRole.Secondary,
        focusedScale = PrologueTokens.FocusScale) {
        Text(label, fontSize = tvControlText(PrologueTokens.ButtonText), fontWeight = FontWeight.Normal)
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
    // Sample only when focus changes. A repeat burst must not invalidate every poster.
    val fastFocus = remember(focused) {
        androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { navigation.value }
    }
    // Most items entering a seven-column row never receive focus. Avoid starting
    // an animation producer for each of them during lazy layout.
    val compactGrid = catalogCard && TvMotion.compact
    val focusAmount = if (compactGrid && (fastFocus || !focused)) {
        rememberUpdatedState(if (focused) 1f else 0f)
    } else if (compactGrid) {
        val progress = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(progress) { progress.animateTo(1f, TvMotion.focus(true)) }
        progress.asState()
    } else animateFloatAsState(
        if (focused) 1f else 0f, if (fastFocus) androidx.compose.animation.core.snap() else TvMotion.focus(focused), label = "poster focus",
    )
    val imageFrame: @Composable (Modifier) -> Unit = { frame ->
        Box(frame.clip(shape)) {
            val cachedCover = if (compactGrid && film.poster.isNotBlank()) {
                val pixels = posterDecodeSize(width)
                remember(film.poster, pixels) {
                    ArtworkCache.memory(film.poster, pixels)?.takeIf { it.height > it.width }
                }
            } else null
            if (showPlaceholderTitle && cachedCover == null) Text(
                film.title, Modifier.align(Alignment.Center).padding(PrologueTokens.Space8)
                    .then(if (catalogCard) Modifier.clearAndSetSemantics { } else Modifier),
                color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Metadata,
                maxLines = 4, overflow = TextOverflow.Ellipsis,
            )
            if (cachedCover != null) {
                Image(cachedCover.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            } else if (posterContent != null) {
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
                    color = PrologueTokens.TextPrimary, fontSize = tvCaptionText(PrologueTokens.Caption))
            }
            CardFocusRim(Modifier.matchParentSize(), focusAmount)
        }
    }
    if (catalogCard) {
        // Including the label and focus bleed in the target lets the grid reveal the entire card.
        val card = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
        val body: @Composable () -> Unit = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.width(width).padding(vertical = 5.dp)) {
                    imageFrame(Modifier.fillMaxWidth().aspectRatio(PrologueTokens.PosterRatio).graphicsLayer {
                        scaleX = 1f + (PrologueTokens.FocusScale - 1f) * focusAmount.value
                        scaleY = scaleX
                    }.background(PrologueTokens.Surface, shape))
                    HomeCardTitle(film.title, focused, catalog = true)
                }
            }
        }
        if (compactGrid) {
            // The image already draws the background, scale and rim. Keep one focus
            // target with native D-pad click semantics, without a second TV Surface.
            Box(card.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick,
            )) { body() }
        } else {
            Surface(onClick = onClick, modifier = card,
                shape = ClickableSurfaceDefaults.shape(RectangleShape),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = Color.Transparent, focusedContainerColor = Color.Transparent,
                    pressedContainerColor = Color.Transparent,
                ),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            ) { body() }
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
                if (year != null) Text(year, color = PrologueTokens.TextSecondary, fontSize = tvCaptionText(PrologueTokens.Caption))
                if (score != null) TmdbScore(score, compact = true)
            }
        }
        supporting?.invoke()
    }
}

@Composable
private fun CardFocusRim(modifier: Modifier, amount: State<Float>) {
    Box(modifier.drawWithCache {
        val width = PrologueTokens.FocusBorder.roundToPx().toFloat()
        val inset = width / 2f
        val origin = Offset(inset, inset)
        val bounds = Size(size.width - width, size.height - width)
        val radius = CornerRadius((PrologueTokens.CardRadius.toPx() - inset).coerceAtLeast(0f))
        val stroke = Stroke(width)
        onDrawBehind {
            val opacity = .9f * amount.value
            if (opacity > 0f && !bounds.isEmpty()) {
                drawRoundRect(PrologueTokens.FocusOutline, origin, bounds, radius, style = stroke, alpha = opacity)
            }
        }
    })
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
    // Keep the attribution artwork intact, at a restrained optical size.
    Row(
        Modifier.background(Color.White.copy(alpha = .075f), CircleShape)
            .padding(horizontal = if (compact) 3.dp else 5.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Image(androidx.compose.ui.res.painterResource(dev.prologue.R.drawable.tmdb_attribution), "TMDB",
            Modifier.height(with(LocalDensity.current) { (if (compact) 6.sp else 8.sp).toDp() }).aspectRatio(273f / 36f))
        Text(score, color = PrologueTokens.TextPrimary, fontWeight = FontWeight.Medium,
            fontSize = if (compact) PrologueTokens.Caption else PrologueTokens.Metadata,
            lineHeight = 16.sp, maxLines = 1)
    }
}

internal val LocalPosterDate = staticCompositionLocalOf { dev.prologue.homeDates().today }

internal fun distinctOriginalTitle(original: String?, localized: String): String =
    original.orEmpty().trim().takeUnless {
        it.equals(localized.trim(), ignoreCase = true) || it.equals("null", ignoreCase = true)
    }.orEmpty()

@Composable
internal fun OriginalName(name: String) {
    if (name.isNotBlank()) Text(name, color = PrologueTokens.TextSecondary,
        fontSize = PrologueTokens.Metadata, lineHeight = 18.sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}
