package dev.prologue.ui

import android.view.KeyEvent
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.focusable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import dev.prologue.playback.PlaybackPreferences
import dev.prologue.playback.VideoRemoteAction
import dev.prologue.playback.videoRemoteAction
import dev.prologue.playback.VideoWait
import dev.prologue.playback.videoWait
import androidx.tv.material3.*
import dev.prologue.BuildConfig
import dev.prologue.R
import dev.prologue.model.Line
import dev.prologue.navigation.pageFocus
import kotlinx.coroutines.delay
import java.util.Locale

private enum class Choices { Episodes, Lines, Settings }
private enum class Action { Rewind, Toggle, Forward, Episodes, Lines, Settings, Progress }

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
internal fun PlayerScreen(
    player: Player?,
    title: String,
    foreground: Boolean,
    lines: List<Line>,
    lineIndex: Int,
    episodeIndex: Int,
    loading: Boolean,
    failure: String?,
    preferences: PlaybackPreferences,
    onSubtitleInsets: (PlayerSubtitleInsets) -> Unit,
    onSelect: (Int, Int) -> Unit,
    onExit: () -> Unit,
    onLogin: (() -> Unit)? = null,
) {
    var controls by remember { mutableStateOf(false) }
    var choices by remember { mutableStateOf<Choices?>(null) }
    var playerSetting by remember { mutableStateOf<PlayerSetting?>(null) }
    var lastInput by remember { mutableLongStateOf(0L) }
    var focusedAction by remember { mutableStateOf<Action?>(null) }
    var drawerOrigin by remember { mutableStateOf<Action?>(null) }
    var drawerOpenedFromVideo by remember { mutableStateOf(false) }
    var rootFocusVersion by remember { mutableIntStateOf(0) }
    var focusAction by remember { mutableStateOf<Action?>(null) }
    var videoOkPressed by remember { mutableStateOf(false) }
    var seekVersion by remember(player) { mutableIntStateOf(0) }
    var seekHint by remember(player) { mutableStateOf(false) }
    var seekStart by remember(player) { mutableLongStateOf(0L) }
    var seekTarget by remember(player) { mutableLongStateOf(0L) }
    var playing by remember(player) { mutableStateOf(player?.playWhenReady == true) }
    var playbackState by remember(player) { mutableIntStateOf(player?.playbackState ?: Player.STATE_IDLE) }
    var tracks by remember(player) { mutableStateOf(player?.currentTracks ?: Tracks.EMPTY) }
    var seekPending by remember(player) { mutableStateOf(false) }
    var lastSeekKeyTime by remember { mutableLongStateOf(0L) }
    val buffering = playbackState == Player.STATE_BUFFERING
    val waitReason = videoWait(loading, buffering, playing, seekPending, failure != null)
    val waiting = waitReason != null && !seekHint
    val paused = player != null && !playing && !loading && failure == null &&
        playbackState == Player.STATE_READY
    var showLoading by remember { mutableStateOf(false) }
    var stalled by remember { mutableStateOf(false) }
    LaunchedEffect(waiting, player) {
        if (waiting) {
            delay(350)
            showLoading = true
        } else showLoading = false
    }
    LaunchedEffect(waiting, buffering, player) {
        stalled = false
        if (waiting && buffering) {
            delay(25_000)
            stalled = true
        }
    }
    val root = remember { FocusRequester() }
    val actionFocus = remember { Action.entries.associateWith { FocusRequester() } }
    var progressOrigin by remember { mutableStateOf(Action.Toggle) }
    var seekable by remember(player) { mutableStateOf(player?.isCurrentMediaItemSeekable == true) }
    val canSeek = seekable && !loading && failure == null
    val canToggle = !loading && (player != null || failure != null)
    val overlayActive = controls && choices == null
    val controlsAlpha = remember { Animatable(0f) }
    val fadingControls by remember { derivedStateOf { controlsAlpha.value > 0f } }
    LaunchedEffect(overlayActive) {
        if (BuildConfig.DEBUG) Log.d("ProloguePlayback", "controls opacity target=$overlayActive from=${controlsAlpha.value}")
        controlsAlpha.animateTo(if (overlayActive) 1f else 0f, TvMotion.control())
        if (BuildConfig.DEBUG) Log.d("ProloguePlayback", "controls opacity reached=${controlsAlpha.value}")
    }
    val subtitleInsets = when {
        choices == Choices.Settings -> PlayerSubtitleInsets(end = PlayerSettingsWidth)
        choices != null -> PlayerSubtitleInsets(end = PlayerChoicesWidth)
        overlayActive || fadingControls -> PlayerSubtitleInsets(bottom = PrologueTokens.PlayerControls.SubtitleClearance)
        seekHint -> PlayerSubtitleInsets(bottom = 88.dp)
        else -> PlayerSubtitleInsets()
    }
    SideEffect { onSubtitleInsets(subtitleInsets) }
    val line = lines.getOrNull(lineIndex)
    val episode = line?.episodes?.getOrNull(episodeIndex)
    val canChooseEpisodes = (line?.episodes?.size ?: 0) > 1
    val canChooseLines = lines.count { it.episodes.isNotEmpty() } > 1
    val firstMenuAction = when {
        canChooseEpisodes -> Action.Episodes
        canChooseLines -> Action.Lines
        canToggle -> Action.Toggle
        else -> Action.Settings
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playing = playWhenReady
            }
            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
            }
            override fun onTracksChanged(value: Tracks) { tracks = value }
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_AVAILABLE_COMMANDS_CHANGED)) {
                    seekable = player.isCurrentMediaItemSeekable
                }
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }

    fun touch() { lastInput++ }
    fun hide() {
        controls = false
        choices = null
        focusAction = null
        focusedAction = null
        seekHint = false
        rootFocusVersion++
    }
    fun show() {
        controls = true
        seekHint = false
        touch()
    }
    fun togglePlayback() {
        if (onLogin != null) { onLogin(); return }
        player?.let {
            if (it.playbackState == Player.STATE_ENDED) {
                it.seekTo(0)
                it.play()
            } else if (it.playWhenReady) it.pause() else it.play()
            playing = it.playWhenReady
        }
        if (controls) touch()
    }
    fun seek(ahead: Boolean, seconds: Long = 10) {
        val activePlayer = player ?: return
        if (!activePlayer.isCurrentMediaItemSeekable) return
        val delta = if (ahead) seconds * 1_000 else -seconds * 1_000
        val duration = activePlayer.progressDuration()
        val base = if (seekPending) seekTarget else activePlayer.currentPosition
        val target = dev.prologue.playback.seekDestination(base, delta, duration)
        if (!seekHint) seekStart = base
        seekPending = true
        if (BuildConfig.DEBUG) Log.d("ProloguePlayback", "seek delta=$delta target=$target playing=${activePlayer.playWhenReady}")
        seekTarget = target
        seekHint = true
        seekVersion++
        touch()
    }
    fun seekFromKey(key: KeyEvent) {
        if (key.action == KeyEvent.ACTION_DOWN &&
            (key.repeatCount == 0 || key.eventTime - lastSeekKeyTime >= 150L)) {
            lastSeekKeyTime = key.eventTime
            seek(videoRemoteAction(key.keyCode) == VideoRemoteAction.Forward,
                if (key.repeatCount >= 6) 30 else 10)
        }
    }
    fun openChoices(panel: Choices, origin: Action? = null) {
        if (choices == panel) return
        if (choices == null) {
            drawerOpenedFromVideo = !controls
            drawerOrigin = origin
        }
        show()
        choices = panel
    }
    fun closeChoices() {
        choices = null
        if (drawerOpenedFromVideo) hide()
        else {
            focusAction = drawerOrigin
            if (drawerOrigin == null) rootFocusVersion++
            touch()
        }
    }
    @Composable
    fun controlFocus(target: Action): Modifier =
        Modifier.pageFocus(overlayActive && focusAction == target, actionFocus.getValue(target)) { focusAction = null }
            .focusProperties {
                canFocus = overlayActive && (target != Action.Progress || canSeek)
                if (target == Action.Progress) {
                    up = FocusRequester.Cancel
                    val originAvailable = when (progressOrigin) {
                        Action.Toggle -> canToggle
                        Action.Episodes -> canChooseEpisodes
                        Action.Lines -> canChooseLines
                        Action.Rewind, Action.Forward -> canSeek
                        else -> true
                    }
                    down = actionFocus.getValue(if (originAvailable) progressOrigin else Action.Settings)
                } else {
                    up = if (canSeek) actionFocus.getValue(Action.Progress) else FocusRequester.Cancel
                    down = FocusRequester.Cancel
                }
            }
            .onFocusChanged {
                if (it.isFocused) {
                    focusedAction = target
                    if (target != Action.Progress) progressOrigin = target
                    touch()
                } else if (focusedAction == target) focusedAction = null
            }
    LaunchedEffect(playbackState, canChooseEpisodes, episodeIndex) {
        if (playbackState == Player.STATE_ENDED && episodeIndex >= (line?.episodes?.lastIndex ?: 0)) {
            show()
            focusAction = Action.Toggle
        }
    }
    LaunchedEffect(failure) {
        if (failure != null) { show(); focusAction = Action.Toggle }
    }
    val autoHideControls = foreground && overlayActive && playerSetting == null &&
        failure == null && playbackState != Player.STATE_ENDED
    LaunchedEffect(autoHideControls, lastInput) {
        if (autoHideControls) {
            delay(5_000)
            hide()
        }
    }
    LaunchedEffect(rootFocusVersion) {
        if (choices == null) {
            withFrameNanos { }
            root.requestFocus()
        }
    }
    LaunchedEffect(player, seekVersion, foreground) {
        if (!foreground || player == null) {
            seekHint = false
            seekPending = false
            return@LaunchedEffect
        }
        if (seekPending) {
            delay(260)
            if (player.isCurrentMediaItemSeekable) player.seekTo(seekTarget)
            seekPending = false
            delay(650)
            seekHint = false
        }
    }
    fun back() {
        if (BuildConfig.DEBUG) Log.d("ProloguePlayback", "back controls=$controls choices=$choices")
        when {
            playerSetting != null -> playerSetting = null
            choices != null -> closeChoices()
            controls -> hide()
            else -> onExit()
        }
    }
    BackHandler(onBack = ::back)

    Box(
        Modifier.fillMaxSize()
            .onPreviewKeyEvent { event ->
                val key = event.nativeKeyEvent
                val down = key.action == KeyEvent.ACTION_DOWN
                if (down) touch()
                when (key.keyCode) {
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                        if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) back()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        if (down && key.repeatCount == 0) {
                            videoOkPressed = choices == null &&
                                (focusedAction == null || focusedAction == Action.Progress)
                        }
                        if (!videoOkPressed) false
                        else {
                            if (!down) {
                                videoOkPressed = false
                                if (!key.isCanceled) togglePlayback()
                            }
                            true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (choices != null) false
                        else if (controls) {
                            if (focusedAction != null) false
                            else {
                                if (down && key.repeatCount == 0) {
                                    focusAction = if (key.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) firstMenuAction
                                        else if (canChooseLines) Action.Lines else Action.Toggle
                                }
                                true
                            }
                        } else {
                            if (down && key.repeatCount == 0) {
                                if (videoRemoteAction(key.keyCode) == VideoRemoteAction.Controls) {
                                    show()
                                    focusAction = if (canToggle) Action.Toggle else Action.Settings
                                } else if (canChooseEpisodes) openChoices(Choices.Episodes)
                            }
                            true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        if (choices != null) false
                        else if (!controls || focusedAction == Action.Progress ||
                            key.keyCode == KeyEvent.KEYCODE_MEDIA_REWIND ||
                            key.keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                            seekFromKey(key)
                            true
                        } else {
                            if (focusedAction == null && down &&
                                key.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) focusAction = Action.Toggle
                            false
                        }
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (down && key.repeatCount == 0 && choices == null) togglePlayback()
                        true
                    }
                    else -> false
                }
            }
            .focusProperties { canFocus = choices == null }
            .focusRequester(root).focusable(),
    ) {
        val showSeek = seekHint && choices == null && !loading
        val seekAlpha = animateFloatAsState(
            targetValue = if (showSeek && !controls) 1f else 0f,
            animationSpec = TvMotion.control(),
            label = "seek feedback",
        )
        val seekVisible by remember { derivedStateOf { seekAlpha.value > 0f } }
        if (!controls && choices == null && !loading && (showSeek || seekVisible)) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().graphicsLayer { alpha = seekAlpha.value }
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .65f))))
                    .padding(horizontal = PrologueTokens.Space40)
                    .padding(top = 36.dp, bottom = 30.dp),
            ) {
                ObservedPlaybackProgress(player, foreground, seekVersion, seekTarget, seekStart, focused = true, standalone = true)
            }
        }
        if (overlayActive || fadingControls) {
            var controlHeightPx by remember { mutableIntStateOf(0) }
            val controlHeight = with(LocalDensity.current) { controlHeightPx.toDp() }
            BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = controlsAlpha.value }) {
                Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(144.dp).background(PlayerTopShade))
                val shadeHeight = maxOf(tvRow(PrologueTokens.PlayerControls.ShadeHeight), controlHeight + 56.dp)
                    .coerceAtMost(maxHeight)
                val fadeStop = if (shadeHeight.value > 0f) (1f - controlHeight / shadeHeight).coerceIn(.05f, .65f) else .20f
                val bottomShade = remember(fadeStop) {
                    Brush.verticalGradient(0f to Color.Transparent, fadeStop to Color.Black.copy(alpha = .76f),
                        1f to Color.Black.copy(alpha = .91f))
                }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(shadeHeight).background(bottomShade))
                val context = LocalContext.current
                val systemTime by produceState("", context) {
                    while (true) {
                        val now = System.currentTimeMillis()
                        value = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(now))
                        delay(60_000L - now % 60_000L)
                    }
                }
                Text(systemTime, Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 54.dp),
                    color = PrologueTokens.TextSecondary, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1)
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .onSizeChanged { controlHeightPx = it.height }
                        .padding(horizontal = 44.dp, vertical = PrologueTokens.PlayerControls.OverlayInset),
                ) {
                    Column(Modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(title, color = PrologueTokens.TextPrimary, fontSize = PrologueTokens.PlayerControls.TitleSize,
                            lineHeight = PrologueTokens.PlayerControls.TitleLineHeight, fontWeight = FontWeight.Medium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val resource = remember(line?.label, line?.flag, episode?.title, title, canChooseEpisodes, episodeIndex) {
                            playerResourceLabel(line?.label?.ifBlank { line.flag }, episode?.title, title,
                                fallbackEpisode = (episodeIndex + 1).takeIf { canChooseEpisodes && episode != null })
                        }
                        Text(resource, Modifier.heightIn(min = 18.dp), color = PrologueTokens.TextSecondary,
                            fontSize = tvCaptionText(15.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        TrackBadges(player, tracks, lineIndex, episodeIndex)
                    }
                    if (failure != null) {
                        TvFeedback(failure, Modifier.padding(bottom = 10.dp), error = true, maxLines = 2)
                    }
                    ObservedPlaybackProgress(
                        player, foreground, seekVersion, seekTarget.takeIf { showSeek }, seekStart,
                        modifier = controlFocus(Action.Progress)
                            .semantics { contentDescription = "播放进度" }.focusable(canSeek && overlayActive),
                        focused = focusedAction == Action.Progress,
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = PrologueTokens.PlayerControls.TimelineGap),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(PrologueTokens.PlayerControls.GroupGap), verticalAlignment = Alignment.CenterVertically) {
                            SeekButton(controlFocus(Action.Rewind), false, canSeek) { seek(false) }
                            PlayerButton(controlFocus(Action.Toggle), enabled = canToggle, primary = true,
                                onClick = {
                                    if (onLogin != null) onLogin() else if (failure != null || stalled) onSelect(lineIndex, episodeIndex) else togglePlayback()
                                    touch()
                                },
                            ) {
                                when {
                                    loading -> DetailSpinner(16)
                                    onLogin != null -> Text("扫码", fontSize = tvControlText(PrologueTokens.ButtonText))
                                    failure != null || stalled -> Text("重试", fontSize = tvControlText(PrologueTokens.ButtonText))
                                    playbackState == Player.STATE_ENDED -> Text("重播", fontSize = tvControlText(PrologueTokens.ButtonText))
                                    else -> Icon(
                                        painterResource(if (playing) R.drawable.ic_player_pause else R.drawable.ic_action_play),
                                        if (playing) "暂停" else "继续播放", Modifier.size(tvIcon(PrologueTokens.PlayerControls.TransportIcon)),
                                    )
                                }
                            }
                            SeekButton(controlFocus(Action.Forward), true, canSeek) { seek(true) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (canChooseEpisodes) PlayerButton(controlFocus(Action.Episodes), textAction = true,
                                onClick = { openChoices(Choices.Episodes, Action.Episodes) }) { Text("选集", fontSize = tvControlText(18.sp), fontWeight = FontWeight.Medium) }
                            if (canChooseLines) PlayerButton(controlFocus(Action.Lines), textAction = true,
                                onClick = { openChoices(Choices.Lines, Action.Lines) }) { Text("线路", fontSize = tvControlText(18.sp), fontWeight = FontWeight.Medium) }
                            PlayerButton(controlFocus(Action.Settings),
                                onClick = { openChoices(Choices.Settings, Action.Settings) }) {
                                Icon(painterResource(R.drawable.ic_action_settings), "播放设置",
                                    Modifier.size(tvIcon(PrologueTokens.PlayerControls.SettingsIcon)))
                            }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = paused && choices == null && !showSeek,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 40.dp, top = 28.dp),
            enter = fadeIn(TvMotion.control()), exit = fadeOut(TvMotion.control()),
        ) {
            androidx.compose.foundation.Image(
                painterResource(R.drawable.prologue_wordmark_light), "PROLOGUE",
                Modifier.size(120.dp, 32.dp).alpha(.74f),
            )
        }
        if (choices == null && paused) {
            Row(Modifier.align(Alignment.TopEnd).padding(top = if (controls) 84.dp else 28.dp, end = 40.dp)
                .background(Color.Black.copy(alpha = .62f), PrologueTokens.ControlShape)
                .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_pause_status), contentDescription = null,
                    modifier = Modifier.size(16.dp), tint = Color.White)
                Text("已暂停", fontSize = 16.sp, color = Color.White)
            }
        } else if (choices == null && waiting && showLoading) {
            Row(Modifier.align(Alignment.TopEnd).padding(top = if (controls) 84.dp else 28.dp, end = 40.dp)
                .background(Color.Black.copy(alpha = .62f), PrologueTokens.ControlShape)
                .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DetailSpinner(14)
                Text(when {
                    stalled -> "缓冲时间较长"
                    waitReason == VideoWait.Opening -> "正在打开视频"
                    else -> "正在缓冲"
                }, fontSize = PrologueTokens.Body, color = Color.White)
            }
        }
        if (choices != null) {
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = PrologueTokens.Panels.PlaybackDim)))
        }
        val settingsVisible = choices == Choices.Settings
        val analyticsContext = androidx.compose.ui.platform.LocalContext.current
        LaunchedEffect(settingsVisible) {
            if (settingsVisible) dev.prologue.analytics.UsageAnalytics.get(analyticsContext)
                .action(dev.prologue.analytics.UsageAction.PlayerSettings)
        }
        AnimatedVisibility(
            visible = settingsVisible, modifier = Modifier.align(Alignment.CenterEnd),
            enter = fadeIn(TvMotion.arrival(true)) + slideInHorizontally(TvMotion.arrival(true)) { it / 32 },
            exit = fadeOut(TvMotion.arrival(true)),
        ) {
            CompositionLocalProvider(LocalPlayerSettingsInteractive provides settingsVisible) {
                PlayerTrackSettings(player, tracks, preferences, Modifier,
                    playerSetting) { playerSetting = it }
            }
        }
        if (choices == Choices.Lines || choices == Choices.Episodes) {
            val pickingLines = choices == Choices.Lines
            val labels = remember(pickingLines, lines, line) {
                if (pickingLines) lines.map { it.label } else line?.episodes.orEmpty().map { it.title }
            }
            val selected = if (pickingLines) lineIndex else episodeIndex
            val firstFocus = if (pickingLines && lines.getOrNull(selected)?.episodes.isNullOrEmpty()) {
                lines.indexOfFirst { it.episodes.isNotEmpty() }
            } else selected
            var requested by remember(line, pickingLines, selected) { mutableIntStateOf(selected.coerceAtLeast(0) / EpisodesPerPage) }
            val page = EpisodePage(labels.size, requested)
            val start = if (pickingLines) 0 else page.start
            val visible = if (pickingLines) labels else labels.subList(start, page.end)
            val initial = (firstFocus - start).takeIf { it in visible.indices } ?: 0
            var restoreChoice by remember(pickingLines, line, selected) { mutableStateOf(true) }
            val listState = key(start) { rememberLazyListState(initialFirstVisibleItemIndex = initial) }
            PlayerDrawer(if (pickingLines) "选择线路" else "选择剧集",
                Modifier.align(Alignment.CenterEnd), width = PlayerChoicesWidth) {
                if (!pickingLines && page.last > 0) {
                    PlayerOptionRow("上页   ${page.range}   下页", Modifier.onPreviewKeyEvent {
                        if (it.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) false else when (it.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> { requested = if (page.index == 0) page.last else page.index - 1; true }
                            KeyEvent.KEYCODE_DPAD_RIGHT -> { requested = (page.index + 1) % (page.last + 1); true }
                            else -> false
                        }
                    }, detail = "确认回当前集") { requested = selected / EpisodesPerPage }
                }
                LazyColumn(state = listState) {
                    itemsIndexed(visible, key = { local, _ -> start + local }) { local, label ->
                        val index = start + local
                        PlayerOptionRow(
                            label,
                            modifier = Modifier.pageFocus(restoreChoice && index == firstFocus) { restoreChoice = false },
                            current = index == selected, groupShape = groupRowShape(local, visible.size),
                            enabled = !pickingLines || lines[index].episodes.isNotEmpty(),
                        ) {
                            val newLine = if (pickingLines) index else lineIndex
                            val count = lines.getOrNull(newLine)?.episodes?.size ?: 0
                            if (count > 0 && !loading) {
                                val newEpisode = if (pickingLines) episodeIndex.coerceAtMost(count - 1) else index
                                closeChoices()
                                if (newLine != lineIndex || newEpisode != episodeIndex || failure != null) {
                                    onSelect(newLine, newEpisode)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val PlayerTopShade = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = .71f),
    .42f to Color.Black.copy(alpha = .38f),
    1f to Color.Transparent,
)

// The visible circle sits inside the measured TV click and focus region.
private val PlayerSecondaryShape = GenericShape { size, _ ->
    val tokens = PrologueTokens.PlayerControls
    val radius = size.minDimension / 2 * (tokens.SecondaryFocusSize.value / tokens.ActionSize.value)
    addOval(Rect(size.width / 2 - radius, size.height / 2 - radius,
        size.width / 2 + radius, size.height / 2 + radius))
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PlayerButton(
    modifier: Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    textAction: Boolean = false,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val tokens = PrologueTokens.PlayerControls
    val shape = when {
        primary -> CircleShape
        textAction -> PrologueTokens.ControlShape
        else -> PlayerSecondaryShape
    }
    val dimensions = when {
        primary -> Modifier.size(tvRow(tokens.PrimarySize))
        textAction -> Modifier.width(tvRow(tokens.LabelMinWidth)).height(tvRow(tokens.ActionSize))
        else -> Modifier.size(tvRow(tokens.ActionSize))
    }
    Button(
        onClick = onClick,
        modifier = modifier.then(dimensions),
        enabled = enabled,
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1.045f, pressedScale = .99f),
        border = ButtonDefaults.border(
            border = if (primary && enabled) Border(BorderStroke(1.dp, tokens.PrimaryEdge), shape = shape) else Border.None,
            focusedBorder = Border.None,
            pressedBorder = Border.None,
            focusedDisabledBorder = Border.None,
        ),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) tokens.PrimaryFill else Color.Transparent,
            contentColor = PrologueTokens.TextPrimary,
            focusedContainerColor = if (primary) Color.White else Color.White.copy(alpha = .32f),
            focusedContentColor = if (primary) tokens.FocusInk else Color.White,
            pressedContainerColor = mistPressed(false),
            pressedContentColor = tokens.FocusInk,
            disabledContainerColor = if (primary) tokens.PrimaryFill else Color.Transparent,
            disabledContentColor = PrologueTokens.TextMuted,
        ),
        contentPadding = PaddingValues(0.dp),
    ) {
        // TV Button measures its inner row from the minimum content height.
        CenteredButtonContent(content)
    }
}

@Composable
private fun SeekButton(modifier: Modifier, ahead: Boolean, enabled: Boolean, onClick: () -> Unit) {
    PlayerButton(modifier, enabled = enabled, onClick = onClick) {
        Icon(
            painterResource(if (ahead) R.drawable.ic_player_forward_10 else R.drawable.ic_player_rewind_10),
            if (ahead) "快进 10 秒" else "快退 10 秒",
            Modifier.size(PrologueTokens.PlayerControls.SkipIcon),
        )
    }
}

private fun Player.progressDuration(): Long =
    duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L

@Composable
private fun ObservedPlaybackProgress(
    player: Player?,
    foreground: Boolean,
    seekVersion: Int,
    seekTarget: Long?, seekStart: Long,
    modifier: Modifier = Modifier,
    focused: Boolean = false, standalone: Boolean = false,
) {
    var position by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var buffered by remember(player) { mutableLongStateOf(0L) }
    LaunchedEffect(player, foreground, seekVersion) {
        if (!foreground || player == null) return@LaunchedEffect
        while (true) {
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.progressDuration()
            buffered = player.bufferedPosition.coerceAtLeast(position)
            delay(250)
        }
    }
    PlaybackProgress(position, duration, buffered, seekTarget, seekStart, modifier, focused, standalone)
}

@Composable
private fun PlaybackProgress(
    position: Long,
    duration: Long,
    buffered: Long,
    seekTarget: Long?, seekStart: Long,
    modifier: Modifier,
    focused: Boolean, standalone: Boolean,
) {
    val fraction = if (duration > 0) ((seekTarget ?: position).toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (duration > 0) (buffered.toDouble() / duration).toFloat().coerceIn(fraction, 1f) else 0f
    val focusAmount = animateFloatAsState(if (focused) 1f else 0f, TvMotion.focus(focused), label = "timeline focus")
    Column(modifier.fillMaxWidth().padding(horizontal = PrologueTokens.PlayerControls.TimelineInset)) {
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = tvRow(40.dp)), contentAlignment = Alignment.BottomStart) {
            if (seekTarget != null) {
                val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                val bubbleWidth = minOf((if (maxOf(duration, seekTarget, seekStart) >= 3600000) 190.dp else 142.dp) * scale, maxWidth)
                if (!standalone && maxWidth > bubbleWidth + 200.dp) {
                    if (fraction > .5f) PlayerTime(clock(seekStart), PrologueTokens.TextSecondary)
                    else if (duration > 0) PlayerTime(clock(duration), PrologueTokens.TextSecondary, Modifier.align(Alignment.BottomEnd))
                }
                val x = (maxWidth * fraction - bubbleWidth / 2).coerceIn(0.dp, maxWidth - bubbleWidth)
                val delta = (seekTarget / 1000 - seekStart / 1000) * 1000
                Row(Modifier.offset(x = x).width(bubbleWidth)
                    .background(Color(0xFF101318).copy(alpha = .76f), PrologueTokens.PanelShape)
                    .padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    PlayerTime(clock(seekTarget), Color.White)
                    Text((if (delta < 0) "−" else "+") + clock(kotlin.math.abs(delta)),
                        color = Color.White.copy(alpha = .82f), fontSize = tvCaptionText(13.sp), maxLines = 1, softWrap = false)
                }
            } else {
                PlayerTime(clock(position), PrologueTokens.TextPrimary, Modifier.align(Alignment.CenterStart))
                PlayerTime(if (duration > 0) clock(duration) else "—", PrologueTokens.TextSecondary,
                    Modifier.align(Alignment.CenterEnd))
            }
        }
        Canvas(Modifier.fillMaxWidth().height(PrologueTokens.PlayerControls.TimelineHeight)) {
            val from = Offset(0f, center.y)
            val to = Offset(size.width, center.y)
            val thumb = Offset(size.width * fraction, center.y)
            val bufferEnd = Offset(size.width * bufferedFraction, center.y)
            val amount = focusAmount.value
            val stroke = (3f + 1f * amount).dp.toPx()
            val ink = lerp(PrologueTokens.TextPrimary, PrologueTokens.Accent, amount)
            drawLine(Color.White.copy(alpha = .26f + .18f * amount), from, to, stroke, StrokeCap.Round)
            if (bufferedFraction > fraction) drawLine(Color.White.copy(alpha = .52f), from, bufferEnd, stroke, StrokeCap.Round)
            if (fraction > 0f) drawLine(ink, from, thumb, stroke, StrokeCap.Round)
            if (seekTarget != null) drawLine(Color.White.copy(alpha = .7f), Offset(thumb.x, 0f), thumb, 1.dp.toPx())
            if (duration > 0) drawCircle(ink.copy(alpha = .62f + .38f * amount), (3.5f + 3.5f * amount).dp.toPx(), thumb)
        }
        if (standalone && seekTarget != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PlayerTime(clock(seekStart), PrologueTokens.TextSecondary)
            PlayerTime(if (duration > 0) clock(duration) else "—", PrologueTokens.TextSecondary)
        }
    }
}

@Composable
private fun PlayerTime(value: String, color: Color, modifier: Modifier = Modifier) {
    Text(value, modifier, color = color, fontSize = tvControlText(18.sp), fontWeight = FontWeight.Medium,
        style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1)
}

private fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun TrackBadges(player: Player?, tracks: Tracks, line: Int, episode: Int) {
    val decoder = player as? androidx.media3.exoplayer.ExoPlayer
    var labels by remember(decoder, tracks, line, episode) { mutableStateOf(emptyList<String>()) }
    DisposableEffect(decoder, tracks, line, episode) {
        fun refresh() { labels = playbackSpecs(decoder?.videoFormat, decoder?.audioFormat) }
        val listener = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onEvents(player: Player, events: androidx.media3.exoplayer.analytics.AnalyticsListener.Events) {
                if (events.containsAny(
                    androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_VIDEO_INPUT_FORMAT_CHANGED,
                    androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_AUDIO_INPUT_FORMAT_CHANGED,
                    androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_AUDIO_DISABLED,
                    androidx.media3.exoplayer.analytics.AnalyticsListener.EVENT_VIDEO_DISABLED)) refresh()
            }
        }
        refresh()
        decoder?.addAnalyticsListener(listener)
        onDispose { decoder?.removeAnalyticsListener(listener) }
    }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(tvGap(6.dp)), verticalArrangement = Arrangement.spacedBy(tvGap(6.dp))) {
        labels.forEach { label ->
            Box(Modifier.heightIn(min = tvRow(28.dp)).border(1.dp, Color.White.copy(alpha = .42f),
                androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).padding(horizontal = tvGap(6.dp), vertical = 3.dp),
                contentAlignment = Alignment.Center) {
                Text(label, color = Color.White, fontSize = tvCaptionText(13.sp), lineHeight = tvCaptionText(16.sp),
                    fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}
