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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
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
    var seekVersion by remember { mutableIntStateOf(0) }
    var seekHint by remember { mutableStateOf(false) }
    var seekDelta by remember { mutableLongStateOf(0L) }
    var playing by remember(player) { mutableStateOf(player?.playWhenReady == true) }
    var playbackState by remember(player) { mutableIntStateOf(player?.playbackState ?: Player.STATE_IDLE) }
    var tracks by remember(player) { mutableStateOf(player?.currentTracks ?: Tracks.EMPTY) }
    var seekPending by remember(player) { mutableStateOf(false) }
    var lastSeekKeyTime by remember { mutableLongStateOf(0L) }
    val buffering = playbackState == Player.STATE_BUFFERING
    val waitReason = videoWait(loading, buffering, playing, seekPending, failure != null)
    val waiting = waitReason != null
    val paused = player != null && !playing && !loading && failure == null &&
        playbackState == Player.STATE_READY
    var showLoading by remember { mutableStateOf(false) }
    var stalled by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) {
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
        seekHint -> PlayerSubtitleInsets(bottom = 40.dp)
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
                if (state != Player.STATE_BUFFERING) seekPending = false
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
        val target = (activePlayer.currentPosition + delta)
            .coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE)
        seekPending = true
        activePlayer.seekTo(target)
        if (BuildConfig.DEBUG) Log.d("ProloguePlayback", "seek delta=$delta target=$target playing=${activePlayer.playWhenReady}")
        seekDelta = if (ahead) seconds else -seconds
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
    LaunchedEffect(controls, choices, lastInput, failure, playing, buffering, playbackState) {
        if (controls && choices == null && failure == null && playing && !buffering && playbackState != Player.STATE_ENDED) {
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
    LaunchedEffect(seekVersion) {
        if (seekHint) {
            delay(2_000)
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
        val seekAlpha by animateFloatAsState(
            targetValue = if (showSeek && !controls) 1f else 0f,
            animationSpec = TvMotion.control(),
            label = "seek feedback",
        )
        if (!controls && choices == null && !loading && (showSeek || seekAlpha > 0f)) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().alpha(seekAlpha)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .65f))))
                    .padding(horizontal = PrologueTokens.Space40)
                    .padding(top = 36.dp, bottom = 30.dp),
            ) {
                ObservedPlaybackProgress(player, foreground, seekVersion, seekDelta)
            }
        }
        if (overlayActive || fadingControls) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = controlsAlpha.value }) {
                Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(144.dp).background(PlayerTopShade))
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(PrologueTokens.PlayerControls.ShadeHeight).background(PlayerBottomShade))
                val context = LocalContext.current
                val systemTime by produceState("", context) {
                    while (true) {
                        val now = System.currentTimeMillis()
                        value = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(now))
                        delay(60_000L - now % 60_000L)
                    }
                }
                PlayerTime(systemTime, PrologueTokens.TextSecondary,
                    Modifier.align(Alignment.TopEnd).padding(horizontal = PrologueTokens.Space40, vertical = PrologueTokens.Space24))
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .padding(horizontal = PrologueTokens.Space40, vertical = PrologueTokens.PlayerControls.OverlayInset),
                ) {
                    Column(Modifier.padding(bottom = PrologueTokens.Space12),
                        verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space4)) {
                        Text(title, color = PrologueTokens.TextPrimary, fontSize = PrologueTokens.PlayerControls.TitleSize,
                            lineHeight = PrologueTokens.PlayerControls.TitleLineHeight, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val subtitle = episode?.title?.takeIf { it.isNotBlank() } ?: line?.flag
                        if (!subtitle.isNullOrBlank() && subtitle != title) {
                            Text(subtitle, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Metadata,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (failure != null) {
                        TvFeedback(failure, Modifier.padding(bottom = 10.dp), error = true, maxLines = 2)
                    }
                    ObservedPlaybackProgress(
                        player, foreground, seekVersion, seekDelta.takeIf { showSeek },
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
                                    if (failure != null || stalled) onSelect(lineIndex, episodeIndex) else togglePlayback()
                                    touch()
                                },
                            ) {
                                when {
                                    loading -> DetailSpinner(16)
                                    failure != null || stalled -> Text("重试", fontSize = PrologueTokens.ButtonText)
                                    playbackState == Player.STATE_ENDED -> Text("重播", fontSize = PrologueTokens.ButtonText)
                                    else -> Icon(
                                        painterResource(if (playing) R.drawable.ic_player_pause else R.drawable.ic_action_play),
                                        if (playing) "暂停" else "继续播放", Modifier.size(PrologueTokens.PlayerControls.TransportIcon),
                                    )
                                }
                            }
                            SeekButton(controlFocus(Action.Forward), true, canSeek) { seek(true) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(PrologueTokens.PlayerControls.GroupGap), verticalAlignment = Alignment.CenterVertically) {
                            if (canChooseEpisodes) PlayerButton(controlFocus(Action.Episodes), textAction = true,
                                onClick = { openChoices(Choices.Episodes, Action.Episodes) }) { Text("选集") }
                            if (canChooseLines) PlayerButton(controlFocus(Action.Lines), textAction = true,
                                onClick = { openChoices(Choices.Lines, Action.Lines) }) { Text("线路") }
                            Box(Modifier.width(PrologueTokens.PlayerControls.SettingsSlot)
                                .height(PrologueTokens.PlayerControls.ActionSize)) {
                                if (focusedAction == Action.Settings) {
                                    Text("播放设置",
                                        Modifier.align(Alignment.CenterStart).clearAndSetSemantics { },
                                        color = PrologueTokens.TextPrimary, fontSize = PrologueTokens.Caption)
                                }
                                PlayerButton(controlFocus(Action.Settings).align(Alignment.CenterEnd),
                                    onClick = { openChoices(Choices.Settings, Action.Settings) }) {
                                    Icon(painterResource(R.drawable.ic_action_settings), "播放设置",
                                        Modifier.size(PrologueTokens.PlayerControls.SettingsIcon))
                                }
                            }
                        }
                    }
                }
            }
        }
        if (choices == null && (paused || waiting && showLoading)) {
            Row(Modifier.align(Alignment.TopEnd).padding(top = if (controls) 84.dp else 28.dp, end = 40.dp)
                .background(Color.Black.copy(alpha = .62f), PrologueTokens.ControlShape)
                .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (paused) {
                    Icon(painterResource(R.drawable.ic_player_pause), contentDescription = null,
                        modifier = Modifier.size(14.dp), tint = Color.White)
                } else {
                    DetailSpinner(13)
                }
                Text(when {
                    paused -> "已暂停"
                    stalled -> "缓冲时间较长"
                    waitReason == VideoWait.Opening -> "正在打开视频"
                    waitReason == VideoWait.Seeking -> "正在定位"
                    else -> "正在缓冲"
                }, fontSize = PrologueTokens.Body, color = Color.White)
            }
        }
        if (choices != null) {
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .18f)))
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
            val labels = if (pickingLines) lines.map { it.label } else line?.episodes.orEmpty().map { it.title }
            val selected = if (pickingLines) lineIndex else episodeIndex
            val firstFocus = if (pickingLines && lines.getOrNull(selected)?.episodes.isNullOrEmpty()) {
                lines.indexOfFirst { it.episodes.isNotEmpty() }
            } else selected
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = firstFocus.coerceAtLeast(0))
            PlayerDrawer(if (pickingLines) "选择线路" else "选择剧集",
                Modifier.align(Alignment.CenterEnd), width = PlayerChoicesWidth) {
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    itemsIndexed(labels) { index, label ->
                        PlayerOptionRow(
                            label,
                            modifier = Modifier.pageFocus(index == firstFocus),
                            current = index == selected,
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

private val PlayerBottomShade = Brush.verticalGradient(
    0f to Color.Transparent,
    .24f to Color.Black.copy(alpha = .16f),
    .53f to Color.Black.copy(alpha = .67f),
    .78f to Color.Black.copy(alpha = .80f),
    1f to Color.Black.copy(alpha = .91f),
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
        primary -> Modifier.size(tokens.PrimarySize)
        textAction -> Modifier.widthIn(min = tokens.LabelMinWidth).height(tokens.ActionSize)
        else -> Modifier.size(tokens.ActionSize)
    }
    Button(
        onClick = onClick,
        modifier = modifier.then(dimensions),
        enabled = enabled,
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ButtonDefaults.border(
            border = if (primary && enabled) Border(BorderStroke(1.dp, tokens.PrimaryEdge), shape = shape) else Border.None,
            focusedBorder = Border.None,
            pressedBorder = Border.None,
        ),
        colors = ButtonDefaults.colors(
            containerColor = if (primary) tokens.PrimaryFill else Color.Transparent,
            contentColor = PrologueTokens.TextPrimary,
            focusedContainerColor = PrologueTokens.ButtonFocus,
            focusedContentColor = tokens.FocusInk,
            pressedContainerColor = mistPressed(false),
            pressedContentColor = tokens.FocusInk,
            disabledContainerColor = if (primary) tokens.PrimaryFill else Color.Transparent,
            disabledContentColor = PrologueTokens.TextMuted,
        ),
        contentPadding = PaddingValues(horizontal = if (textAction) PrologueTokens.Space8 else 0.dp),
    ) {
        // TV Button measures its inner row from the minimum content height.
        Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically, content = content)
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
    seekDelta: Long?,
    modifier: Modifier = Modifier,
    focused: Boolean = false,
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
    PlaybackProgress(position, duration, buffered, seekDelta, modifier, focused)
}

@Composable
private fun PlaybackProgress(
    position: Long,
    duration: Long,
    buffered: Long,
    seekDelta: Long?,
    modifier: Modifier,
    focused: Boolean,
) {
    val fraction = if (duration > 0) (position.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
    val bufferedFraction = if (duration > 0) (buffered.toDouble() / duration).toFloat().coerceIn(fraction, 1f) else 0f
    val focusAmount = animateFloatAsState(if (focused) 1f else 0f, TvMotion.focus(focused), label = "timeline focus")
    Column(modifier.fillMaxWidth().padding(horizontal = PrologueTokens.PlayerControls.TimelineInset)) {
        Box(Modifier.fillMaxWidth()) {
            PlayerTime(clock(position), PrologueTokens.TextPrimary, Modifier.align(Alignment.CenterStart))
            val hint = when {
                seekDelta != null -> if (seekDelta > 0) "+${seekDelta}s" else "−${-seekDelta}s"
                focused -> "按左右键快退或快进"
                else -> null
            }
            if (hint != null) {
                Text(hint, Modifier.align(Alignment.Center), color = PrologueTokens.Accent,
                    fontSize = PrologueTokens.Caption)
            }
            PlayerTime(if (duration > 0) clock(duration) else "—", PrologueTokens.TextSecondary,
                Modifier.align(Alignment.CenterEnd))
        }
        Canvas(Modifier.fillMaxWidth().height(PrologueTokens.PlayerControls.TimelineHeight)) {
            val from = Offset(0f, center.y)
            val to = Offset(size.width, center.y)
            val thumb = Offset(size.width * fraction, center.y)
            val bufferEnd = Offset(size.width * bufferedFraction, center.y)
            val amount = focusAmount.value
            val stroke = (2f + 1f * amount).dp.toPx()
            val ink = lerp(PrologueTokens.TextPrimary, PrologueTokens.Accent, amount)
            drawLine(Color.White.copy(alpha = .26f + .18f * amount), from, to, stroke, StrokeCap.Round)
            if (bufferedFraction > fraction) drawLine(Color.White.copy(alpha = .52f), from, bufferEnd, stroke, StrokeCap.Round)
            if (fraction > 0f) drawLine(ink, from, thumb, stroke, StrokeCap.Round)
            if (duration > 0) drawCircle(ink, (2.5f + 1.75f * amount).dp.toPx(), thumb)
        }
    }
}

@Composable
private fun PlayerTime(value: String, color: Color, modifier: Modifier = Modifier) {
    Text(value, modifier, color = color, fontSize = PrologueTokens.Metadata,
        style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1)
}

private fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
}
