package dev.prologue.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import androidx.compose.ui.semantics.semantics
import dev.prologue.navigation.pageFocus

internal const val InterfaceSizePreference = "interface_size_v3"
internal val interfaceSizes = listOf("小", "原尺寸", "舒适", "远距", "大字", "加大", "特大")
internal val interfaceScales = tvSizeProfiles.map { it.text }

internal fun interfaceSizeIndex(prefs: android.content.SharedPreferences): Int {
    if (prefs.contains(InterfaceSizePreference)) {
        return prefs.getInt(InterfaceSizePreference, StandardTvSizeIndex).coerceIn(interfaceSizes.indices)
    }
    val index = if (prefs.contains("interface_size_v2")) {
        // Preserve the nearest previous body scale when moving to the reordered seven steps.
        val previous = prefs.getInt("interface_size_v2", 3).coerceIn(interfaceSizes.indices)
        listOf(0, 1, 1, 2, 4, 5, 6)[previous]
    } else {
        when (prefs.getInt("interface_text_size", 1)) {
            0 -> 0
            2 -> 3
            else -> StandardTvSizeIndex
        }
    }
    prefs.edit().putInt(InterfaceSizePreference, index).apply()
    return index
}

internal fun Density.compactBackHeight() = maxOf(32.dp, PrologueTokens.ButtonText.toDp() * 1.6f)

// Legacy helper retained for the standalone Android dialog density probe.
// InterfaceDialog itself carries the complete logical density and semantic
// profile from the caller, including nested dialogs, without scaling twice.
internal fun dialogDensity(window: Density, scale: Float): Density =
    if (window.fontScale == scale) window else Density(window.density, scale)

@Composable
internal fun InterfaceDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
    panel: Boolean = true,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val profile = LocalTvSizeProfile.current
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        if (panel) {
            val view = androidx.compose.ui.platform.LocalView.current
            val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
            androidx.compose.runtime.SideEffect { window?.setDimAmount(view.resources.panelDimAmount()) }
        }
        CompositionLocalProvider(LocalDensity provides density, LocalTvSizeProfile provides profile, content = content)
    }
}

@Composable
internal fun InterfaceSizePicker(selected: Int, base: Density, close: () -> Unit, apply: (Int) -> Unit) {
    var preview by remember(selected) { mutableIntStateOf(selected) }
    InterfaceDialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(PrologueTokens.Panels.PreviewWidth).panelSurface()
            .padding(PrologueTokens.Panels.Inset), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("界面字号", fontSize = PrologueTokens.SectionTitle, color = PrologueTokens.TextPrimary)
            Box(Modifier.fillMaxWidth().height(208.dp)
                .background(PrologueTokens.Background, PrologueTokens.ControlShape).padding(16.dp),
                contentAlignment = Alignment.CenterStart) {
                val profile = tvSizeProfiles[preview]
                CompositionLocalProvider(LocalDensity provides profile.density(base), LocalTvSizeProfile provides profile) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(tvGap(12.dp))) {
                        Text("精选推荐", fontSize = PrologueTokens.PageTitle, color = PrologueTokens.TextPrimary)
                        Text("从上次观看的位置继续播放。", fontSize = PrologueTokens.Body, color = PrologueTokens.TextSecondary)
                        Box(Modifier.fillMaxWidth().heightIn(min = tvRow(PrologueTokens.ButtonHeight))
                            .background(PrologueTokens.SurfaceElevated, PrologueTokens.ControlShape)
                            .padding(horizontal = tvGap(12.dp), vertical = tvGap(5.dp)),
                            contentAlignment = Alignment.CenterStart) {
                            Text("播放与字幕", fontSize = tvControlText(PrologueTokens.ButtonText),
                                color = PrologueTokens.TextPrimary)
                        }
                    }
                }
            }
            Text("第 ${preview + 1} 档 · ${interfaceSizes[preview]}", fontSize = tvControlText(PrologueTokens.ButtonText),
                color = PrologueTokens.TextSecondary)
            InterfaceSizeSlider(preview, select = { preview = it }, confirm = {
                apply(preview)
                close()
            })
            Text("左右键预览 · 确认应用", fontSize = tvCaptionText(PrologueTokens.Caption),
                color = PrologueTokens.TextSecondary)
        }
    }
}

@Composable
private fun InterfaceSizeSlider(preview: Int, select: (Int) -> Unit, confirm: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    var initialFocus by remember { mutableStateOf(true) }
    val last = interfaceSizes.lastIndex
    Column(Modifier.fillMaxWidth().pageFocus(initialFocus) { initialFocus = false }
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { event ->
            when (event.key) {
                Key.DirectionLeft, Key.DirectionRight -> {
                    if (event.type == KeyEventType.KeyDown) {
                        val step = if (event.key == Key.DirectionLeft) -1 else 1
                        select((preview + step).coerceIn(0, last))
                    }
                    true
                }
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                    if (event.type == KeyEventType.KeyUp) confirm()
                    true
                }
                else -> false
            }
        }.semantics(mergeDescendants = true) {
            stateDescription = "第 ${preview + 1} 档，${interfaceSizes[preview]}"
            progressBarRangeInfo = ProgressBarRangeInfo(preview.toFloat(), 0f..last.toFloat(), last - 1)
            setProgress {
                select(it.roundToInt().coerceIn(0, last))
                true
            }
            onClick("应用字号") { confirm(); true }
        }.focusable()) {
        Canvas(Modifier.fillMaxWidth().height(tvRow(30.dp))) {
            val step = size.width / (last + 1)
            val start = step / 2f
            val y = size.height / 2
            val thumb = Offset(start + preview * step, y)
            val trackColor = PrologueTokens.TextMuted.copy(alpha = .55f)
            val thumbColor = if (focused) PrologueTokens.Accent else PrologueTokens.TextSecondary
            drawLine(trackColor, Offset(start, y), Offset(size.width - start, y), 2.dp.toPx(), StrokeCap.Round)
            if (preview > 0) drawLine(thumbColor, Offset(start, y), thumb, 2.dp.toPx(), StrokeCap.Round)
            for (index in 0..last) {
                val tick = Offset(start + index * step, y)
                drawCircle(if (index <= preview) thumbColor else trackColor, 2.5.dp.toPx(), tick)
            }
            drawCircle(thumbColor, 7.dp.toPx(), thumb)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            for (index in interfaceSizes.indices) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text((index + 1).toString(), fontSize = tvCaptionText(PrologueTokens.Caption),
                        color = if (index == preview) PrologueTokens.TextPrimary else PrologueTokens.TextSecondary)
                }
            }
        }
    }
}
