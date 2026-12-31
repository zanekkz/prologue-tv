package dev.prologue.ui

import androidx.compose.animation.core.*
import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.painterResource
import dev.prologue.R
import dev.prologue.BuildConfig
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.key.*
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import dev.prologue.TmdbArtworkSet
import dev.prologue.DetailCredits
import dev.prologue.displayName
import dev.prologue.DetailMetadata
import dev.prologue.TmdbId
import dev.prologue.TmdbImage
import dev.prologue.model.FilmDetail
import dev.prologue.model.Film
import dev.prologue.navigation.rememberGridFocus
import dev.prologue.navigation.pageFocus

private val DetailBackdropBase = Color(0xFF111214)
private val DetailInk = Color(0xFFEDEEF2)
private val DetailQuiet = Color(0xFFC8C9CB)
private val SelectedInk = Color(0xFFF0ECE4)
private val ResourceSpacing = PrologueTokens.Space12
internal enum class ResourceSearch { Idle, LoadingDetail, DetailFailed, Searching, Empty, Unconfirmed, Failed, Partial }

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun DetailScreen(
    title: String,
    detail: FilmDetail,
    artwork: TmdbArtworkSet?,
    metadataFilm: Film? = null,
    tmdbScore: String? = null,
    episodeMarks: Map<String, Float> = emptyMap(),
    sourceSeason: Int? = null,
    episodeSeason: Int? = null,
    requireEpisodeChoice: Boolean = false,
    stationNames: List<String> = emptyList(),
    stationIds: List<String> = emptyList(),
    validatingCache: Boolean = false,
    staleCache: Boolean = false,
    selectedStation: Int = -1,
    findingStations: Boolean = false,
    resourceSearch: ResourceSearch = ResourceSearch.Idle,
    onRetrySearch: () -> Unit = {},
    canBrowseOtherResources: Boolean = false,
    browseSeasons: (() -> Unit)? = null,
    checkingSeries: Boolean = false,
    changeSeason: ((dev.prologue.TvSeason, String) -> Unit)? = null,
    seasonFocus: FocusRequester? = null,
    hasSourceCandidates: Boolean = false,
    candidateFocus: FocusRequester = remember { FocusRequester() },
    onManualSearch: () -> Unit = {},
    onStation: (Int) -> Unit = {},
    lineIndex: Int,
    recommendedLine: Int? = null,
    episodeIndex: Int,
    loading: Boolean,
    hasFrame: Boolean,
    previewLoading: Boolean,
    previewIdle: Boolean = false,
    playing: Boolean = false,
    failure: String?,
    onLogin: (() -> Unit)? = null,
    episodeGrid: LazyGridState,
    lineState: LazyListState,
    focusPreview: Boolean,
    onVideoBounds: (Rect) -> Unit,
    returnEpisodeKey: String?,
    onEpisodeFocusRestored: () -> Unit,
    restoreLine: Boolean,
    onLineRestored: () -> Unit,
    onFullscreen: (fromPreview: Boolean, episodeKey: String?, fromLine: Boolean) -> Unit,
    onSelect: (Int, Int) -> Unit,
    archiveKey: TmdbId? = null,
    cachedMetadata: DetailMetadata? = null,
    heroLogo: Bitmap? = null,
    heroTitle: String? = null,
    originalTitle: String? = null,
    mainlandTitle: String? = null,
    stationSwitchPending: Boolean = false,
    stationSwitchFailed: Boolean = false,
    retryStationSwitch: () -> Unit = {},
    heroBackdrop: Bitmap? = null,
    heroEntrance: Boolean = false,
    heroProgress: androidx.compose.runtime.State<Float>? = null,
    animateEntrance: Boolean = true,
    loadMetadata: suspend () -> DetailMetadata? = { null },
    loadGallery: suspend () -> List<TmdbImage> = { emptyList() },
    loadCredits: suspend () -> DetailCredits? = { null },
    onReadingScroll: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
    reviewFrame: (@Composable BoxScope.() -> Unit)? = null,
) {
    val visual = if (BuildConfig.DEBUG) LocalDetailVisualReview.current else null
    val editorial = visual == DetailVisualReview.Editorial
    val ink = visual?.ink ?: DetailInk
    val quiet = visual?.quiet ?: DetailQuiet
    var resolving by remember(archiveKey) { mutableStateOf(cachedMetadata == null) }
    val archive by key(archiveKey) {
        produceState(cachedMetadata, archiveKey) { value = loadMetadata() ?: cachedMetadata; resolving = false }
    }
    val baseCaption = archive?.mainlandTitle ?: mainlandTitle ?: displayMovieTitle(archive?.title, heroTitle?.takeIf(String::isNotBlank)
        ?: metadataFilm?.title?.takeIf(String::isNotBlank) ?: title, archive?.originalTitle ?: originalTitle)
    val smallTitle = baseCaption.takeIf { archiveKey != null || metadataFilm != null }.orEmpty()
    val logoCandidates = artwork?.heroLogos.orEmpty().ifEmpty { listOfNotNull(artwork?.logo) }
    val sharedLogo by key(archiveKey, logoCandidates, heroLogo) {
        produceState(heroLogo ?: logoCandidates.firstOrNull()?.let { ArtworkCache.memory(it, 500) }) {
            if (value == null && archiveKey != null) value = ArtworkCache.cachedLogo(archiveKey)
            if (heroLogo == null) for (image in logoCandidates) {
                val bitmap = ArtworkCache.loadTmdb(image, 500, archiveKey) ?: continue
                value = bitmap
                break
            }
        }
    }
    val caption = sourceSeason?.let { "$baseCaption · 第${it}季" } ?: baseCaption
    val episodes = detail.lines.getOrNull(lineIndex)?.episodes.orEmpty()
    val playable = episodes.isNotEmpty() && !requireEpisodeChoice
    val showEpisodes = requireEpisodeChoice && episodes.isNotEmpty() || episodes.size > 1 || (playable && changeSeason != null)
    val restorePlay = playable && !showEpisodes && returnEpisodeKey != null && !restoreLine
    val restoreEpisode = returnEpisodeKey?.takeIf { showEpisodes }?.let { id ->
        episodes.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            ?: episodeIndex.takeIf { it in episodes.indices }
    }
    val selectedPage = (restoreEpisode ?: episodeIndex).coerceIn(0, episodes.lastIndex.coerceAtLeast(0)) / EpisodesPerPage
    var requestedPage by remember(episodes, selectedPage) { mutableIntStateOf(selectedPage) }
    val page = EpisodePage(episodes.size, requestedPage)
    val visibleEpisodes = episodes.subList(page.start, page.end)
    val episodeTarget = restoreEpisode?.minus(page.start)?.takeIf { it in visibleEpisodes.indices }
    LaunchedEffect(episodeGrid, page.index) {
        if (visibleEpisodes.isNotEmpty()) episodeGrid.scrollToItem(episodeTarget ?: 0)
    }
    val searching = resourceSearch == ResourceSearch.Searching && !playable
    val preferPreviewFocus = remember { focusPreview || searching }
    val lineTarget = lineIndex.takeIf { restoreLine && playable }
    dev.prologue.navigation.RestoreListFocus(lineState, lineTarget, detail.lines.size)
    var entryFocused by remember { mutableStateOf(restorePlay || restoreEpisode != null || lineTarget != null) }
    val onEntryFocused = { entryFocused = true }
    val canRetrySearch = !playable && resourceSearch in listOf(ResourceSearch.Failed, ResourceSearch.Partial)
    val searchMessage = when (resourceSearch) {
        ResourceSearch.Empty -> "暂未找到播放资源"
        ResourceSearch.Unconfirmed -> if (hasSourceCandidates) "请选择片源" else "暂未找到播放资源"
        ResourceSearch.Failed -> "站点未响应，请重试或更换影视源"
        ResourceSearch.Partial -> if (playable || hasSourceCandidates) "部分影视站点加载失败" else "部分影视站点加载失败，暂未找到资源"
        else -> null
    }
    val showManualSearch = hasSourceCandidates && !playable || canBrowseOtherResources &&
        ((!playable && searchMessage != null) || browseSeasons == null && playable)
    val metadata = if (metadataFilm != null) {
        listOf(metadataFilm.year, metadataFilm.category, metadataFilm.genre.takeUnless { it == metadataFilm.category }.orEmpty())
    } else listOf(detail.year, detail.genre)
    val metadataText = metadata.filter { it.isNotBlank() }.distinct().joinToString("  ·  ")

    val playFocus = remember { FocusRequester() }
    val detailsFocus = remember { FocusRequester() }
    var showDetails by remember { mutableStateOf(false) }
    var restoreDetailsFocus by remember { mutableStateOf(false) }
    val summary = archive?.overview?.takeIf(String::isNotBlank)
        ?: metadataFilm?.summary?.takeIf(String::isNotBlank) ?: detail.summary
    LaunchedEffect(restoreDetailsFocus) {
        if (restoreDetailsFocus) {
            withFrameNanos { }
            detailsFocus.requestFocus()
            restoreDetailsFocus = false
        }
    }
    val previewFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val canRetryPlayback = failure != null && playable
    val animateHeader = remember { animateEntrance }
    val headerMotion = if (heroProgress == null && animateHeader && visual == null) Modifier.contentArrival(Unit, hero = heroEntrance) else Modifier
    val detailScroll = rememberScrollState()
    // As the header scrolls away, give the station/episode controls a quiet
    // reading surface. The header and the underlying artwork remain unchanged.
    val readingDistance = with(LocalDensity.current) { 180.dp.toPx() }.coerceAtLeast(1f)
    val reportReadingScroll by rememberUpdatedState(onReadingScroll)
    LaunchedEffect(detailScroll, readingDistance) {
        snapshotFlow { (detailScroll.value / readingDistance).coerceIn(0f, 1f) }
            .collect { reportReadingScroll(it) }
    }
    DisposableEffect(Unit) { onDispose { reportReadingScroll(0f) } }
    var episodeAreaFocused by remember { mutableStateOf(false) }
    var headerFocused by remember { mutableStateOf(false) }
    LaunchedEffect(headerFocused, episodeAreaFocused, episodes.size) {
        if (headerFocused) {
            withFrameNanos { }
            detailScroll.animateScrollTo(0, TvMotion.control())
            return@LaunchedEffect
        }
        if (episodeAreaFocused && detailScroll.maxValue in 1 until Int.MAX_VALUE) {
            detailScroll.animateScrollTo(detailScroll.maxValue, TvMotion.control())
        }
    }
    Column(modifier.verticalScroll(detailScroll).padding(
        horizontal = if (editorial) 56.dp else PrologueTokens.Space40,
    ).padding(top = 36.dp, bottom = PrologueTokens.Space40)) {
        Row(Modifier.fillMaxWidth().onFocusChanged { headerFocused = it.hasFocus }.focusGroup(), horizontalArrangement = Arrangement.spacedBy(if (editorial) 56.dp else PrologueTokens.Space48)) {
            Column(Modifier.weight(1f).align(Alignment.CenterVertically).then(headerMotion)) {
                if (visual != null && heroLogo == null && artwork?.logo == null) {
                    Text(caption, color = ink, fontFamily = visual.titleFont, fontSize = visual.titleSize,
                        lineHeight = visual.titleSize * 1.07f,
                        fontWeight = if (editorial) FontWeight.Medium else FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (smallTitle.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        OriginalName(smallTitle)
                    }
                } else {
                    val titleHeight = with(LocalDensity.current) { maxOf(96.dp + PrologueTokens.Space12 + 22.sp.toDp(), 78.sp.toDp()) }
                    Box(Modifier.fillMaxWidth().height(titleHeight).heroDetailLayer(heroProgress, .12f, .75f), contentAlignment = Alignment.BottomStart) {
                        Column {
                            ClearLogo(null, caption, readyLogo = sharedLogo, caption = {
                                if (smallTitle.isNotBlank()) Text(caption, Modifier.padding(top = PrologueTokens.Space12), color = quiet,
                                    fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }) {
                                Text(caption, color = ink, fontSize = PrologueTokens.ContentTitle, lineHeight = 39.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (smallTitle.isNotBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    OriginalName(smallTitle)
                                }
                            }
                        }
                    }
                }
                if (metadataText.isNotEmpty() || tmdbScore != null) {
                    Row(Modifier.padding(top = PrologueTokens.Space16).heroDetailLayer(heroProgress, .28f, .83f),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (tmdbScore != null) {
                            TmdbScore(tmdbScore)
                        }
                        Text(metadataText, Modifier.weight(1f), color = quiet, fontSize = if (visual != null) 15.sp else PrologueTokens.Body, lineHeight = 20.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (summary.isNotBlank()) Text(summary, Modifier.padding(top = 12.dp).heroDetailLayer(heroProgress, .28f, .83f),
                    color = if (visual != null) quiet else ink.copy(alpha = .83f),
                    fontSize = 16.sp, lineHeight = 25.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = PrologueTokens.Space24).heroDetailLayer(heroProgress, .44f, 1f).heightIn(min = PrologueTokens.DetailControl.Height), horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12)) {
                    if (playable) {
                        DetailControl(
                            label = when {
                                hasFrame || playing -> "全屏播放"
                                previewLoading -> "正在连接"
                                episodes.getOrNull(episodeIndex)?.id?.let { episodeMarks[it] }?.let { it > 0f && it < 1f } == true -> "继续播放"
                                episodes.size > 1 -> "播放本集"
                                else -> "播放影片"
                            },
                            modifier = Modifier.pageFocus(restorePlay || (!entryFocused && !preferPreviewFocus), playFocus) {
                                onEntryFocused()
                                if (restorePlay) onEpisodeFocusRestored()
                            }.focusProperties {
                                if (!showManualSearch) right = detailsFocus
                            },
                            primary = true,
                            onClick = { onFullscreen(false, null, false) },
                        )
                    }
                    if (showManualSearch) {
                        DetailControl(if (hasSourceCandidates) "选择片源" else "手动搜索",
                            modifier = Modifier.pageFocus(!playable && !entryFocused && !canRetrySearch, candidateFocus, onEntryFocused),
                            enabled = !loading, onClick = onManualSearch)
                    }
                    DetailControl(
                        "查看详情",
                        modifier = Modifier.pageFocus(
                            !entryFocused && !playable && !showManualSearch && !canRetrySearch, requester = detailsFocus, onRestored = onEntryFocused,
                        ).focusProperties {
                                if (playable) right = if (canRetryPlayback) retryFocus else previewFocus
                                if (browseSeasons != null && seasonFocus != null && stationNames.isEmpty()) down = seasonFocus
                            },
                        secondary = true,
                        onClick = { showDetails = true },
                    )
                }
            }
            var previewFocused by remember { mutableStateOf(false) }
            val previewShape = visual?.let { RoundedCornerShape(it.previewRadius) } ?: RoundedCornerShape(12.dp)
            Box(
                Modifier.weight(if (editorial) .88f else .90f).aspectRatio(16f / 9f)
                    .clip(previewShape)
                    .onGloballyPositioned {
                        val point = it.positionInRoot()
                        onVideoBounds(Rect(point.x, point.y, point.x + it.size.width, point.y + it.size.height))
                    }
                    .semantics { contentDescription = "视频小窗" }
                    .pageFocus(!entryFocused && preferPreviewFocus && playable && !canRetryPlayback, requester = previewFocus, onRestored = onEntryFocused)
                    .focusProperties {
                        if (playable) left = detailsFocus
                        if (browseSeasons != null && seasonFocus != null) down = seasonFocus
                    }
                    .onFocusChanged { previewFocused = it.isFocused }
                    .then(if (playable && !canRetryPlayback) Modifier.clickable(role = Role.Button, onClick = {
                        if (previewIdle) {
                            if (!loading) onSelect(lineIndex, episodeIndex)
                        } else onFullscreen(true, null, false)
                    }) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (hasFrame) reviewFrame?.invoke(this)
                if (!hasFrame) {
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0xFF18191B), DetailBackdropBase)))
                        .border(1.dp, Color.White.copy(alpha = .045f), previewShape))
                    if (searching) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space12), modifier = Modifier.padding(PrologueTokens.Space24)) {
                            DetailSpinner(22)
                            Text(
                                if (hasSourceCandidates) "正在加载片源…" else "正在查找片源…",
                                color = quiet, fontSize = PrologueTokens.Body,
                            )
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space12), modifier = Modifier.padding(PrologueTokens.Space24)) {
                            if (previewLoading || playable && !previewIdle && failure == null) DetailSpinner(22)
                            Text(
                                when {
                                    failure != null -> failure
                                    previewLoading -> "正在加载视频…  ·  按返回取消"
                                    !playable -> searchMessage ?: "暂未找到播放资源"
                                    previewIdle -> "按确定播放预览"
                                    else -> "正在等待画面…"
                                },
                                color = quiet, fontSize = PrologueTokens.Body,
                            )
                            if (canRetrySearch) {
                                DetailControl("重试搜索", modifier = Modifier.pageFocus(!entryFocused && !loading, onEntryFocused), enabled = !loading, onClick = onRetrySearch)
                            } else if (canRetryPlayback) {
                                DetailControl(if (onLogin != null) "扫码登录" else "重试播放",
                                    modifier = Modifier.pageFocus(!entryFocused && preferPreviewFocus && !loading,
                                        requester = retryFocus, onRestored = onEntryFocused)
                                        .focusProperties { left = detailsFocus },
                                    enabled = !loading,
                                    onClick = {
                                        if (onLogin != null) onLogin() else {
                                            playFocus.requestFocus()
                                            onSelect(lineIndex, episodeIndex)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                if (previewFocused && !canRetryPlayback) {
                    Box(Modifier.matchParentSize().border(1.dp, Color.White.copy(alpha = .32f), previewShape))
                }
            }
        }

        Spacer(Modifier.height(20.dp))
        if (stationSwitchPending || (findingStations && !searching && !playable)) {
            Row(Modifier.padding(bottom = ResourceSpacing), horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space8),
                verticalAlignment = Alignment.CenterVertically) {
                DetailSpinner(14)
                Text(when {
                    stationSwitchPending -> "正在切换站点…"
                    staleCache || validatingCache -> "正在核对片源…"
                    else -> "正在查找其他片源…"
                }, color = quiet, fontSize = PrologueTokens.Body)
            }
        }
        if (stationSwitchFailed) {
            Row(Modifier.padding(bottom = ResourceSpacing), horizontalArrangement = Arrangement.spacedBy(ResourceSpacing), verticalAlignment = Alignment.CenterVertically) {
                Text("站点切换失败", color = quiet, fontSize = PrologueTokens.Caption)
                DetailControl("重试切换", onClick = retryStationSwitch)
            }
        }
        if (stationNames.isNotEmpty() || browseSeasons != null) {
            ResourceRow("影视站点") {
                if (browseSeasons == null) {
                    // Non-discoverable source details must still expose every station.
                    LazyRow(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(stationNames, key = { index, _ -> stationIds.getOrNull(index) ?: index }) { index, name ->
                            DetailControl(name, modifier = Modifier.widthIn(max = 240.dp),
                                current = index == selectedStation, choice = true, marquee = true,
                                onClick = {
                                    if (index == selectedStation && playable && !loading && !stationSwitchPending && failure == null)
                                        onFullscreen(false, null, false)
                                    else if (index != selectedStation || failure != null) onStation(index)
                                })
                        }
                    }
                } else {
                    // Only the stations that fit in a single, non-scrolling row.
                    // The full list remains in More Sources, one to four D-pad presses away.
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val textMeasurer = rememberTextMeasurer()
                        val density = LocalDensity.current
                        val textStyle = TextStyle(fontSize = tvControlText(PrologueTokens.ButtonText), fontWeight = FontWeight.Normal)
                        val padding = tvGap(12.dp) * 2 + 8.dp
                        val check = tvIcon(PrologueTokens.AuxiliaryIcon) + 7.dp
                        val gap = 8.dp
                        val moreGap = 12.dp
                        fun measured(label: String): Dp = with(density) {
                            textMeasurer.measure(label, style = textStyle, maxLines = 1, softWrap = false).size.width.toDp()
                        }
                        val moreWidth = (measured("更多片源") + padding).coerceAtMost(maxWidth)
                        val available = (maxWidth - moreWidth - moreGap - 4.dp).coerceAtLeast(0.dp)
                        var focusedId by remember { mutableStateOf<String?>(null) }
                        val focusedIndex = stationIds.indexOf(focusedId)
                        val widths = stationNames.mapIndexed { index, label ->
                            (measured(label) + padding + if (index == selectedStation) check else 0.dp)
                                .coerceIn(0.dp, minOf(240.dp, available))
                        }
                        val shown = with(density) {
                            visibleStationStrip(widths.map { it.roundToPx() }, available.roundToPx(), gap.roundToPx(),
                                selectedStation, focusedIndex)
                        }
                        Row(Modifier.fillMaxWidth().focusGroup(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(moreGap)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)) {
                                for (index in shown) key(stationIds.getOrNull(index) ?: index) {
                                    val id = stationIds.getOrNull(index)
                                    DetailControl(stationNames[index],
                                        modifier = Modifier.width(widths[index])
                                            .onFocusChanged {
                                                if (it.isFocused) focusedId = id
                                                else if (focusedId == id) focusedId = null
                                            }.focusProperties {
                                                if (index == shown.last() && seasonFocus != null) right = seasonFocus
                                            },
                                        current = index == selectedStation, choice = true, marquee = true,
                                        onClick = {
                                            if (index == selectedStation && playable && !loading && !stationSwitchPending && failure == null)
                                                onFullscreen(false, null, false)
                                            else if (index != selectedStation || failure != null) onStation(index)
                                        })
                                }
                            }
                            DetailControl("更多片源",
                                modifier = Modifier.width(moreWidth).then(seasonFocus?.let { Modifier.focusRequester(it) } ?: Modifier)
                                    .onFocusChanged { if (it.isFocused) focusedId = null },
                                choice = true, onClick = browseSeasons)
                        }
                    }
                }
            }
        }
        if (detail.lines.any { it.episodes.isNotEmpty() }) {
            ResourceRow("播放线路") {
                LazyRow(
                    state = lineState, modifier = Modifier.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(detail.lines) { index, line ->
                        DetailControl(
                            label = if (index == recommendedLine) "推荐 · ${line.label}" else line.label,
                            modifier = Modifier.widthIn(max = 208.dp).pageFocus(index == lineTarget, onLineRestored),
                            current = index == lineIndex,
                            choice = true,
                            marquee = true,
                            enabled = line.episodes.isNotEmpty(),
                            onClick = {
                                if (!loading && requireEpisodeChoice) {
                                    onSelect(index, -1)
                                } else if (!loading && index == lineIndex && failure == null) {
                                    onFullscreen(false, null, true)
                                } else if (!loading) {
                                    onSelect(index, episodeIndex)
                                }
                            },
                        )
                    }
                }
            }
        }
        if (showEpisodes || changeSeason != null || checkingSeries) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12),
                verticalAlignment = Alignment.CenterVertically) {
                val seasons = archive?.seasons.orEmpty()
                val choose = changeSeason != null && seasons.size >= 2
                if (showEpisodes || choose) {
                    Text("选集", color = ink, fontSize = PrologueTokens.SectionTitle, fontWeight = FontWeight.SemiBold)
                }
                if (choose && changeSeason != null) {
                    var showSeasons by remember(archiveKey) { mutableStateOf(false) }
                    val current = seasons.indexOfFirst { it.number == episodeSeason }
                    DetailControl(seasons.getOrNull(current)?.displayName() ?: "选季",
                        modifier = Modifier.widthIn(max = 360.dp), choice = true, dropdown = true,
                        onClick = { showSeasons = true })
                    if (showSeasons) SettingsPicker("选季", seasons.map { it.displayName() },
                        current, { showSeasons = false }) { index ->
                        val picked = seasons[index]
                        if (picked.number != episodeSeason) changeSeason(picked, archive?.title.orEmpty())
                    }
                }
                if (playable && showEpisodes) Text("共 ${episodes.size} 集", color = quiet, fontSize = PrologueTokens.Caption)
                if (episodes.size > 3 && (episodeGrid.canScrollForward || detailScroll.canScrollForward || page.last > 0)) {
                    Text("向下查看更多", color = quiet, fontSize = PrologueTokens.Caption)
                }
                if (checkingSeries || changeSeason != null && archive == null) {
                    Text(if (checkingSeries || resolving) "正在加载分季信息…" else "暂时无法加载分季信息",
                        color = quiet, fontSize = PrologueTokens.Caption)
                }
            }
        }
        if (episodes.isNotEmpty() && showEpisodes) {
            val quickFocus = remember { FocusRequester() }
            val profile = LocalTvSizeProfile.current
            val columns = (if (episodes.size <= 20) 3 else 4) - (if (profile.text >= 1.32f) 1 else 0)
            val rowHeight = episodeControlHeight() + ResourceSpacing
            val rows = (visibleEpisodes.size + columns - 1) / columns
            val gridHeight = minOf(rowHeight * rows - ResourceSpacing,
                (540.dp - 160.dp)
                    .coerceAtLeast(138.dp))
            if (page.last > 0) {
                val segmentState = androidx.compose.foundation.lazy.rememberLazyListState(page.index)
                val paginationBounds = remember { BringIntoViewRequester() }
                var paginationSize by remember { mutableStateOf(IntSize.Zero) }
                var paginationFocused by remember { mutableStateOf(false) }
                val safeBottom = with(LocalDensity.current) { PrologueTokens.Space24.toPx() }
                LaunchedEffect(paginationFocused, paginationSize, safeBottom) {
                    if (paginationFocused && paginationSize != IntSize.Zero) {
                        paginationBounds.bringIntoView(Rect(0f, 0f, paginationSize.width.toFloat(),
                            paginationSize.height + safeBottom))
                    }
                }
                LaunchedEffect(page.index) {
                    androidx.compose.runtime.withFrameNanos { }
                    val layout = segmentState.layoutInfo
                    if (layout.visibleItemsInfo.none { it.index == page.index && it.offset >= 0 &&
                            it.offset + it.size <= layout.viewportEndOffset })
                        segmentState.scrollToItem(page.index)
                }
                ResourceRow("第 ${page.index + 1} / ${page.last + 1} 页") {
                    Row(Modifier.bringIntoViewRequester(paginationBounds).onSizeChanged { paginationSize = it }
                        .onFocusChanged { paginationFocused = it.hasFocus }.focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailControl("首页", modifier = Modifier.focusRequester(quickFocus), onClick = { requestedPage = 0 })
                        DetailControl("当前集", onClick = { requestedPage = selectedPage })
                        LazyRow(state = segmentState, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp), modifier = Modifier.weight(1f).focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(page.last + 1) { segment ->
                                DetailControl(EpisodePage(episodes.size, segment).range, current = segment == page.index,
                                    choice = true, onClick = { requestedPage = segment })
                            }
                        }
                    }
                }
            }
            val gridFocus = rememberGridFocus(episodeGrid, columns, visibleEpisodes.size, contentKey = visibleEpisodes)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = episodeGrid,
                modifier = with(gridFocus) {
                    Modifier.fillMaxWidth().padding(start = if (visual != null) 116.dp else 108.dp)
                        .height(gridHeight).onFocusChanged { episodeAreaFocused = it.hasFocus }
                        .focusGroup().gridKeys()
                },
                verticalArrangement = Arrangement.spacedBy(ResourceSpacing),
                horizontalArrangement = Arrangement.spacedBy(ResourceSpacing),
            ) {
                itemsIndexed(visibleEpisodes, key = { local, item -> "${page.start + local}:${item.id}" }) { local, episode ->
                    val index = page.start + local
                    DetailControl(
                        label = episode.title,
                        watched = episodeMarks[episode.id] ?: 0f,
                        modifier = gridFocus.item(Modifier.fillMaxWidth().focusProperties {
                            if (page.last > 0 && local % columns == 0) left = quickFocus
                            if (page.last > 0 && local < columns) up = quickFocus
                        }, local, local == episodeTarget) {
                            onEpisodeFocusRestored()
                        },
                        current = !requireEpisodeChoice && index == episodeIndex,
                        choice = true,
                        episodeLabel = true,
                        playing = index == episodeIndex && playing,
                        onClick = {
                            if (!loading) {
                                if (!requireEpisodeChoice && index == episodeIndex && failure == null && !previewIdle) {
                                    onFullscreen(false, episode.id, false)
                                } else if (index != episodeIndex || !hasFrame || failure != null) {
                                    onSelect(lineIndex, index)
                                }
                            }
                        },
                    )
                }
            }
        }
    }
    if (showDetails) {
        val archiveMetadata = if (sourceSeason == null) archive else archive?.let { metadata ->
            metadata.copy(facts = metadata.facts.map { (label, value) ->
                (if (label == "首播日期") "剧集首播日期" else label) to value
            })
        }
        DetailArchive(caption, summary, metadataText, artwork, archiveMetadata, archiveKey, loadCredits, loadGallery, heroBackdrop, sharedLogo) {
            showDetails = false
            restoreDetailsFocus = true
        }
    }
}

@Composable
internal fun PendingFilmDetail(
    film: Film, site: dev.prologue.model.Site?, search: SourceSearchState, tmdb: dev.prologue.TmdbArtwork,
    failed: Boolean, retry: () -> Unit,
) {
    val title = remember(film) { film.searchDisplayTitle() }
    val source = remember(site) { site?.let { "来源 · ${sourceLabel(it)}" } }
    val info = remember(film) {
        val year = dev.prologue.matchYear.find(film.year)?.value ?: dev.prologue.parseMatchTitle(film.title).taggedYear?.toString()
        val status = film.remarks?.let { episodeStatus.find(it)?.value?.trim() }
        listOfNotNull(year, film.category.ifBlank { film.genre }.ifBlank { null }, status)
            .distinct().joinToString("  ·  ")
    }
    val poster = remember(film, search, tmdb.credentialRevision) { search.cachedPoster(film, tmdb, 320) }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
        if (film.backdrop.isBlank() && poster != null) {
            DetailBackdrop(null, "", Modifier.matchParentSize(), poster)
        }
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
            PrologueTokens.Background.copy(alpha = .18f), PrologueTokens.Background.copy(alpha = .82f),
            PrologueTokens.Background.copy(alpha = .54f),
        ))))
        val width = minOf(maxWidth * .22f, maxHeight * .46f)
        Row(Modifier.fillMaxWidth().padding(horizontal = maxWidth * .08f),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(maxWidth * .055f)) {
            if (poster != null || film.poster.isNotBlank()) {
                Box(Modifier.width(width).aspectRatio(2f / 3f).clip(PrologueTokens.CardShape)
                    .background(PrologueTokens.Surface)) {
                    SearchResultPoster(film, search, tmdb)
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Text(title, color = DetailInk, fontSize = PrologueTokens.ContentTitle, lineHeight = 40.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (info.isNotBlank()) Text(info, Modifier.padding(top = 10.dp), color = DetailQuiet,
                    fontSize = PrologueTokens.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (source != null) Text(source, Modifier.padding(top = 8.dp), color = DetailInk,
                    fontSize = PrologueTokens.FilmTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (film.summary.isNotBlank()) Text(film.summary, Modifier.padding(top = 16.dp),
                    color = DetailQuiet, fontSize = PrologueTokens.Body, lineHeight = 21.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 28.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!failed) DetailSpinner(16)
                    Text(if (failed) "影片详情加载失败" else "正在加载影片详情…", color = DetailQuiet,
                        fontSize = PrologueTokens.Body)
                    if (failed) DetailControl("重新加载", modifier = Modifier.pageFocus(true), onClick = retry)
                }
            }
        }
    }
}

@Composable
internal fun DetailSpinner(size: Int) {
    val rotation by rememberInfiniteTransition(label = "detail loading").animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing)), label = "rotation",
    )
    Canvas(Modifier.size(size.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        drawArc(DetailQuiet.copy(alpha = .28f), 0f, 360f, false, style = stroke)
        drawArc(DetailInk, rotation, 95f, false, style = stroke)
    }
}

@Composable
internal fun DetailBackdrop(artwork: TmdbArtworkSet?, source: String, modifier: Modifier, heroBackground: Bitmap? = null) {
    val visual = if (BuildConfig.DEBUG) LocalDetailVisualReview.current else null
    if (visual == DetailVisualReview.Editorial) {
        Box(modifier.background(visual.background))
        return
    }
    Box(modifier.background(DetailBackdropBase)) {
        if (heroBackground != null) {
            val image = remember(heroBackground) { heroBackground.asImageBitmap() }
            Image(image, null, Modifier.matchParentSize(), alignment = Alignment.Center, contentScale = ContentScale.Crop)
        } else Artwork(source, 1280, Modifier.matchParentSize(), preferred = artwork?.backdrop, home = true)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to Color(0xD9141517), .53f to Color(0x75141517),
            .87f to Color(0x20111214), 1f to Color(0x20111214),
        )))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color(0x26111214), .60f to Color(0xC9111214),
            .83f to Color(0xF5111214), 1f to DetailBackdropBase,
        )))
    }
}

/**
 * Additional viewport-local dimming for the scrolled detail page. Applied
 * above both regular and shared-hero backdrops, below every control and
 * preview surface. A single gradient draw avoids full-screen GPU blur or
 * a second decoded image on older TVs.
 */
@Composable
internal fun DetailReadingShade(progress: State<Float>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val fraction = progress.value.coerceIn(0f, 1f)
        if (fraction <= 0f) return@Canvas
        val eased = fraction * fraction * (3f - 2f * fraction)
        drawRect(Brush.verticalGradient(
            0f to DetailBackdropBase.copy(alpha = .64f * eased),
            .22f to DetailBackdropBase.copy(alpha = .70f * eased),
            .42f to DetailBackdropBase.copy(alpha = .82f * eased),
            .76f to DetailBackdropBase.copy(alpha = .94f * eased),
            1f to DetailBackdropBase.copy(alpha = .98f * eased),
        ))
    }
}

@Composable
private fun ResourceRow(label: String, hint: String? = null, content: @Composable () -> Unit) {
    val visual = if (BuildConfig.DEBUG) LocalDetailVisualReview.current else null
    val rowModifier = Modifier.fillMaxWidth().padding(bottom = ResourceSpacing)
    Row(if (visual == DetailVisualReview.Editorial) rowModifier.background(visual.surface) else rowModifier,
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(if (visual != null) 116.dp else 108.dp)) {
            Text(label, Modifier.padding(start = if (visual == DetailVisualReview.Editorial) 12.dp else 0.dp),
                color = visual?.quiet ?: DetailInk, fontSize = PrologueTokens.Body, fontWeight = FontWeight.Medium)
            if (hint != null) Text(hint, color = DetailQuiet, fontSize = 11.sp)
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun DetailControl(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    current: Boolean = false,
    playing: Boolean = false,
    primary: Boolean = false,
    secondary: Boolean = false,
    enabled: Boolean = true,
    choice: Boolean = false,
    watched: Float = 0f,
    episodeLabel: Boolean = false,
    dropdown: Boolean = false,
    marquee: Boolean = false,
) {
    if (BuildConfig.DEBUG) LocalDetailVisualReview.current?.let { visual ->
        ReviewDetailControl(visual, label, modifier, current, playing, primary, secondary, enabled, onClick)
        return
    }
    var focused by remember { mutableStateOf(false) }
    val scrollLabel = focused && (episodeLabel || marquee)
    MistButton(
        onClick = onClick,
        height = if (episodeLabel) episodeControlHeight() / LocalTvSizeProfile.current.height else PrologueTokens.DetailControl.Height,
        modifier = modifier.onFocusChanged { focused = it.isFocused }.semantics { if (current) selected = true }.then(
            if (watched <= 0f || watched >= 1f) Modifier else Modifier.drawWithContent {
                drawContent()
                val inset = 10.dp.toPx()
                val y = size.height - 2.dp.toPx()
                drawLine(PrologueTokens.Success, androidx.compose.ui.geometry.Offset(inset, y),
                    androidx.compose.ui.geometry.Offset(inset + (size.width - inset * 2).coerceAtLeast(0f) * watched, y),
                    strokeWidth = 2.dp.toPx())
            }
        ),
        enabled = enabled,
        containerColor = when {
            primary -> Color.White.copy(alpha = .125f)
            secondary -> Color.White.copy(alpha = .055f)
            current -> Color.White.copy(alpha = .045f)
            episodeLabel -> Color.White.copy(alpha = .025f)
            else -> Color.Transparent
        },
        padding = PaddingValues(horizontal = if (choice) 12.dp else PrologueTokens.ButtonPadding),
        shape = if (choice) PrologueTokens.ControlShape else PrologueTokens.DetailControl.PrimaryShape,
        focusedScale = if (primary) 1f else PrologueTokens.DetailControl.FocusScale,
    ) {
        if (primary) {
            Icon(painterResource(R.drawable.ic_action_play), null, Modifier.size(tvIcon(19.dp)))
            Spacer(Modifier.width(6.dp))
        }
        if (playing) {
            Icon(painterResource(R.drawable.ic_player_pause), null, Modifier.size(tvIcon(PrologueTokens.AuxiliaryIcon)))
            Spacer(Modifier.width(7.dp))
        } else if (current || watched >= 1f) {
            Icon(painterResource(R.drawable.ic_panel_check), if (watched >= 1f) "已看完" else "已选中", Modifier.size(tvIcon(PrologueTokens.AuxiliaryIcon)))
            Spacer(Modifier.width(7.dp))
        }
        Text(label, modifier = (if (dropdown || episodeLabel || marquee) Modifier.weight(1f, fill = false) else Modifier)
            .then(if (scrollLabel) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier),
            fontSize = tvControlText(PrologueTokens.ButtonText), fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = if (episodeLabel && !focused && LocalTvSizeProfile.current.text >= 1.23f) 2 else 1,
            softWrap = !scrollLabel, overflow = if (scrollLabel) TextOverflow.Clip else TextOverflow.Ellipsis)
        if (dropdown) {
            Spacer(Modifier.width(8.dp))
            Icon(painterResource(R.drawable.ic_chevron_down), "选季", Modifier.size(16.dp))
        }
    }
}

@Composable
private fun episodeControlHeight(): Dp {
    val profile = LocalTvSizeProfile.current
    return with(LocalDensity.current) {
        tvTextRow(profile.row(PrologueTokens.ButtonHeight), profile.controlText(PrologueTokens.ButtonText), lines = if (profile.text >= 1.23f) 2 else 1)
    }
}
