package dev.prologue.ui

import androidx.tv.material3.Icon
import androidx.compose.ui.res.painterResource
import dev.prologue.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import dev.prologue.navigation.pageFocus

internal enum class SettingsSection(val title: String, @androidx.annotation.DrawableRes val icon: Int) {
    Sources("影视源", R.drawable.ic_settings_sources),
    Common("首页与 TMDB", R.drawable.ic_settings_common),
    Playback("播放与字幕", R.drawable.ic_settings_playback),
    Accounts("网盘账号", R.drawable.ic_settings_accounts),
    Data("缓存与记录", R.drawable.ic_settings_data),
    Advanced("扩展配置", R.drawable.ic_settings_advanced),
    About("关于 PROLOGUE", R.drawable.ic_settings_about),
}

private val LocalSettingsPage = staticCompositionLocalOf { false }
private val LocalSettingsSidebar = staticCompositionLocalOf<FocusRequester?> { null }
private val settings = PrologueTokens.Settings

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SettingsScreen(
    section: SettingsSection,
    select: (SettingsSection) -> Unit,
    sectionsFocus: FocusRequester,
    settingsTabFocus: FocusRequester,
    sourceContentFocus: FocusRequester? = null,
    content: @Composable ColumnScope.(SettingsSection) -> Unit,
) {
    val contentFocus = remember { FocusRequester() }
    Row(
        Modifier.fillMaxSize().background(PrologueTokens.Background).padding(horizontal = PrologueTokens.Space40, vertical = PrologueTokens.Space12),
        horizontalArrangement = Arrangement.spacedBy(settings.ColumnGap),
    ) {
        Column(Modifier.width(settings.CategoryWidth).focusGroup(),
            verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space4)) {
            SettingsSection.entries.forEach { item ->
                val returnFocus = if (item == section) Modifier.focusRequester(sectionsFocus) else Modifier
                SettingsCategory(item, selected = item == section,
                    modifier = returnFocus.onFocusChanged {
                        if (it.isFocused && item != section) select(item)
                    }.focusProperties {
                        if (item == SettingsSection.entries.first()) up = settingsTabFocus
                        right = when (section) {
                            SettingsSection.Sources -> sourceContentFocus ?: contentFocus
                            else -> contentFocus
                        }
                    }) { select(item) }
            }
        }
        key(section) {
            Column(Modifier.weight(1f).fillMaxHeight().focusRequester(contentFocus)
                .focusProperties { left = sectionsFocus }.focusGroup().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space4)) {
                Text(section.title, fontSize = PrologueTokens.PageTitle, color = PrologueTokens.TextPrimary,
                    lineHeight = settings.TitleLineHeight, fontWeight = FontWeight.SemiBold)
                CompositionLocalProvider(LocalSettingsPage provides true, LocalSettingsSidebar provides sectionsFocus) {
                    content(section)
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun SettingsAction(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
    checked: Boolean? = null,
    destination: Boolean = false,
    destructive: Boolean = false,
    returnLeftToCategory: Boolean = true,
    onClick: () -> Unit,
) {
    val rowModifier = modifier.fillMaxWidth().semantics {
        if (checked != null) {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        } else if (selected) this.selected = true
    }
    if (LocalSettingsPage.current) {
        val sidebar = LocalSettingsSidebar.current
        val direction = if (sidebar != null && returnLeftToCategory) Modifier.focusProperties { left = sidebar } else Modifier
        SettingsRowSurface(direction.then(rowModifier), enabled, selected, destructive, onClick = onClick) {
            Text(title, Modifier.weight(1f), fontSize = PrologueTokens.ButtonText,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (checked != null) {
                Text(if (checked) "开启" else "关闭", fontSize = PrologueTokens.Metadata)
                SettingsSwitchIndicator(checked, enabled)
            } else {
                if (!detail.isNullOrBlank()) Text(detail, color = if (enabled) PrologueTokens.TextSecondary else PrologueTokens.TextMuted,
                    fontSize = PrologueTokens.Body, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = settings.ValueMaxWidth))
                if (selected || destination) Icon(
                    painterResource(if (selected) R.drawable.ic_panel_check else R.drawable.ic_panel_chevron),
                    if (selected) "已选中" else null, Modifier.size(PrologueTokens.AuxiliaryIcon),
                    tint = if (selected) PrologueTokens.Accent else PrologueTokens.TextSecondary,
                )
            }
        }
        return
    }
    MistButton(onClick, rowModifier, enabled = enabled,
        role = if (selected) MistRole.Primary else MistRole.Secondary, shape = PrologueTokens.ControlShape) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = PrologueTokens.Body,
                fontWeight = FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selected) Icon(painterResource(R.drawable.ic_panel_check), "已选中", Modifier.size(PrologueTokens.AuxiliaryIcon))
            val value = if (checked != null) if (checked) "开启" else "关闭" else detail
            if (value != null) Text(value, fontSize = PrologueTokens.Caption, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 210.dp))
        }
    }
}

@Composable
private fun SettingsCategory(section: SettingsSection, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    SettingsRowSurface(modifier.fillMaxWidth().semantics { this.selected = selected },
        selected = selected, quiet = true, onClick = onClick) {
        Box(Modifier.size(width = settings.SelectionWidth, height = settings.CategoryIcon)
            .background(if (selected) PrologueTokens.Accent else Color.Transparent, CircleShape))
        Icon(painterResource(section.icon), null, Modifier.size(settings.CategoryIcon),
            tint = if (selected) PrologueTokens.Accent else PrologueTokens.TextSecondary)
        Text(section.title, fontSize = PrologueTokens.ButtonText, maxLines = 1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SettingsRowSurface(
    modifier: Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    destructive: Boolean = false,
    quiet: Boolean = false,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val ink = if (destructive) PrologueTokens.Error else PrologueTokens.TextPrimary
    Button(
        onClick = onClick, modifier = modifier.height(PrologueTokens.ControlHeight), enabled = enabled,
        contentPadding = PaddingValues(horizontal = PrologueTokens.Space12),
        shape = ButtonDefaults.shape(PrologueTokens.ControlShape),
        scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ButtonDefaults.border(
            focusedBorder = Border(BorderStroke(settings.FocusStroke, settings.FocusEdge), shape = PrologueTokens.ControlShape),
        ),
        colors = ButtonDefaults.colors(
            containerColor = when {
                selected -> PrologueTokens.SurfaceElevated
                quiet -> Color.Transparent
                else -> PrologueTokens.Surface
            },
            contentColor = ink, focusedContainerColor = settings.FocusFill, focusedContentColor = ink,
            pressedContainerColor = settings.PressedFill, pressedContentColor = ink,
            disabledContainerColor = Color.Transparent, disabledContentColor = PrologueTokens.TextMuted,
        ),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12),
            verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

// The row owns the switch action and semantics, so the indicator adds no second focus stop.
@Composable
private fun SettingsSwitchIndicator(checked: Boolean, enabled: Boolean) {
    Switch(
        checked = checked,
        onCheckedChange = null,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = PrologueTokens.OnAccent,
            checkedTrackColor = PrologueTokens.Accent,
            uncheckedThumbColor = PrologueTokens.TextMuted,
            uncheckedTrackColor = PrologueTokens.SurfaceElevated,
            uncheckedBorderColor = PrologueTokens.TextMuted,
        ),
    )
}

@Composable
internal fun SettingsNote(text: String) {
    Text(text, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Body,
        lineHeight = if (LocalSettingsPage.current) settings.NoteLineHeight else androidx.compose.ui.unit.TextUnit.Unspecified,
        modifier = Modifier.padding(bottom = if (LocalSettingsPage.current) PrologueTokens.Space4 else 5.dp))
}

@Composable
internal fun SettingsSitePicker(
    title: String, sites: List<dev.prologue.model.Site>, selected: dev.prologue.model.Site?,
    close: () -> Unit, choose: (dev.prologue.model.Site) -> Unit,
) {
    SettingsPicker(title, sites.map { it.name }, sites.indexOf(selected), close) { choose(sites[it]) }
}

@Composable
internal fun SettingsPicker(
    title: String, options: List<String>, selected: Int, close: () -> Unit,
    focusedIndex: Int = selected, choose: (Int) -> Unit,
) {
    val initial = focusedIndex.coerceAtLeast(0)
    SettingsPanel(title, close) {
        CompositionLocalProvider(LocalSettingsPage provides true) {
            androidx.compose.foundation.lazy.LazyColumn(
                state = remember(options, initial) { androidx.compose.foundation.lazy.LazyListState(initial) },
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                items(options.size) { index ->
                    SettingsAction(options[index], Modifier.pageFocus(index == initial), selected = index == selected) {
                        close()
                        choose(index)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsConfirmation(title: String, message: String, action: String, close: () -> Unit, confirm: () -> Unit) {
    SettingsPanel(title, close) {
        SettingsNote(message)
        Row(horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12)) {
            SettingsAction("取消", Modifier.weight(1f).pageFocus(true), onClick = close)
            SettingsAction(action, Modifier.weight(1f)) {
                close()
                confirm()
            }
        }
    }
}

@Composable
internal fun SettingsPanel(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = close) {
        Column(Modifier.width(400.dp).heightIn(max = 390.dp).clip(PrologueTokens.PanelShape)
            .contentArrival(title)
            .background(PrologueTokens.Surface, PrologueTokens.PanelShape).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontSize = PrologueTokens.SectionTitle, color = Color.White)
            content()
        }
    }
}

@Composable
internal fun SettingsGroup(title: String) {
    Text(title, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Metadata,
        fontWeight = FontWeight.SemiBold, lineHeight = settings.NoteLineHeight,
        modifier = Modifier.padding(top = PrologueTokens.Space16, bottom = PrologueTokens.Space4))
}

@Composable
internal fun SourceSettingsHome(
    station: String?, connection: String?, busy: Boolean, canChange: Boolean,
    addedCount: Int, automatic: Boolean, progress: String?,
    cancel: (() -> Unit)?, failed: Pair<String, () -> Unit>?,
    changeFocus: FocusRequester, addFocus: FocusRequester, manageFocus: FocusRequester,
    change: () -> Unit, retry: () -> Unit, add: () -> Unit, manage: () -> Unit, toggle: () -> Unit,
) {
    val sidebar = LocalSettingsSidebar.current
    SettingsGroup("当前影视源")
    Row(
        Modifier.fillMaxWidth().background(PrologueTokens.Surface, PrologueTokens.PanelShape)
            .padding(PrologueTokens.Space16),
        horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space4)) {
            Text(station ?: "尚未选择影视源", color = PrologueTokens.TextPrimary, fontSize = PrologueTokens.SectionTitle,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (connection != null) Text(connection, fontSize = PrologueTokens.Metadata, color = when (connection) {
                "正常" -> PrologueTokens.Success
                "暂不可用" -> PrologueTokens.Error
                else -> PrologueTokens.TextSecondary
            })
        }
        if (progress == null && (station != null || canChange)) Row(horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12)) {
            MistButton(change, Modifier.focusRequester(changeFocus).focusProperties {
                if (sidebar != null) left = sidebar
            }, enabled = canChange && !busy,
                role = MistRole.Primary) { Text("更换影视源") }
            if (connection == "暂不可用") {
                MistButton(retry, enabled = !busy, role = MistRole.Secondary) { Text("重试") }
            }
        }
    }
    SettingsGroup("管理影视源")
    if (progress != null) {
        val cancelFocus = remember { FocusRequester() }
        LaunchedEffect(cancel != null) {
            if (cancel != null) cancelFocus.requestFocus()
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(PrologueTokens.Surface, PrologueTokens.PanelShape)
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12)) {
            DetailSpinner(18)
            Text("$progress…", Modifier.weight(1f), color = PrologueTokens.TextPrimary)
            if (cancel != null) MistButton(cancel, Modifier.focusRequester(cancelFocus),
                role = MistRole.Secondary) { Text("取消") }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12)) {
            SettingsAction("添加影视源", Modifier.weight(1f).focusRequester(addFocus), enabled = !busy, destination = true, onClick = add)
            SettingsAction("已添加的影视源", Modifier.weight(1f).focusRequester(manageFocus),
                detail = "${addedCount} 个", enabled = !busy, destination = true,
                returnLeftToCategory = false, onClick = manage)
        }
        if (failed != null && !busy) {
            SettingsAction("重试", detail = failed.first, onClick = failed.second)
        }
    }
    SettingsGroup("自动更新")
    SettingsAction("自动更新影视源", checked = automatic, onClick = toggle)
    SettingsNote("自动检查已添加影视源的更新，尽量保持正常使用。")
}
