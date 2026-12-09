package dev.prologue.v2.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import dev.prologue.v2.navigation.pageFocus

internal enum class SettingsSection(val title: String) {
    Sources("影视源"),
    Common("首页与 TMDB"),
    Playback("播放与字幕"),
    Accounts("网盘账号"),
    Data("缓存与记录"),
    Advanced("扩展配置"),
    About("关于 PROLOGUE"),
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SettingsScreen(
    section: SettingsSection,
    select: (SettingsSection) -> Unit,
    sourceContentFocus: FocusRequester? = null,
    content: @Composable ColumnScope.(SettingsSection) -> Unit,
) {
    val sectionsFocus = remember { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    Row(
        Modifier.fillMaxSize().background(PrologueTokens.Background).padding(horizontal = PrologueTokens.Space40, vertical = PrologueTokens.Space12),
        horizontalArrangement = Arrangement.spacedBy(36.dp),
    ) {
        Column(Modifier.width(186.dp).focusGroup(),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            SettingsSection.entries.forEach { item ->
                val returnFocus = if (item == section) Modifier.focusRequester(sectionsFocus) else Modifier
                SettingsAction(item.title, selected = item == section,
                    modifier = returnFocus.focusProperties {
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
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(section.title, fontSize = PrologueTokens.PageTitle, color = Color.White,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 9.dp))
                content(section)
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
    onClick: () -> Unit,
) {
    MistButton(onClick, modifier.fillMaxWidth().semantics {
        if (checked != null) {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        } else if (selected) this.selected = true
    }, enabled = enabled,
        role = if (selected) MistRole.Primary else MistRole.Secondary, shape = PrologueTokens.ControlShape) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = PrologueTokens.Body,
                fontWeight = FontWeight.Normal,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selected) Text("✓", fontSize = PrologueTokens.Caption)
            val value = if (checked != null) if (checked) "开启" else "关闭" else detail
            if (value != null) Text(value, fontSize = PrologueTokens.Caption, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 210.dp))
        }
    }
}

@Composable
internal fun SettingsNote(text: String) {
    Text(text, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Body,
        modifier = Modifier.padding(bottom = 5.dp))
}

@Composable
internal fun SettingsSitePicker(
    title: String, sites: List<dev.prologue.v2.model.Site>, selected: dev.prologue.v2.model.Site?,
    close: () -> Unit, choose: (dev.prologue.v2.model.Site) -> Unit,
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
        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = PrologueTokens.Space12, bottom = 2.dp))
}

@Composable
internal fun SourceSettingsHome(
    station: String?, connection: String?, busy: Boolean, canChange: Boolean,
    addedCount: Int, automatic: Boolean, importing: Boolean,
    changeFocus: FocusRequester, addFocus: FocusRequester, manageFocus: FocusRequester,
    change: () -> Unit, retry: () -> Unit, add: () -> Unit, manage: () -> Unit, toggle: () -> Unit,
) {
    SettingsGroup("当前影视源")
    Column(
        Modifier.fillMaxWidth().background(PrologueTokens.Surface, PrologueTokens.PanelShape)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(station ?: "尚未选择影视源", color = Color.White, fontSize = PrologueTokens.SectionTitle,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (connection != null) SettingsNote(connection)
        Row(horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12)) {
            MistButton(change, Modifier.focusRequester(changeFocus), enabled = canChange && !busy,
                role = MistRole.Primary) { Text("更换影视源") }
            if (connection == "暂不可用") {
                MistButton(retry, enabled = !busy, role = MistRole.Secondary) { Text("重试") }
            }
        }
    }
    SettingsGroup("管理影视源")
    Row(horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12)) {
        SettingsAction("添加影视源", Modifier.weight(1f).focusRequester(addFocus), enabled = !busy, onClick = add)
        SettingsAction("已添加的影视源", Modifier.weight(1f).focusRequester(manageFocus),
            detail = "${addedCount} 个", enabled = !busy, onClick = manage)
    }
    if (importing) SettingsNote("正在检查链接…")
    SettingsGroup("自动更新")
    SettingsAction("自动更新影视源", checked = automatic, onClick = toggle)
    SettingsNote("自动检查已添加影视源的更新，尽量保持正常使用。")
}
