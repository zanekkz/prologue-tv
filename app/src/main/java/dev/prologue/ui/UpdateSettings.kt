package dev.prologue.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.tv.material3.Text
import dev.prologue.AppUpdates
import dev.prologue.UpdateRelease
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun UpdateLight(modifier: Modifier = Modifier) {
    Box(modifier.zIndex(6f).size(14.dp).background(Color(0xFFFF394F), CircleShape)
        .border(2.dp, Color.White, CircleShape))
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun UpdateNotice(
    release: UpdateRelease, modifier: Modifier, focus: FocusRequester, previous: FocusRequester,
    onFocus: (Boolean) -> Unit, update: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val surface = Brush.horizontalGradient(listOf(Color(0xFF292C32), Color(0xFF1C1E23)))
    Row(
        modifier.zIndex(5f).background(surface, shape)
            .border(1.dp, Color.White.copy(alpha = .10f), shape)
            .padding(start = 18.dp, end = 16.dp, top = 15.dp, bottom = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(42.dp).background(Color.White.copy(alpha = .08f), CircleShape)) {
            val unit = size.width / 42f
            fun line(x: Int, y: Int, x2: Int, y2: Int) {
                drawLine(Color.White, Offset(x * unit, y * unit), Offset(x2 * unit, y2 * unit),
                    strokeWidth = 2 * unit, cap = StrokeCap.Round)
            }
            line(21, 11, 21, 25)
            line(15, 19, 21, 25)
            line(27, 19, 21, 25)
            line(13, 30, 29, 30)
        }
        Spacer(Modifier.width(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("发现新版本", color = Color.White, fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text("v${release.version}   ·   按 ↑ 选择", color = Color(0xFFBFC2CA),
                fontSize = 14.sp, maxLines = 1)
        }
        Spacer(Modifier.width(24.dp))
        MistButton(update, Modifier.focusRequester(focus)
            .onFocusChanged { onFocus(it.isFocused) }
            .focusProperties { left = previous; down = previous; up = FocusRequester.Cancel },
            containerColor = Color.White.copy(alpha = .12f)) {
            Text("立即更新", fontSize = 16.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun rememberUpdateInstaller(updates: AppUpdates, canPrompt: Boolean): () -> Unit {
    val context = LocalContext.current
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) updates.installerCancelled()
        updates.installerReturned(
            if (result.resultCode == Activity.RESULT_OK) "安装完成" else "安装未完成，可重试",
            result.resultCode != Activity.RESULT_OK,
        )
    }
    var resumeAfterAuthorization by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Build.VERSION.SDK_INT >= 26) {
            if (updates.ready != null) updates.awaitingAuthorization(false)
            resumeAfterAuthorization = updates.ready != null && context.packageManager.canRequestPackageInstalls()
            updates.installerReturned(
            if (context.packageManager.canRequestPackageInstalls()) "已授权，正在准备安装" else "尚未允许安装更新",
            retain = true,
        )
        }
    }
    val install: () -> Unit = install@{
        val ready = updates.ready ?: return@install
        updates.consumeInstallPrompt()
        try {
            if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
                updates.awaitingAuthorization(true)
                authorization.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")))
            } else {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", ready)
                @Suppress("DEPRECATION")
                val intent = Intent(Intent.ACTION_INSTALL_PACKAGE, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .putExtra(Intent.EXTRA_RETURN_RESULT, true)
                updates.installerRequested()
                installer.launch(intent)
            }
        } catch (_: RuntimeException) {
            updates.awaitingAuthorization(false)
            updates.installerCancelled()
            updates.installerReturned("无法打开系统安装器，请重试", retain = true)
        }
    }
    LaunchedEffect(updates.ready, updates.installPromptPending, resumeAfterAuthorization, canPrompt) {
        if (canPrompt && updates.ready != null && (updates.installPromptPending || resumeAfterAuthorization)) {
            resumeAfterAuthorization = false
            install()
        }
    }
    return install
}

@Composable
internal fun UpdateSettings(updates: AppUpdates, scope: CoroutineScope, install: () -> Unit) {
    val release = updates.release
    val progress = updates.progress
    val state = updateUiState(updates.checking, progress, updates.ready != null, release?.version, updates.status)
    UpdateSettingsPanel(state, progress, release?.version, release?.notes) { action ->
        when (action) {
            UpdateAction.Check -> scope.launch { updates.checkForUpdate(manual = true) }
            UpdateAction.Checking -> Unit
            UpdateAction.Download -> updates.download(scope)
            UpdateAction.CancelDownload -> updates.cancel()
            UpdateAction.Install -> install()
        }
    }
}

@Composable
internal fun UpdateSettingsPanel(
    state: UpdateUiState,
    progress: Int?,
    version: String?,
    notes: String?,
    onAction: (UpdateAction) -> Unit,
) {
    val actionFocus = remember { FocusRequester() }
    var actionEpoch by remember { mutableIntStateOf(0) }

    SettingsGroup("软件更新")
    // All non-idle states share one stable focus node. The status belongs to the same row,
    // not a second pseudo-button; asynchronous progress cannot move the action.
    val detail = when (state.action) {
        UpdateAction.Check -> when {
            state.heading == "已是最新版本" -> "已是最新版本"
            state.description.isBlank() || state.description == "手动检查是否有可用的新版本" -> null
            state.description.startsWith("独立测试版") -> "独立测试版"
            else -> state.description
        }
        UpdateAction.Checking -> "请稍候"
        UpdateAction.Download -> if (state.description.isBlank()) "新版本 ${version.orEmpty()}"
            else state.description + " · " + version.orEmpty()
        UpdateAction.CancelDownload -> if (progress != null && progress > 0) "下载中 · ${progress.coerceIn(0,100)}%"
            else state.description
        UpdateAction.Install -> state.description.ifBlank { "已下载 · ${state.detail.orEmpty()}" }
    }
    SettingsCard {
        key("software-update-action") {
            SettingsAction(state.actionLabel, Modifier.focusRequester(actionFocus),
                detail = detail, destination = state.action != UpdateAction.Checking && state.action != UpdateAction.CancelDownload) {
                onAction(state.action)
                // Restore immediately after an actual press, not on progress ticks or completion.
                if (state.action != UpdateAction.Install && state.action != UpdateAction.Checking) actionEpoch++
            }
        }
    }
    LaunchedEffect(actionEpoch) {
        if (actionEpoch > 0) {
            withFrameNanos { }
            if (state.action != UpdateAction.Install) runCatching { actionFocus.requestFocus() }
        }
    }
    if (!notes.isNullOrBlank() && state.action == UpdateAction.Download) {
        SettingsGroup("更新内容")
        SettingsNote(notes)
    }
}
