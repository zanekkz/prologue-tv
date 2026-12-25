package dev.prologue.ui

import androidx.compose.animation.core.*
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.focusGroup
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
import androidx.compose.ui.input.key.*
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import dev.prologue.TmdbArtworkSet
import dev.prologue.DetailCredits
import dev.prologue.DetailMetadata
import dev.prologue.TmdbId
import dev.prologue.TmdbImage
import dev.prologue.model.FilmDetail
import dev.prologue.model.Film
import dev.prologue.navigation.rememberGridFocus
import dev.prologue.navigation.pageFocus

private val DetailInk = Color(0xFFEDEEF2)
private val DetailQuiet = Color(0xFFADB4C3)
private val SelectedInk = Color(0xFFF0ECE4)
private val ResourceSpacing = PrologueTokens.Space8
internal enum class ResourceSearch { Idle, Searching, Empty, Unconfirmed, Failed, Partial }

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun DetailScreen(
    title: String,
    detail: FilmDetail,
    artwork: TmdbArtworkSet?,
    metadataFilm: Film? = null,
    tmdbScore: String? = null,
    voteCount: Int = 0,
    episodeMarks: Map<String, Float> = emptyMap(),
    sourceSeason: Int? = null,
    episodeSeason: Int? = null,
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
    seasonFocus: FocusRequester? = null,
    onManualSearch: () -> Unit = {},
    onStation: (Int) -> Unit = {},
    lineIndex: Int,
    episodeIndex: Int,
    loading: Boolean,
    hasFrame: Boolean,
    previewLoading: Boolean,
    previewIdle: Boolean = false,
    playing: Boolean = false,
    failure: String?,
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
    modifier: Modifier = Modifier,
    reviewFrame: (@Composable BoxScope.() -> Unit)? = null,
) {
    val visual = if (BuildConfig.DEBUG) LocalDetailVisualReview.current else null
    val editorial = visual == DetailVisualReview.Editorial
    val ink = visual?.ink ?: DetailInk
    val quiet = visual?.quiet ?: DetailQuiet
    val archive by key(archiveKey) {
        produceState(cachedMetadata, archiveKey) { value = loadMetadata() ?: cachedMetadata }
    }
    val baseCaption = heroTitle ?: archive?.title?.takeIf(String::isNotBlank) ?: title
    val caption = sourceSeason?.let { "$baseCaption · 第${it}季" } ?: baseCaption
    val linePositions = remember(detail.lines) { mutableMapOf<Int, String>() }
    val episodes = detail.lines.getOrNull(lineIndex)?.episodes.orEmpty()
    SideEffect {
        episodes.getOrNull(episodeIndex)?.let { linePositions[lineIndex] = it.id }
    }
    val playable = episodes.isNotEmpty()
    val restoreEpisode = returnEpisodeKey?.let { id ->
        episodes.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            ?: episodeIndex.takeIf { it in episodes.indices }
    }
    var jumpTarget by remember(episodes) { mutableStateOf<Int?>(null) }
    val episodeTarget = jumpTarget ?: restoreEpisode
    LaunchedEffect(episodeGrid, episodeTarget) {
        if (episodeTarget != null && episodeTarget in episodes.indices &&
            episodeGrid.layoutInfo.visibleItemsInfo.none { it.index == episodeTarget }) {
            episodeGrid.scrollToItem(episodeTarget)
        }
    }
    val searching = resourceSearch == ResourceSearch.Searching
    val preferPreviewFocus = remember { focusPreview || searching }
    val lineTarget = lineIndex.takeIf { restoreLine && playable }
    dev.prologue.navigation.RestoreListFocus(lineState, lineTarget, detail.lines.size)
    var entryFocused by remember { mutableStateOf(restoreEpisode != null || lineTarget != null) }
    val onEntryFocused = { entryFocused = true }
    val canRetrySearch = !playable && resourceSearch in listOf(ResourceSearch.Failed, ResourceSearch.Partial)
    val searchMessage = when (resourceSearch) {
        ResourceSearch.Empty -> "暂未找到播放资源"
        ResourceSearch.Unconfirmed -> "未找到可确认的播放资源"
        ResourceSearch.Failed -> "加载失败"
        ResourceSearch.Partial -> if (playable) "部分影视站点加载失败" else "部分影视站点加载失败，暂未找到资源"
        else -> null
    }
    val metadata = if (metadataFilm != null) {
        listOf(metadataFilm.year, metadataFilm.category, metadataFilm.genre.takeUnless { it == metadataFilm.category }.orEmpty())
    } else listOf(detail.year, detail.genre)
    val duration = archive?.facts.orEmpty().firstOrNull { it.first == "片长" || it.first == "单集片长" || it.first == "季数" }?.let { (label, value) -> if (label == "季数") "$value 季" else value }
    val metadataText = (metadata + duration.orEmpty()).filter { it.isNotBlank() }.distinct().joinToString("  ·  ")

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
    var focusedEpisode by remember(episodes) { mutableStateOf<String?>(null) }
    val detailScroll = rememberScrollState()
    var episodeAreaFocused by remember { mutableStateOf(false) }
    LaunchedEffect(episodeAreaFocused, episodes.size) {
        if (episodeAreaFocused && episodes.size > 6 && detailScroll.maxValue in 1 until Int.MAX_VALUE) {
            detailScroll.animateScrollTo(detailScroll.maxValue, TvMotion.control())
        }
    }
    Column(modifier.verticalScroll(detailScroll).padding(
        horizontal = if (editorial) 56.dp else 44.dp,
    ).padding(top = if (visual != null) 36.dp else 42.dp, bottom = 26.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (editorial) 56.dp else 42.dp)) {
            Column(Modifier.weight(1f).then(headerMotion)) {
                if (visual != null && heroLogo == null && artwork?.logo == null) {
                    Text(caption, color = ink, fontFamily = visual.titleFont, fontSize = visual.titleSize,
                        lineHeight = visual.titleSize * 1.07f,
                        fontWeight = if (editorial) FontWeight.Medium else FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else {
                    val titleHeight = with(LocalDensity.current) { maxOf(96.dp + 8.dp + 20.sp.toDp(), 78.sp.toDp()) }
                    Box(Modifier.fillMaxWidth().height(titleHeight).heroDetailLayer(heroProgress, .12f, .75f), contentAlignment = Alignment.BottomStart) {
                        Column {
                            ClearLogo(artwork?.logo.takeIf { heroTitle == null }, caption, readyLogo = heroLogo, caption = {
                                Text(caption, Modifier.padding(top = 8.dp), color = ink,
                                    fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }) {
                                Text(caption, color = ink, fontSize = PrologueTokens.ContentTitle, lineHeight = 39.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (metadataText.isNotEmpty() || tmdbScore != null) {
                    Row(Modifier.padding(top = 10.dp).heroDetailLayer(heroProgress, .28f, .83f),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (tmdbScore != null) {
                            TmdbScore(tmdbScore)
                            if (voteCount > 0) Text("${voteCount} 人评分", color = quiet, fontSize = PrologueTokens.Caption)
                        }
                        Text(metadataText, color = quiet, fontSize = if (visual != null) 15.sp else PrologueTokens.Body,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (summary.isNotBlank()) Text(summary, Modifier.padding(top = 12.dp).heroDetailLayer(heroProgress, .28f, .83f),
                    color = if (visual != null) quiet else ink.copy(alpha = .83f),
                    fontSize = if (visual != null) 16.sp else PrologueTokens.Body, lineHeight = if (visual != null) 24.sp else 22.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 17.dp).heroDetailLayer(heroProgress, .44f, 1f).heightIn(min = PrologueTokens.DetailControl.Height), horizontalArrangement = Arrangement.spacedBy(if (visual != null) 12.dp else 8.dp)) {
                    if (playable) {
                        DetailControl(
                            label = when {
                                hasFrame || playing -> "全屏播放"
                                previewLoading -> "正在连接"
                                episodes.getOrNull(episodeIndex)?.id?.let { episodeMarks[it] }?.let { it > 0f && it < 1f } == true -> "继续播放"
                                episodes.size > 1 -> "播放本集"
                                else -> "播放影片"
                            },
                            modifier = Modifier.pageFocus(!entryFocused && !preferPreviewFocus, requester = playFocus, onRestored = onEntryFocused)
                                .focusProperties { right = detailsFocus },
                            primary = true,
                            onClick = { onFullscreen(false, null, false) },
                        )
                    }
                    if (browseSeasons == null && canBrowseOtherResources && (playable || searchMessage != null)) {
                        DetailControl(if (playable) "查找其他资源" else "手动搜索",
                            modifier = Modifier.pageFocus(!playable && !entryFocused && !canRetrySearch, onEntryFocused),
                            enabled = !loading, onClick = onManualSearch)
                    }
                    DetailControl(
                        "查看详情",
                        modifier = Modifier.pageFocus(
                            !entryFocused && !playable && searchMessage == null, requester = detailsFocus, onRestored = onEntryFocused,
                        ).focusProperties {
                                if (playable) right = if (canRetryPlayback) retryFocus else previewFocus
                            },
                        secondary = true,
                        onClick = { showDetails = true },
                    )
                }
            }
            var previewFocused by remember { mutableStateOf(false) }
            val previewShape = visual?.let { RoundedCornerShape(it.previewRadius) } ?: PrologueTokens.DetailControl.Shape
            Box(
                Modifier.weight(if (editorial) .88f else .90f).aspectRatio(16f / 9f)
                    .clip(previewShape)
                    .onGloballyPositioned {
                        val point = it.positionInRoot()
                        onVideoBounds(Rect(point.x, point.y, point.x + it.size.width, point.y + it.size.height))
                    }
                    .semantics { contentDescription = "视频小窗" }
                    .pageFocus(!entryFocused && preferPreviewFocus && playable && !canRetryPlayback, requester = previewFocus, onRestored = onEntryFocused)
                    .focusProperties { if (playable) left = detailsFocus }
                    .onFocusChanged { previewFocused = it.isFocused }
                    .then(if (playable) Modifier.clickable(role = Role.Button, onClick = {
                        if (canRetryPlayback || previewIdle) {
                            if (!loading) onSelect(lineIndex, episodeIndex)
                        } else onFullscreen(true, null, false)
                    }) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (hasFrame) reviewFrame?.invoke(this)
                if (!hasFrame) {
                    if (!searching) {
                        DetailBackdrop(artwork, detail.backdrop, Modifier.matchParentSize(), heroBackdrop)
                        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = if (previewFocused) .46f else .62f)))
                    }
                    if (!searching) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.padding(18.dp)) {
                            if (searching || previewLoading || playable && !previewIdle && failure == null) DetailSpinner(22)
                            Text(
                                when {
                                    searching -> "正在查找播放资源…"
                                    failure?.contains("线路解析失败") == true -> "线路解析失败"
                                    failure == "视频加载失败" -> failure
                                    failure != null -> "加载失败"
                                    previewLoading -> "正在加载视频…"
                                    !playable -> searchMessage ?: "暂未找到播放资源"
                                    previewIdle -> "按确定播放预览"
                                    else -> "正在等待画面…"
                                },
                                color = quiet, fontSize = PrologueTokens.Body,
                            )
                            if (canRetrySearch) {
                                DetailControl("重试搜索", modifier = Modifier.pageFocus(!entryFocused && !loading, onEntryFocused), enabled = !loading, onClick = onRetrySearch)
                            } else if (canRetryPlayback) {
                                DetailControl("重试播放",
                                    modifier = Modifier.pageFocus(!entryFocused && preferPreviewFocus && !loading,
                                        requester = retryFocus, onRestored = onEntryFocused)
                                        .focusProperties { left = playFocus },
                                    enabled = !loading,
                                    onClick = {
                                        playFocus.requestFocus()
                                        onSelect(lineIndex, episodeIndex)
                                    },
                                )
                            }
                        }
                    }
                }
                if (previewFocused) {
                    Box(Modifier.matchParentSize().border(2.dp, visual?.highlight ?: PrologueTokens.Settings.FocusEdge, previewShape))
                }
            }
        }

        if (visual != null) {
            Spacer(Modifier.height(if (editorial) 26.dp else 12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(visual.quiet.copy(alpha = .20f)))
        }
        Row(Modifier.padding(top = if (visual != null) 12.dp else 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("播放资源", color = ink, fontSize = if (visual != null) 21.sp else 19.sp, fontWeight = FontWeight.SemiBold)
            if (stationSwitchPending || searching || findingStations) {
                DetailSpinner(14)
                Text(when {
                    stationSwitchPending -> "正在切换影视站点…"
                    searching -> "正在搜索影视站点…"
                    staleCache -> "缓存资源待验证，正在后台更新…"
                    validatingCache -> "正在后台校验资源…"
                    else -> "正在补充其他影视站点…"
                },
                    color = quiet, fontSize = PrologueTokens.Caption)
            } else if (searchMessage != null) {
                Text(searchMessage, color = quiet, fontSize = PrologueTokens.Caption)
            }
        }
        if (stationSwitchFailed) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("站点切换失败", color = quiet, fontSize = PrologueTokens.Caption)
                DetailControl("重试切换", onClick = retryStationSwitch)
            }
        }
        if (stationNames.isNotEmpty()) {
            ResourceRow("影视站点") {
                LazyRow(
                    modifier = Modifier.focusGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(stationNames, key = { index, _ -> stationIds.getOrNull(index) ?: index }) { index, name ->
                        DetailControl(
                            label = name, modifier = Modifier.widthIn(max = 160.dp),
                            current = index == selectedStation,
                            choice = true,
                            onClick = {
                                if (index == selectedStation && playable && !loading && !stationSwitchPending && failure == null)
                                    onFullscreen(false, null, false)
                                else if (index != selectedStation || failure != null) onStation(index)
                            },
                        )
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
                            label = line.label,
                            modifier = Modifier.widthIn(max = 160.dp).pageFocus(index == lineTarget, onLineRestored),
                            current = index == lineIndex,
                            choice = true,
                            enabled = line.episodes.isNotEmpty(),
                            onClick = {
                                if (!loading && index == lineIndex && failure == null) {
                                    onFullscreen(false, null, true)
                                } else if (!loading) {
                                    val lastEpisode = linePositions[index]
                                    val position = line.episodes.indexOfFirst { it.id == lastEpisode }
                                    onSelect(index, position.coerceAtLeast(0))
                                }
                            },
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("选集", color = ink, fontSize = PrologueTokens.SectionTitle, fontWeight = FontWeight.SemiBold)
            if (browseSeasons != null || episodeSeason != null) {
                Text(episodeSeason?.let { "第${it}季" } ?: "未标注季数",
                    color = ink, fontSize = PrologueTokens.Body, fontWeight = FontWeight.SemiBold)
            }
            if (episodes.size > 6 && browseSeasons == null) Text(caption, Modifier.widthIn(max = 250.dp),
                color = quiet, fontSize = PrologueTokens.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (playable) Text("${episodes.size} 集", color = quiet, fontSize = PrologueTokens.Caption)
            val episodeName = focusedEpisode
            if (episodeName != null) {
                Text(episodeName, Modifier.weight(1f), color = quiet, fontSize = PrologueTokens.Metadata,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (browseSeasons != null) {
                DetailControl("更多片源", modifier = seasonFocus?.let { Modifier.focusRequester(it) } ?: Modifier,
                    choice = true, onClick = browseSeasons)
            }
        }
        if (playable) {
            val quickFocus = remember { FocusRequester() }
            val columns = if (episodes.size <= 20) 3 else 4
            val rowHeight = PrologueTokens.ButtonHeight + 8.dp
            val rows = (episodes.size + columns - 1) / columns
            val gridHeight = minOf(rowHeight * rows - 8.dp,
                (LocalConfiguration.current.screenHeightDp.dp - 160.dp)
                    .coerceAtLeast(138.dp))
            if (episodes.size > 40) {
                val segmentSize = 40
                val segmentCount = (episodes.size - 1) / segmentSize + 1
                val activeSegment by remember(episodeGrid) {
                    derivedStateOf { episodeGrid.firstVisibleItemIndex / segmentSize }
                }
                val segmentState = androidx.compose.foundation.lazy.rememberLazyListState()
                ResourceRow("快速定位") {
                    Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DetailControl("开头", modifier = Modifier.focusRequester(quickFocus),
                            onClick = { jumpTarget = 0 })
                        DetailControl("末尾", onClick = { jumpTarget = episodes.lastIndex })
                        if (episodeIndex in episodes.indices) {
                            DetailControl("当前选集", onClick = { jumpTarget = episodeIndex })
                        }
                        LazyRow(state = segmentState, modifier = Modifier.weight(1f).focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(segmentCount) { segment ->
                                val start = segment * segmentSize
                                val end = minOf(start + segmentSize, episodes.size)
                                DetailControl("${start + 1}–$end", current = segment == activeSegment,
                                    choice = true, onClick = { jumpTarget = start })
                            }
                        }
                    }
                }
            }
            val gridFocus = rememberGridFocus(episodeGrid, columns, episodes.size, contentKey = episodes)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = episodeGrid,
                modifier = with(gridFocus) {
                    Modifier.fillMaxWidth().padding(start = if (visual != null) 116.dp else 108.dp)
                        .height(gridHeight).onFocusChanged { episodeAreaFocused = it.hasFocus }
                        .focusGroup().gridKeys()
                },
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(episodes) { index, episode ->
                    DetailControl(
                        label = episode.title,
                        watched = episodeMarks[episode.id] ?: 0f,
                        modifier = gridFocus.item(Modifier.fillMaxWidth().focusProperties {
                            if (episodes.size > 40 && index % columns == 0) left = quickFocus
                        }, index, index == episodeTarget) {
                            if (jumpTarget == index) jumpTarget = null else onEpisodeFocusRestored()
                        }
                            .onFocusChanged {
                            if (it.isFocused) focusedEpisode = episode.title
                            else if (focusedEpisode == episode.title) focusedEpisode = null
                        },
                        current = index == episodeIndex,
                        choice = true,
                        playing = index == episodeIndex && playing,
                        onClick = {
                            if (!loading) {
                                if (index == episodeIndex && failure == null && !previewIdle) {
                                    onFullscreen(false, episode.id, false)
                                } else if (index != episodeIndex || !hasFrame || failure != null) {
                                    onSelect(lineIndex, index)
                                }
                            }
                        },
                    )
                }
            }
        } else if (!searching && searchMessage == null) {
            TvFeedback("暂无可播放选集")
        }
    }
    if (showDetails) {
        val archiveMetadata = if (sourceSeason == null) archive else archive?.let { metadata ->
            metadata.copy(facts = metadata.facts.map { (label, value) ->
                (if (label == "首播日期") "剧集首播日期" else label) to value
            })
        }
        DetailArchive(caption, summary, metadataText, artwork, archiveMetadata, archiveKey, loadCredits, loadGallery, heroBackdrop) {
            showDetails = false
            restoreDetailsFocus = true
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
    Box(modifier.background(PrologueTokens.Background)) {
        if (heroBackground != null) {
            val image = remember(heroBackground) { heroBackground.asImageBitmap() }
            Image(image, null, Modifier.matchParentSize(), alignment = Alignment.Center, contentScale = ContentScale.Crop)
        } else Artwork(source, 1280, Modifier.matchParentSize(), preferred = artwork?.backdrop, home = true)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to PrologueTokens.Background.copy(alpha = .93f), .40f to PrologueTokens.Background.copy(alpha = .73f),
            .68f to PrologueTokens.Background.copy(alpha = .34f), 1f to PrologueTokens.Background.copy(alpha = .12f),
        )))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to PrologueTokens.Background.copy(alpha = .15f), .38f to PrologueTokens.Background.copy(alpha = .12f),
            .66f to PrologueTokens.Background.copy(alpha = .72f), .86f to PrologueTokens.Background, 1f to PrologueTokens.Background,
        )))
    }
}

@Composable
private fun ResourceRow(label: String, hint: String? = null, content: @Composable () -> Unit) {
    val visual = if (BuildConfig.DEBUG) LocalDetailVisualReview.current else null
    val rowModifier = Modifier.fillMaxWidth().padding(bottom = 7.dp)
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

@OptIn(ExperimentalTvMaterial3Api::class)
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
) {
    if (BuildConfig.DEBUG) LocalDetailVisualReview.current?.let { visual ->
        ReviewDetailControl(visual, label, modifier, current, playing, primary, secondary, enabled, onClick)
        return
    }
    MistButton(
        onClick = onClick,
        modifier = modifier.semantics { if (current) selected = true }.then(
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
        role = when {
            primary -> MistRole.Primary
            secondary -> MistRole.Tertiary
            else -> MistRole.Secondary
        },
        shape = if (choice) PrologueTokens.ControlShape else androidx.compose.foundation.shape.CircleShape,
        focusedScale = PrologueTokens.DetailControl.FocusScale,
    ) {
        if (primary) {
            Icon(painterResource(R.drawable.ic_action_play), null, Modifier.size(PrologueTokens.ButtonIcon))
            Spacer(Modifier.width(6.dp))
        }
        if (playing) {
            Icon(painterResource(R.drawable.ic_player_pause), null, Modifier.size(PrologueTokens.AuxiliaryIcon))
            Spacer(Modifier.width(7.dp))
        } else if (current || watched >= 1f) {
            Icon(painterResource(R.drawable.ic_panel_check), if (watched >= 1f) "已看完" else "已选中", Modifier.size(PrologueTokens.AuxiliaryIcon))
            Spacer(Modifier.width(7.dp))
        }
        Text(label, fontSize = PrologueTokens.ButtonText, fontWeight = FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
