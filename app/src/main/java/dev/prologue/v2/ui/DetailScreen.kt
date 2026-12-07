package dev.prologue.v2.ui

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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.painterResource
import dev.prologue.v2.R
import dev.prologue.v2.BuildConfig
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
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import dev.prologue.v2.TmdbArtworkSet
import dev.prologue.v2.DetailCredits
import dev.prologue.v2.DetailMetadata
import dev.prologue.v2.TmdbId
import dev.prologue.v2.TmdbImage
import dev.prologue.v2.model.FilmDetail
import dev.prologue.v2.model.Film
import dev.prologue.v2.navigation.rememberGridFocus
import dev.prologue.v2.navigation.pageFocus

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
    sourceSeason: Int? = null,
    stationNames: List<String> = emptyList(),
    stationIds: List<String> = emptyList(),
    validatingCache: Boolean = false,
    staleCache: Boolean = false,
    selectedStation: Int = -1,
    findingStations: Boolean = false,
    resourceSearch: ResourceSearch = ResourceSearch.Idle,
    onRetrySearch: () -> Unit = {},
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
    onFullscreen: (fromPreview: Boolean, episodeKey: String?) -> Unit,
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
    val episodes = detail.lines.getOrNull(lineIndex)?.episodes.orEmpty()
    val playable = episodes.isNotEmpty()
    val restoreEpisode = returnEpisodeKey?.let { id ->
        episodes.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            ?: episodeIndex.takeIf { it in episodes.indices }
    }
    val episodeTarget = restoreEpisode
    LaunchedEffect(episodeGrid, episodeTarget) {
        if (episodeTarget != null && episodeTarget in episodes.indices &&
            episodeGrid.layoutInfo.visibleItemsInfo.none { it.index == episodeTarget }) {
            episodeGrid.scrollToItem(episodeTarget)
        }
    }
    val searching = resourceSearch == ResourceSearch.Searching
    val preferPreviewFocus = remember { focusPreview || searching }
    var entryFocused by remember { mutableStateOf(restoreEpisode != null) }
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
        listOf(metadataFilm.year, metadataFilm.category, metadataFilm.genre.takeUnless { it == metadataFilm.category }.orEmpty(),
            metadataFilm.rating.takeIf { it.isNotBlank() }?.let { "★ $it" }.orEmpty())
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
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = if (editorial) 56.dp else 44.dp)
        .padding(top = if (visual != null) 36.dp else 52.dp, bottom = 26.dp)) {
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
                if (metadataText.isNotEmpty()) {
                    Text(
                        metadataText, Modifier.padding(top = 10.dp).heroDetailLayer(heroProgress, .28f, .83f), color = quiet, fontSize = if (visual != null) 15.sp else PrologueTokens.Body,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (summary.isNotBlank()) Text(summary, Modifier.padding(top = 12.dp).heroDetailLayer(heroProgress, .28f, .83f),
                    color = if (visual != null) quiet else ink.copy(alpha = .83f),
                    fontSize = if (visual != null) 16.sp else PrologueTokens.Body, lineHeight = if (visual != null) 24.sp else 22.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 17.dp).heroDetailLayer(heroProgress, .44f, 1f).heightIn(min = PrologueTokens.DetailControl.Height), horizontalArrangement = Arrangement.spacedBy(if (visual != null) 12.dp else 8.dp)) {
                    if (playable) {
                        DetailControl(
                            label = "全屏播放",
                            modifier = Modifier.pageFocus(!entryFocused && !preferPreviewFocus, requester = playFocus, onRestored = onEntryFocused)
                                .focusProperties { right = detailsFocus },
                            primary = true,
                            onClick = { onFullscreen(false, null) },
                        )
                    }
                    if (!playable && searchMessage != null) {
                        DetailControl("手动搜索", modifier = Modifier.pageFocus(!entryFocused && !canRetrySearch, onEntryFocused), enabled = !loading, onClick = onManualSearch)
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
                Modifier.weight(if (editorial) .88f else if (visual != null) .90f else 1.06f).aspectRatio(16f / 9f)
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
                        if (canRetryPlayback) {
                            if (!loading) onSelect(lineIndex, episodeIndex)
                        } else onFullscreen(true, null)
                    }) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (hasFrame) reviewFrame?.invoke(this)
                if (!hasFrame) {
                    if (!searching) Box(Modifier.matchParentSize().background(
                        if (previewFocused) Color(0xFF22242A) else Color(0xFF17191F),
                    ))
                    if (!searching)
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
                                previewIdle -> "按确定播放"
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
                if (visual != null && previewFocused) {
                    Box(Modifier.matchParentSize().border(2.dp, visual.highlight, previewShape))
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
                            onClick = { onStation(index) },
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
                            modifier = Modifier.widthIn(max = 160.dp),
                            current = index == lineIndex,
                            choice = true,
                            enabled = line.episodes.isNotEmpty(),
                            onClick = {
                                if (!loading && (index != lineIndex || !hasFrame)) {
                                    onSelect(index, episodeIndex.coerceAtMost(line.episodes.lastIndex))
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
            if (playable) Text("${episodes.size} 集", color = quiet, fontSize = PrologueTokens.Caption)
            focusedEpisode?.let { name ->
                Text(name, Modifier.weight(1f).padding(start = 10.dp), color = quiet, fontSize = PrologueTokens.Metadata)
            }
        }
        if (playable) {
            val gridFocus = rememberGridFocus(episodeGrid, 3, episodes.size, contentKey = episodes)
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = episodeGrid,
                modifier = with(gridFocus) {
                    Modifier.fillMaxWidth().padding(start = if (visual != null) 116.dp else 108.dp)
                        .height(if (episodes.size <= 2) 42.dp else if (visual != null && episodes.size <= 6) 92.dp else 138.dp).focusGroup().gridKeys()
                },
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(episodes) { index, episode ->
                    DetailControl(
                        label = episode.title,
                        modifier = gridFocus.item(Modifier.fillMaxWidth(), index, index == episodeTarget, onEpisodeFocusRestored)
                            .onFocusChanged {
                            if (it.isFocused) focusedEpisode = episode.title
                            else if (focusedEpisode == episode.title) focusedEpisode = null
                        },
                        current = index == episodeIndex,
                        choice = true,
                        playing = index == episodeIndex && playing,
                        onClick = {
                            if (!loading) {
                                if (index == episodeIndex && playing) {
                                    onFullscreen(false, episode.id)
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
) {
    if (BuildConfig.DEBUG) LocalDetailVisualReview.current?.let { visual ->
        ReviewDetailControl(visual, label, modifier, current, playing, primary, secondary, enabled, onClick)
        return
    }
    MistButton(
        onClick = onClick,
        modifier = modifier.semantics { if (current) selected = true },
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
            Icon(painterResource(R.drawable.ic_hero_play), null, Modifier.size(PrologueTokens.ButtonIcon))
            Spacer(Modifier.width(6.dp))
        }
        if (playing) {
            Text("▮▮", fontSize = 10.sp)
            Spacer(Modifier.width(7.dp))
        } else if (current) {
            Text("✓", fontSize = PrologueTokens.Metadata)
            Spacer(Modifier.width(7.dp))
        }
        Text(label, fontSize = PrologueTokens.ButtonText, fontWeight = FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
