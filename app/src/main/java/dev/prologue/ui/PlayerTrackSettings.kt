package dev.prologue.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import dev.prologue.R
import dev.prologue.playback.SubtitleStyle
import dev.prologue.navigation.pageFocus
import dev.prologue.playback.PlaybackPreferences
import java.util.Locale

private enum class TrackSection(val title: String, val type: Int) {
    Subtitles("字幕", C.TRACK_TYPE_TEXT),
    Audio("音轨", C.TRACK_TYPE_AUDIO),
}

internal val PlayerSettingsWidth = 350.dp
internal val PlayerChoicesWidth = 300.dp

private data class PlayerTrack(
    val key: String,
    val group: Tracks.Group,
    val index: Int,
    val label: String,
    val detail: String?,
) {
    val selected: Boolean get() = group.isTrackSelected(index)
}

@Composable
internal fun PlayerDrawer(
    title: String,
    modifier: Modifier,
    width: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.width(tvRow(width)).fillMaxHeight().contentArrival(title, horizontal = 10.dp, vertical = 0.dp)
            .panelSurface(drawer = true)
            .padding(horizontal = tvGap(PrologueTokens.Panels.DrawerInset)).padding(top = PrologueTokens.Space32, bottom = PrologueTokens.Space16)
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space16),
    ) {
        Text(title, Modifier.semantics { heading() }, color = PrologueTokens.TextPrimary,
            fontSize = PrologueTokens.PageTitle, fontWeight = FontWeight.SemiBold)
        content()
    }
}

internal val LocalPlayerSettingsInteractive = staticCompositionLocalOf { true }

private object PanelStyle {
    val Focus = PrologueTokens.Settings.FocusFill
    val FocusEdge = Color.White.copy(alpha = .19f)
    val RowShape = RoundedCornerShape(6.dp)
    val RowHeight = 42.dp
    val TrackHeight = 50.dp
    val Divider = Color.White.copy(alpha = .14f)
}

internal enum class PlayerSetting(val title: String, val optionLabels: List<String> = emptyList()) {
    Size("字幕字号", listOf("小", "标准", "大")),
    Color("字幕颜色", listOf("白", "柔黄", "浅蓝")),
    Background("字幕背景", listOf("关闭", "开启")),
    Position("字幕位置", listOf("底部", "稍高", "较高", "保留字幕原位置")),
    Offset("字幕延迟");

    fun index(style: SubtitleStyle): Int = when (this) {
        Size -> style.size
        Color -> style.color
        Background -> if (style.background) 1 else 0
        Position -> style.position
        Offset -> error("Delay has a numeric value")
    }

    fun update(style: SubtitleStyle, index: Int): SubtitleStyle = when (this) {
        Size -> style.copy(size = index)
        Color -> style.copy(color = index)
        Background -> style.copy(background = index == 1)
        Position -> style.copy(position = index)
        Offset -> error("Delay uses incremental adjustments")
    }

    fun value(style: SubtitleStyle): String =
        if (this == Offset) delayLabel(style.offsetMs) else optionLabels[index(style)]
}

private fun delayLabel(value: Int): String = "${if (value > 0) "+" else ""}$value ms"

@OptIn(ExperimentalComposeUiApi::class)
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlayerTrackSettings(
    player: Player?,
    tracks: Tracks,
    preferences: PlaybackPreferences,
    modifier: Modifier,
    setting: PlayerSetting?,
    selectSetting: (PlayerSetting?) -> Unit,
) {
    var section by remember { mutableStateOf(TrackSection.Subtitles) }
    val tabs = remember { TrackSection.entries.associateWith { FocusRequester() } }
    val bodyFocus = remember { FocusRequester() }
    val subtitleList = rememberLazyListState()
    val audioList = rememberLazyListState()
    var returnTo by remember { mutableStateOf<PlayerSetting?>(null) }
    var initialTabFocus by remember { mutableStateOf(true) }
    val type = section.type
    val subtitles = section == TrackSection.Subtitles
    val options = remember(tracks, type) {
        buildList {
            tracks.groups.filter { it.type == type }.forEachIndexed { groupIndex, group ->
                for (index in 0 until group.length) {
                    if (!group.isTrackSupported(index)) continue
                    val format = group.getTrackFormat(index)
                    val language = format.language?.let { tag ->
                        Locale.forLanguageTag(tag.replace('_', '-')).getDisplayLanguage(Locale.SIMPLIFIED_CHINESE)
                    }?.takeIf { it.isNotBlank() }
                    val label = format.label?.trim()?.takeIf { it.any(Char::isLetterOrDigit) }
                        ?: language ?: "轨道 ${size + 1}"
                    val detail = listOfNotNull(
                        language?.takeUnless { it.equals(label, ignoreCase = true) },
                        if (subtitles && dev.prologue.playback.bilingualLabel(label)) "双语" else null,
                        format.channelCount.takeIf { !subtitles && it > 0 }?.let { "${it} 声道" },
                    ).joinToString(" · ").ifEmpty { null }
                    add(PlayerTrack("$groupIndex:${group.mediaTrackGroup.id}:$index", group, index, label, detail))
                }
            }
        }
    }
    val selected = if (subtitles && preferences.textDisabled) -1 else options.indexOfFirst { it.selected }
    fun choose(option: PlayerTrack?) {
        val current = player ?: return
        val language = option?.group?.getTrackFormat(option.index)?.language
        val parameters = current.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            .setTrackTypeDisabled(type, subtitles && option == null)
        option?.let { parameters.setOverrideForType(TrackSelectionOverride(it.group.mediaTrackGroup, it.index)) }
        if (subtitles) {
            preferences.rememberText(option == null, language)
            parameters.setPreferredTextLanguage(language)
        } else {
            preferences.rememberAudio(language)
            parameters.setPreferredAudioLanguage(language)
        }
        current.trackSelectionParameters = parameters.build()
    }

    Column(
        modifier.width(tvRow(PlayerSettingsWidth)).fillMaxHeight()
            .panelSurface(drawer = true)
            .padding(horizontal = tvGap(PrologueTokens.Panels.DrawerInset))
            .padding(top = PrologueTokens.Space24, bottom = PrologueTokens.Space16)
            .focusGroup(),
    ) {
        Text("播放设置", Modifier.semantics { heading() }, color = PrologueTokens.TextPrimary,
            fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(PrologueTokens.Space12))
        if (setting != null) {
            SubtitleValuePicker(setting, preferences.style, player, preferences) { style ->
                preferences.updateStyle(style)
                selectSetting(null)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space8)) {
                TrackSection.entries.forEach { tab ->
                    val active = tab == section
                    PanelTab(tab.title, active,
                        Modifier.weight(1f)
                            .pageFocus(initialTabFocus && active, tabs.getValue(tab)) { initialTabFocus = false }
                            .focusProperties {
                                left = if (tab == TrackSection.Audio) tabs.getValue(TrackSection.Subtitles) else FocusRequester.Cancel
                                right = if (tab == TrackSection.Subtitles) tabs.getValue(TrackSection.Audio) else FocusRequester.Cancel
                                up = FocusRequester.Cancel
                                down = if (!active || !subtitles && options.isEmpty()) FocusRequester.Cancel else bodyFocus
                            }) { section = tab }
                }
            }
            PanelDivider()
            Spacer(Modifier.height(PrologueTokens.Space12))
            key(section) {
                val sectionTab = tabs.getValue(section)
                LazyColumn(
                    state = if (subtitles) subtitleList else audioList,
                    modifier = Modifier.fillMaxWidth().weight(1f).focusRequester(bodyFocus).focusGroup(),
                    contentPadding = PaddingValues(bottom = PrologueTokens.Space8),
                ) {
                    item("tracks-heading") { PanelHeading(if (subtitles) "字幕轨道" else "可用音轨") }
                    if (subtitles) {
                        item("off") {
                            PanelRow("关闭字幕", groupShape = groupRowShape(true, options.isEmpty()), current = selected == -1, enabled = player != null,
                                modifier = Modifier.focusProperties { up = sectionTab }) { choose(null) }
                        }
                    }
                    if (options.isEmpty()) {
                        item("empty") {
                            Text(if (subtitles) "未检测到字幕轨道，画面内的硬字幕无法调整" else "此视频暂无可选音轨",
                                Modifier.padding(horizontal = PrologueTokens.Space12, vertical = PrologueTokens.Space12),
                                fontSize = PrologueTokens.Body, color = PrologueTokens.TextSecondary)
                        }
                    }
                    itemsIndexed(options, key = { _, option -> option.key }) { index, option ->
                        PanelRow(option.label, groupShape = groupRowShape(!subtitles && index == 0, index == options.lastIndex), current = index == selected, detail = option.detail,
                            enabled = player != null,
                            modifier = if (!subtitles && index == 0) Modifier.focusProperties { up = sectionTab }
                                else Modifier) { choose(option) }
                    }
                    if (subtitles) {
                        item("style-heading") {
                            Spacer(Modifier.height(PrologueTokens.Space12))
                            PanelDivider()
                            Spacer(Modifier.height(PrologueTokens.Space12))
                            Text("中英同轨时，可尝试其他中文轨。关闭字幕后仍显示的文字可能已嵌入画面。",
                                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                fontSize = tvCaptionText(PrologueTokens.Caption), color = PrologueTokens.TextSecondary)
                            PanelHeading("字幕样式")
                        }
                        PlayerSetting.entries.forEach { item ->
                            item(item.name) {
                                PanelRow(item.title, groupShape = groupRowShape(item.ordinal, PlayerSetting.entries.size), value = item.value(preferences.style),
                                    modifier = Modifier.pageFocus(returnTo == item) { returnTo = null }) {
                                    returnTo = item
                                    selectSetting(item)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(PanelStyle.Divider))
}

@Composable
private fun PanelHeading(label: String) {
    Text(label, Modifier.fillMaxWidth().padding(horizontal = PrologueTokens.Space12, vertical = PrologueTokens.Space4)
        .semantics { heading() }, color = PrologueTokens.TextSecondary, fontSize = tvCaptionText(PrologueTokens.Caption),
        lineHeight = 17.sp, fontWeight = FontWeight.Medium)
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun PanelSurface(
    modifier: Modifier, height: Dp, enabled: Boolean = true, current: Boolean? = null,
    groupShape: Shape? = null, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit,
) {
    val interactive = LocalPlayerSettingsInteractive.current
    Surface(
        onClick = onClick, enabled = enabled && interactive,
        modifier = Modifier.focusProperties { if (!interactive) canFocus = false }.then(modifier)
            .height(tvRow(height)).then(if (current == null) Modifier else Modifier.semantics { selected = current }),
        shape = ClickableSurfaceDefaults.shape(groupShape ?: PanelStyle.RowShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, focusedContainerColor = PanelStyle.Focus,
            pressedContainerColor = PrologueTokens.Settings.PressedFill,
            contentColor = PrologueTokens.TextPrimary, focusedContentColor = PrologueTokens.TextPrimary,
            disabledContainerColor = Color.Transparent, disabledContentColor = PrologueTokens.TextMuted,
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = if (groupShape != null) Border.None else Border(BorderStroke(1.dp, PanelStyle.FocusEdge), shape = PanelStyle.RowShape),
        ),
    ) {
        Box(Modifier.fillMaxSize(), content = content)
    }
}

@Composable
private fun PanelTab(label: String, current: Boolean, modifier: Modifier, onClick: () -> Unit) {
    PanelSurface(modifier, 40.dp, current = current, onClick = onClick) {
        Text(label, Modifier.align(Alignment.Center), color = if (current) PrologueTokens.TextPrimary else PrologueTokens.TextSecondary,
            fontSize = tvControlText(PrologueTokens.ButtonText), fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium)
        if (current) Box(Modifier.align(Alignment.BottomCenter).width(28.dp).height(2.dp)
            .background(PrologueTokens.Accent))
    }
}

@Composable
private fun PanelRow(
    label: String, modifier: Modifier = Modifier, current: Boolean? = null, detail: String? = null,
    value: String? = null, enabled: Boolean = true, groupShape: Shape, onClick: () -> Unit,
) {
    PanelSurface(modifier.fillMaxWidth(), if (detail == null) PanelStyle.RowHeight else PanelStyle.TrackHeight,
        enabled, current, groupShape, onClick) {
        Row(Modifier.fillMaxSize().padding(horizontal = PrologueTokens.Space12),
            horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(label, fontSize = tvControlText(PrologueTokens.ButtonText), lineHeight = 19.sp,
                    fontWeight = if (current == true) FontWeight.Medium else FontWeight.Normal,
                    maxLines = if (detail == null && current != null) 2 else 1, overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, color = PrologueTokens.TextSecondary,
                    fontSize = tvCaptionText(PrologueTokens.Caption), lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            when {
                value != null -> {
                    Text(value, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Body,
                        style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1)
                    Icon(painterResource(R.drawable.ic_panel_chevron), null,
                        Modifier.size(12.dp), tint = PrologueTokens.TextMuted)
                }
                current != null -> Box(Modifier.size(16.dp)) {
                    if (current) Icon(painterResource(R.drawable.ic_panel_check), "已选中",
                        Modifier.fillMaxSize(), tint = PrologueTokens.Accent)
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SubtitleValuePicker(
    setting: PlayerSetting, style: SubtitleStyle, player: Player?, preferences: PlaybackPreferences,
    apply: (SubtitleStyle) -> Unit,
) {
    Column(Modifier.fillMaxWidth().contentArrival(setting, horizontal = 6.dp, vertical = 0.dp)) {
        PanelDivider()
        Spacer(Modifier.height(PrologueTokens.Space12))
        Text(setting.title, Modifier.padding(horizontal = PrologueTokens.Space12, vertical = PrologueTokens.Space8)
            .semantics { heading() }, color = PrologueTokens.TextPrimary, fontSize = 18.sp,
            lineHeight = 24.sp, fontWeight = FontWeight.Medium)
        if (setting == PlayerSetting.Offset) {
            Text(delayLabel(style.offsetMs), Modifier.padding(horizontal = PrologueTokens.Space12, vertical = PrologueTokens.Space8),
                color = PrologueTokens.TextPrimary, fontSize = 24.sp, style = TextStyle(fontFeatureSettings = "tnum"))
            listOf("提前 0.25 秒" to style.offsetMs - 250, "延后 0.25 秒" to style.offsetMs + 250, "重置" to 0)
                .forEachIndexed { index, (label, value) ->
                    PanelRow(label, Modifier.pageFocus(index == 0)
                        .focusProperties { if (index == 0) up = FocusRequester.Cancel }, groupShape = groupRowShape(index, 3)) {
                        val offset = value.coerceIn(-10_000, 10_000)
                        if (offset != style.offsetMs) {
                            preferences.updateStyle(style.copy(offsetMs = offset))
                            player?.takeIf { it.isCurrentMediaItemSeekable }?.let { it.seekTo(it.currentPosition) }
                        }
                    }
                }
        } else {
            val selected = setting.index(style)
            setting.optionLabels.forEachIndexed { index, label ->
                PanelRow(label, Modifier.pageFocus(index == selected), groupShape = groupRowShape(index, setting.optionLabels.size), current = index == selected) {
                    apply(setting.update(style, index))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayerOptionRow(
    label: String,
    modifier: Modifier = Modifier,
    current: Boolean? = null,
    detail: String? = null,
    value: String? = null,
    enabled: Boolean = true,
    groupShape: Shape? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    MistButton(
        onClick,
        modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.then(if (current == null) Modifier else Modifier.semantics { selected = current }),
        enabled = enabled,
        shape = groupShape ?: PrologueTokens.ControlShape,
        softFocus = groupShape != null,
        padding = PaddingValues(horizontal = 12.dp),
        height = if (detail != null) 52.dp else 42.dp,
        containerColor = if (current == true) PrologueTokens.Accent.copy(alpha = .13f) else Color.Transparent,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(label, modifier = if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier,
                fontSize = tvControlText(PrologueTokens.ButtonText), maxLines = 1, softWrap = false, overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis)
            if (detail != null) {
                val ink = LocalContentColor.current
                Text(detail, color = ink.copy(alpha = .78f), fontSize = tvCaptionText(PrologueTokens.Caption),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (current == true || value != null) {
            Spacer(Modifier.width(10.dp))
            if (value != null) Text(value, fontSize = PrologueTokens.Metadata, fontWeight = FontWeight.Medium)
            else Icon(painterResource(R.drawable.ic_panel_check), "已选中", Modifier.size(PrologueTokens.AuxiliaryIcon))
        }
    }
}

