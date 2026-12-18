package dev.prologue.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import androidx.tv.material3.Text
import dev.prologue.AppUpdates
import dev.prologue.UpdateRelease
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun UpdateNotice(
    release: UpdateRelease, modifier: Modifier, focus: FocusRequester, previous: FocusRequester,
    onFocus: (Boolean) -> Unit, update: () -> Unit,
) {
    Row(
        modifier.zIndex(5f).background(PrologueTokens.Surface, PrologueTokens.PanelShape)
            .padding(start = 14.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("发现新版本 · v${release.version}", color = PrologueTokens.TextSecondary,
            fontSize = PrologueTokens.Caption)
        MistButton(update, Modifier.focusRequester(focus)
            .onFocusChanged { onFocus(it.isFocused) }
            .focusProperties { left = previous; up = previous }) { Text("更新") }
    }
}

@Composable
internal fun UpdateSettings(updates: AppUpdates, scope: CoroutineScope) {
    val context = LocalContext.current
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) updates.installerCancelled()
        updates.installerReturned(
            if (result.resultCode == Activity.RESULT_OK) "安装完成" else "安装未完成，可重试",
            result.resultCode != Activity.RESULT_OK,
        )
    }
    val authorization = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Build.VERSION.SDK_INT >= 26) updates.installerReturned(
            if (context.packageManager.canRequestPackageInstalls()) "已授权，请选择安装" else "尚未允许安装更新",
            retain = true,
        )
    }
    SettingsAction(if (updates.checking) "正在检查更新…" else "检查更新", enabled = !updates.checking && updates.progress == null &&
        updates.ready == null) {
        scope.launch { updates.checkForUpdate(manual = true) }
    }
    if (updates.status.isNotEmpty()) SettingsNote(updates.status)
    val release = updates.release
    if (release != null) {
        SettingsNote("v${release.version}")
        if (release.notes.isNotBlank()) SettingsNote(release.notes)
        val progress = updates.progress
        val ready = updates.ready
        when {
            progress != null -> {
                if (progress > 0) SettingsNote("正在下载 · $progress%") else if (updates.status.isEmpty()) SettingsNote("正在连接下载服务器…")
                SettingsAction("取消下载") { updates.cancel() }
            }
            ready != null -> {
                SettingsAction("安装更新") {
                    try {
                        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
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
                        updates.installerCancelled()
                        updates.installerReturned("无法打开系统安装器，请重试", retain = true)
                    }
                }
                SettingsAction("删除下载") { updates.installerReturned("已删除下载", retain = false) }
            }
            else -> SettingsAction("下载更新", enabled = !updates.checking) { updates.download(scope) }
        }
    }
}
