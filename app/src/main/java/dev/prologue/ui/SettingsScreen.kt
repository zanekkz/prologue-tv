package dev.prologue.ui

import androidx.tv.material3.Icon
import androidx.compose.ui.res.painterResource
import dev.prologue.R

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import dev.prologue.navigation.pageFocus

internal enum class SettingsSection(val title: String, @androidx.annotation.DrawableRes val icon: Int) {
    Sources("影视源", R.drawable.ic_settings_sources),
    Common("首页与影片信息", R.drawable.ic_settings_common),
    Appearance("外观与显示", R.drawable.ic_settings_common),
    Playback("播放与字幕", R.drawable.ic_settings_playback),
    Accounts("网盘账号", R.drawable.ic_settings_accounts),
    Data("缓存与记录", R.drawable.ic_settings_data),
    Advanced("扩展配置", R.drawable.ic_settings_advanced),
    About("关于序幕", R.drawable.ic_settings_about),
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
    headerFocus: FocusRequester,
    restoreHeader: Boolean,
    updateAvailable: Boolean = false,
    sourceContentFocus: FocusRequester? = null,
    content: @Composable ColumnScope.(SettingsSection) -> Unit,
) {
    val contentFocus = remember { FocusRequester() }
    val categories = SettingsSection.entries
    val categoryFocus = remember { categories.associateWith { FocusRequester() } }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (!restoreHeader) {
            if (updateAvailable && section == SettingsSection.About) contentFocus.requestFocus()
            else sectionsFocus.requestFocus()
        }
    }
    Row(
        Modifier.fillMaxSize().padding(horizontal = 45.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(settings.ColumnGap),
    ) {
        val measurer = rememberTextMeasurer()
        val labelSize = tvControlText(PrologueTokens.ButtonText)
        val rowGaps = tvGap(PrologueTokens.Space12) * 2
        val iconWidth = tvIcon(settings.CategoryIcon)
        val categoryWidth = with(LocalDensity.current) {
            val longestLabel = measurer.measure(SettingsSection.Common.title,
                style = TextStyle(fontSize = labelSize, fontWeight = FontWeight.SemiBold), maxLines = 1).size.width.toDp()
            val labelAndInsets = longestLabel + 28.dp + settings.SelectionWidth + iconWidth + rowGaps + 2.dp
            val badgeReservation = if (updateAvailable) 68.dp + labelSize.toDp() * 7 + 10.sp.toDp() * 3 + 19.dp
            else settings.CategoryWidth
            maxOf(settings.CategoryWidth, labelAndInsets, badgeReservation)
        }
        Column(Modifier.width(categoryWidth).focusGroup().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space4)) {
            categories.forEachIndexed { index, item ->
                // Each category owns a stable directional target. The selected category also
                // remains the return target for the page/header.
                val returnFocus = if (item == section) Modifier.focusRequester(sectionsFocus) else Modifier
                SettingsCategory(item, selected = item == section, showUpdateBadge = item == SettingsSection.About && updateAvailable,
                    modifier = Modifier.focusRequester(categoryFocus.getValue(item)).then(returnFocus)
                        .onFocusChanged {
                            if (it.isFocused && item != section) select(item)
                        }.focusProperties {
                            up = categories.getOrNull(index - 1)?.let { categoryFocus.getValue(it) } ?: headerFocus
                            down = categories.getOrNull(index + 1)?.let { categoryFocus.getValue(it) } ?: FocusRequester.Cancel
                            left = FocusRequester.Cancel
                            right = when (item) {
                                SettingsSection.Sources -> sourceContentFocus ?: contentFocus
                                else -> contentFocus
                            }
                        }) { select(item) }
            }
        }
        key(section) {
            Column(Modifier.weight(1f).fillMaxHeight().focusRequester(contentFocus)
                .focusProperties {
                    // Allow movement among controls inside the content panel, including
                    // side-by-side controls, but never let the bottom/right edge jump
                    // to an unrelated category or top navigation item.
                    exit = { direction ->
                        when (direction) {
                            FocusDirection.Left -> sectionsFocus
                            FocusDirection.Up -> headerFocus
                            FocusDirection.Down, FocusDirection.Right -> FocusRequester.Cancel
                            else -> FocusRequester.Default
                        }
                    }
                }.focusGroup().verticalScroll(rememberScrollState()),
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

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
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
    groupShape: Shape? = null,
    addAction: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val rowModifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics {
        if (checked != null) {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        } else if (selected) this.selected = true
    }
    if (LocalSettingsPage.current || groupShape != null) {
        val sidebar = LocalSettingsSidebar.current
        val direction = if (sidebar != null && returnLeftToCategory) Modifier.focusProperties { left = sidebar } else Modifier
        SettingsRowSurface(direction.then(rowModifier), enabled, selected, destructive, groupShape = groupShape, onClick = onClick) {
            Text(title, Modifier.weight(1f).then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier), fontSize = tvControlText(PrologueTokens.ButtonText),
                maxLines = 1, softWrap = false, overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis)
            if (checked != null) {
                Text(if (checked) "开启" else "关闭", fontSize = PrologueTokens.Metadata)
                SettingsSwitchIndicator(checked, enabled)
            } else {
                if (!detail.isNullOrBlank()) Text(detail, color = if (enabled) PrologueTokens.TextSecondary else PrologueTokens.TextMuted,
                    fontSize = tvControlText(PrologueTokens.Body), maxLines = 1, softWrap = false, overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = settings.ValueMaxWidth).then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier))
                if (addAction) Box(Modifier.size(tvIcon(PrologueTokens.AuxiliaryIcon)),
                    contentAlignment = Alignment.Center) {
                    Text("+", fontSize = tvControlText(PrologueTokens.ButtonText),
                        color = PrologueTokens.TextSecondary, maxLines = 1)
                } else if (selected || destination) Icon(
                    painterResource(if (selected) R.drawable.ic_panel_check else R.drawable.ic_panel_chevron),
                    if (selected) "已选中" else null, Modifier.size(tvIcon(PrologueTokens.AuxiliaryIcon)),
                    tint = if (selected) PrologueTokens.Accent else PrologueTokens.TextSecondary,
                )
            }
        }
        return
    }
    MistButton(onClick, rowModifier, enabled = enabled,
        role = if (selected) MistRole.Primary else MistRole.Secondary, shape = PrologueTokens.ControlShape) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(tvGap(PrologueTokens.Space12)),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier), fontSize = tvControlText(PrologueTokens.Body),
                fontWeight = FontWeight.Normal,
                maxLines = 1, softWrap = false, overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis)
            if (selected) Icon(painterResource(R.drawable.ic_panel_check), "已选中", Modifier.size(tvIcon(PrologueTokens.AuxiliaryIcon)))
            val value = if (checked != null) if (checked) "开启" else "关闭" else detail
            if (value != null) Text(value, fontSize = tvCaptionText(PrologueTokens.Caption), maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 210.dp))
        }
    }
}

@Composable
private fun SettingsCategory(section: SettingsSection, selected: Boolean, showUpdateBadge: Boolean, modifier: Modifier, onClick: () -> Unit) {
    SettingsRowSurface(modifier.fillMaxWidth().semantics { this.selected = selected },
        selected = selected, horizontalPadding = 6.dp, itemGap = 7.dp, onClick = onClick) {
        Box(Modifier.size(width = settings.SelectionWidth, height = settings.CategoryIcon)
            .background(if (selected) PrologueTokens.Accent else Color.Transparent, CircleShape))
        Icon(painterResource(section.icon), null, Modifier.size(tvIcon(settings.CategoryIcon)),
            tint = if (selected) PrologueTokens.Accent else PrologueTokens.TextSecondary)
        // Like a notification badge, the About indicator sits just above the label baseline.
        // It occupies no independent focus target and never pushes other menu rows around.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(section.title,
                fontSize = tvControlText(PrologueTokens.ButtonText), maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            if (showUpdateBadge) {
                Box(
                    Modifier.offset(y = (-6).dp)
                        .background(Color(0xFFD12D43), CircleShape)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("新版本", fontSize = 10.sp, color = Color.White,
                        fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
                        lineHeight = 12.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun SettingsRowSurface(
    modifier: Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    destructive: Boolean = false,
    groupShape: Shape? = null,
    rowHeight: Dp? = null,
    horizontalPadding: Dp = 14.dp,
    itemGap: Dp = PrologueTokens.Space12,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val ink = if (destructive) PrologueTokens.Error else PrologueTokens.TextPrimary
    val inCard = InCard.current
    val grouped = inCard || groupShape != null
    val shape = if (inCard) RectangleShape else groupShape ?: PrologueTokens.ControlShape
    var focused by remember { mutableStateOf(false) }
    val rest = if (selected && grouped) Color.White.copy(alpha = .06f) else Color.Transparent
    val highlight = settings.FocusFill
    val fill by animateColorAsState(if (focused) highlight else rest,
        animationSpec = TvMotion.focus(focused), label = "group row focus")
    val row = if (grouped) modifier.onFocusChanged { focused = it.isFocused }
        .then(if (inCard && !focused) Modifier.groupDivider() else Modifier) else modifier
    Button(
        onClick = onClick, modifier = row.height(tvRow(rowHeight ?: if (grouped) 45.dp else 40.dp)), enabled = enabled,
        contentPadding = PaddingValues(horizontal = horizontalPadding),
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f),
        border = ButtonDefaults.border(
            focusedBorder = if (grouped) Border.None else Border(BorderStroke(1.dp, Color.White.copy(alpha = .19f)), shape = shape),
            pressedBorder = Border.None,
            focusedDisabledBorder = Border.None,
        ),
        colors = ButtonDefaults.colors(
            containerColor = if (grouped) fill else rest,
            contentColor = ink, focusedContainerColor = if (grouped) fill else highlight, focusedContentColor = ink,
            pressedContainerColor = settings.PressedFill, pressedContentColor = ink,
            disabledContainerColor = Color.Transparent, disabledContentColor = PrologueTokens.TextMuted,
        ),
    ) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(tvGap(itemGap)),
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

/** A read-only settings value must not add another remote-control focus stop. */
@Composable
internal fun SettingsValueRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = tvRow(45.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.weight(1f), fontSize = tvControlText(PrologueTokens.ButtonText),
            color = PrologueTokens.TextPrimary)
        Text(value, fontSize = tvControlText(PrologueTokens.Body), color = PrologueTokens.TextSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SettingsNote(text: String) {
    Text(text, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Body,
        lineHeight = if (LocalSettingsPage.current) settings.NoteLineHeight else androidx.compose.ui.unit.TextUnit.Unspecified,
        modifier = Modifier.then(if (InCard.current) Modifier.padding(horizontal = 12.dp, vertical = 6.dp) else Modifier).padding(bottom = if (LocalSettingsPage.current) PrologueTokens.Space4 else 5.dp))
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
    focusedIndex: Int = selected, feedback: String? = null, retry: (() -> Unit)? = null, choose: (Int) -> Unit,
) {
    val initial = focusedIndex.coerceAtLeast(0)
    SettingsPanel(title, close) {
        val retryFirst = retry != null && options.size == 1
        var restoreInitial by remember(initial, retryFirst) { mutableStateOf(true) }
        if (feedback != null) SettingsNote(feedback)
        if (retry != null) SettingsAction("重新获取", Modifier.pageFocus(retryFirst && restoreInitial) {
            restoreInitial = false
        }, onClick = retry)
        CompositionLocalProvider(LocalSettingsPage provides true) {
            androidx.compose.foundation.lazy.LazyColumn(
                state = remember(options, initial) { androidx.compose.foundation.lazy.LazyListState(initial) },
            ) {
                items(options.size) { index ->
                    SettingsAction(options[index], Modifier.pageFocus(!retryFirst && restoreInitial && index == initial) { restoreInitial = false }, selected = index == selected, groupShape = groupRowShape(index, options.size)) {
                        close()
                        choose(index)
                    }
                }
            }
        }
    }
}

internal data class BackgroundOption(
    val id: String,
    val title: String,
    val digest: String? = null,
    val color: Color = Color.Black,
    val activity: Boolean = false,
    val caption: String? = null,
)

@Composable
internal fun BackgroundPicker(
    options: List<BackgroundOption>,
    selected: String,
    close: () -> Unit,
    loadThumbnail: suspend (String, Boolean) -> Bitmap?,
    choose: (String) -> Unit,
) {
    val columns = 3
    val initial = remember { options.indexOfFirst { it.id == selected }.coerceAtLeast(0) }
    var requestFocus by remember { mutableStateOf(true) }
    SettingsPanel("选择背景", close, width = PrologueTokens.Panels.PreviewWidth) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = rememberLazyGridState(initialFirstVisibleItemIndex = initial / columns * columns),
            horizontalArrangement = Arrangement.spacedBy(PrologueTokens.Space12),
            verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space12),
            contentPadding = PaddingValues(2.dp),
        ) {
            items(options, key = BackgroundOption::id) { option ->
                val thumbnail by key(option.digest, option.activity) {
                    produceState<Bitmap?>(null) {
                        value = option.digest?.let { loadThumbnail(it, option.activity) }
                    }
                }
                val checked = option.id == selected
                val shape = PrologueTokens.ControlShape
                Button(
                    onClick = { choose(option.id); close() },
                    modifier = Modifier.pageFocus(requestFocus && option.id == options.getOrNull(initial)?.id) {
                        requestFocus = false
                    }.semantics { this.selected = checked },
                    contentPadding = PaddingValues(PrologueTokens.Space8),
                    shape = ButtonDefaults.shape(shape),
                    scale = ButtonDefaults.scale(focusedScale = 1f, pressedScale = 1f),
                    border = ButtonDefaults.border(focusedBorder = Border(BorderStroke(1.dp, Color.White.copy(alpha = .19f)), shape = shape)),
                    colors = ButtonDefaults.colors(
                        containerColor = PrologueTokens.SurfaceElevated, contentColor = PrologueTokens.TextPrimary,
                        focusedContainerColor = settings.FocusFill, focusedContentColor = PrologueTokens.TextPrimary,
                        pressedContainerColor = settings.PressedFill, pressedContentColor = PrologueTokens.TextPrimary,
                    ),
                ) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PrologueTokens.Space4)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(option.color)) {
                            thumbnail?.let { bitmap ->
                                Image(remember(bitmap) { bitmap.asImageBitmap() }, null, Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop)
                            }
                            if (checked) Icon(
                                painterResource(R.drawable.ic_panel_check), "已选中",
                                Modifier.align(Alignment.TopEnd).padding(PrologueTokens.Space8).size(26.dp)
                                    .background(Color.Black.copy(alpha = .8f), CircleShape).padding(4.dp),
                                tint = PrologueTokens.Accent,
                            )
                        }
                        Text(option.title, fontSize = tvControlText(PrologueTokens.Body),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(option.caption.orEmpty(), color = PrologueTokens.TextSecondary,
                            fontSize = tvControlText(PrologueTokens.Metadata), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            SettingsOperation("取消", Modifier.weight(1f).pageFocus(true), onClick = close)
            SettingsOperation(action, Modifier.weight(1f)) {
                close()
                confirm()
            }
        }
    }
}

@Composable
internal fun SettingsPanel(title: String, close: () -> Unit, width: Dp = PrologueTokens.Panels.CompactWidth, content: @Composable ColumnScope.() -> Unit) {
    InterfaceDialog(onDismissRequest = close) {
        Column(Modifier.width(tvRow(width).coerceAtMost(PrologueTokens.Panels.MaxWidth)).heightIn(max = PrologueTokens.Panels.MaxHeight).clip(PrologueTokens.PanelShape)
            .contentArrival(title)
            .panelSurface().padding(tvGap(PrologueTokens.Panels.Inset)),
            verticalArrangement = Arrangement.spacedBy(PrologueTokens.Panels.SectionGap)) {
            Text(title, fontSize = PrologueTokens.SectionTitle, color = Color.White)
            content()
        }
    }
}

@Composable
internal fun SettingsGroup(title: String) {
    Text(title, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Metadata,
        fontWeight = FontWeight.SemiBold, lineHeight = settings.NoteLineHeight,
        modifier = Modifier.padding(horizontal = if (InCard.current) 12.dp else 0.dp).padding(top = 21.dp, bottom = PrologueTokens.Space4))
}

private val InCard = staticCompositionLocalOf { false }

@Composable
internal fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    CompositionLocalProvider(InCard provides true) {
        Column(Modifier.fillMaxWidth().groupedSurface(), content = content)
    }
}

@Composable
private fun SourceTag(tag: String) {
    Text(tag, Modifier.background(Color.White.copy(alpha = .08f), CircleShape)
        .padding(horizontal = 7.dp, vertical = 2.dp), color = PrologueTokens.TextSecondary,
        fontSize = tvCaptionText(PrologueTokens.Caption))
}

/** One modal at a time. The close icon has a fixed hit target independent of font size. */
@Composable
internal fun SourceDialog(
    title: String, tag: String? = null, close: () -> Unit, focusClose: Boolean = false,
    width: Dp = PrologueTokens.Panels.SelectionWidth,
    content: @Composable ColumnScope.() -> Unit,
) {
    InterfaceDialog(onDismissRequest = close,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalSettingsPage provides true, LocalSettingsSidebar provides null) {
            Column(Modifier.width(tvRow(width).coerceAtMost(PrologueTokens.Panels.MaxWidth)).heightIn(max = PrologueTokens.Panels.MaxHeight)
                .panelSurface().padding(tvGap(PrologueTokens.Panels.Inset))) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, Modifier.weight(1f, false), fontSize = PrologueTokens.SectionTitle,
                            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (tag != null) SourceTag(tag)
                    }
                    MistButton(close, Modifier.width(tvRow(44.dp)).pageFocus(focusClose),
                        height = 36.dp, padding = PaddingValues(0.dp),
                        role = MistRole.Tertiary, softFocus = true, shape = PrologueTokens.ControlShape) {
                        Icon(painterResource(R.drawable.ic_search_clear), "关闭", Modifier.size(tvIcon(22.dp)))
                    }
                }
                Spacer(Modifier.height(PrologueTokens.Panels.SectionGap))
                content()
            }
        }
    }
}

internal data class SourceChoice(val id: String, val label: String)
private data class SourceChoiceRow(val label: String, val choice: SourceChoice? = null, val index: Int = 0, val size: Int = 0)

@Composable
internal fun SourceChoicePanel(
    title: String,
    groups: List<Pair<String, List<SourceChoice>>>,
    selectedId: String?,
    close: () -> Unit,
    preferredId: String? = selectedId,
    management: Boolean = false,
    choose: (SourceChoice) -> Unit,
) {
    val rows = groups.flatMap { (label, options) ->
        (if (label.isNotBlank()) listOf(SourceChoiceRow(label)) else emptyList()) +
            options.mapIndexed { index, option -> SourceChoiceRow(option.label, option, index, options.size) }
    }
    val initialId = remember {
        preferredId?.takeIf { id -> rows.any { it.choice?.id == id } }
            ?: selectedId?.takeIf { id -> rows.any { it.choice?.id == id } }
            ?: rows.firstOrNull { it.choice != null }?.choice?.id
    }
    val initialIndex = rows.indexOfFirst { it.choice?.id == initialId && it.choice != null }.coerceAtLeast(0)
    var initial by remember { mutableStateOf(true) }
    SourceDialog(title, close = close, focusClose = rows.none { it.choice != null }, width = PrologueTokens.Panels.SelectionWidth) {
        if (rows.none { it.choice != null }) SettingsNote("还没有添加影视源")
        androidx.compose.foundation.lazy.LazyColumn(
            state = androidx.compose.foundation.lazy.rememberLazyListState(initialIndex),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(rows.size, key = { index -> rows[index].choice?.id ?: "group:${rows[index].label}" }) { index ->
                val row = rows[index]
                val choice = row.choice
                if (choice == null) {
                    Text(row.label, color = PrologueTokens.TextSecondary, fontSize = PrologueTokens.Metadata,
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 7.dp))
                } else {
                    SettingsAction(choice.label, Modifier.pageFocus(initial && choice.id == initialId) { initial = false },
                        selected = !management && choice.id == selectedId, destination = management,
                        groupShape = groupRowShape(row.index, row.size)) { choose(choice) }
                }
            }
        }
    }
}

@Composable
internal fun SourceManagePanel(
    name: String, count: Int, feedback: String?, canUpdate: Boolean, busy: Boolean,
    close: () -> Unit, update: () -> Unit, remove: () -> Unit,
) {
    SourceDialog("管理自定义源", close = close, width = PrologueTokens.Panels.SelectionWidth) {
        Text(name, color = PrologueTokens.TextPrimary, fontSize = PrologueTokens.Body,
            fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        SettingsNote("$count 个站点")
        SettingsCard {
            if (canUpdate) SettingsAction("检查更新", Modifier.pageFocus(true), enabled = !busy,
                destination = true, onClick = update)
            SettingsAction("删除影视源", Modifier.pageFocus(!canUpdate), destructive = true,
                enabled = !busy, destination = true, onClick = remove)
        }
        feedback?.let { SettingsNote(it) }
    }
}

@Composable
internal fun StationPanel(name: String, tag: String, options: List<String>, selected: Int,
    close: () -> Unit, focusedIndex: Int = selected, choose: (Int) -> Unit) {
    val start = focusedIndex.coerceIn(0, options.lastIndex.coerceAtLeast(0))
    var initial by remember { mutableStateOf(true) }
    SourceDialog(name, tag, close, focusClose = options.isEmpty(), width = PrologueTokens.Panels.WideWidth) {
        SettingsGroup("站点列表")
        if (options.isEmpty()) SettingsNote("暂无可用站点")
        // A single option must use the entire width. No clipped half-row in a one-station source.
        val columns = if (options.size <= 1) 1 else 2
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(columns),
            state = androidx.compose.foundation.lazy.grid.rememberLazyGridState(start / columns * columns),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(options.size) { i ->
                SettingsAction(options[i], Modifier.pageFocus(initial && i == start) { initial = false },
                    selected = i == selected, groupShape = groupRowShape(i < columns, i + columns >= options.size)) { choose(i) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SourceRow(name: String, tag: String?, status: String, ok: Boolean, enabled: Boolean,
    focus: FocusRequester, click: () -> Unit) {
    val sidebar = LocalSettingsSidebar.current
    var focused by remember { mutableStateOf(false) }
    SettingsRowSurface(Modifier.fillMaxWidth().focusRequester(focus)
        .onFocusChanged { focused = it.isFocused }
        .focusProperties { if (sidebar != null) left = sidebar }, enabled, rowHeight = 52.dp, onClick = click) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tvGap(PrologueTokens.Space12))) {
            Text(if (tag == null) "站点" else "影视源", Modifier.widthIn(min = tvGap(54.dp)),
                maxLines = 1, color = PrologueTokens.TextSecondary, fontSize = tvControlText(PrologueTokens.Body))
            Text(name, Modifier.weight(1f, fill = false)
                .then(if (focused) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 600) else Modifier),
                fontSize = tvControlText(PrologueTokens.ButtonText),
                fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                overflow = if (focused) TextOverflow.Clip else TextOverflow.Ellipsis)
            if (tag != null) SourceTag(tag)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(5.dp).background(if (ok) PrologueTokens.Success else PrologueTokens.TextMuted, CircleShape))
            Text(status, color = PrologueTokens.TextSecondary, fontSize = tvCaptionText(PrologueTokens.Metadata), maxLines = 1)
        }
        Icon(painterResource(R.drawable.ic_panel_chevron), null, Modifier.size(tvIcon(PrologueTokens.AuxiliaryIcon)),
            tint = PrologueTokens.TextSecondary)
    }
}

@Composable
internal fun SourceSettingsHome(
    name: String, tag: String, configured: Boolean, station: String?, connection: String?, busy: Boolean, canChange: Boolean,
    checking: Boolean, canCheck: Boolean, checkNow: () -> Unit,
    presetFocus: FocusRequester, openPresets: () -> Unit,
    addedCount: Int, automatic: Boolean, progress: String?,
    cancel: (() -> Unit)?, failed: Pair<String, () -> Unit>?,
    changeFocus: FocusRequester, addFocus: FocusRequester, manageFocus: FocusRequester,
    change: () -> Unit, retry: () -> Unit, add: () -> Unit, manage: () -> Unit, toggle: () -> Unit,
) {
    SettingsGroup("当前使用")
    SettingsCard {
        SourceRow(name, tag, if (configured) "配置可用" else "尚未配置", configured, !busy, presetFocus, openPresets)
        SourceRow(station ?: "未选择", null, if (connection == "正常") "连接正常" else connection ?: "未连接", connection == "正常", canChange && !busy, changeFocus, change)
        if (connection == "暂不可用") SettingsAction("重试连接", enabled = !busy, onClick = retry)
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
        SettingsCard {
            SettingsAction("添加影视源", Modifier.focusRequester(addFocus), enabled = !busy, addAction = true, onClick = add)
            SettingsAction("管理自定义源", Modifier.focusRequester(manageFocus),
                detail = "${addedCount} 个", enabled = !busy, destination = true, onClick = manage)
            if (failed != null && !busy) SettingsAction("重试", detail = failed.first, onClick = failed.second)
        }
    }
    SettingsGroup("源更新")
    SettingsCard {
        SettingsAction(if (checking) "正在检查…" else "检查当前源更新",
            enabled = canCheck && !checking && !busy, onClick = checkNow)
        SettingsAction("每周自动检查", checked = automatic, onClick = toggle)
    }
}
