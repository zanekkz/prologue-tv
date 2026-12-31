package dev.prologue.ui

internal enum class UpdateAction { Check, Checking, Download, CancelDownload, Install }

internal data class UpdateUiState(
    val action: UpdateAction,
    val actionLabel: String,
    val heading: String,
    val description: String,
    val detail: String? = null,
)

/** Stable update interaction, independent of focus and recomposition. */
internal fun updateUiState(
    checking: Boolean, progress: Int?, ready: Boolean, version: String?, status: String,
): UpdateUiState {
    val target = version?.let { "v$it" }
    return when {
        ready -> UpdateUiState(UpdateAction.Install, "继续安装", "安装包已准备就绪",
            status.ifBlank { "校验通过，按确认键打开系统安装器" }, target)
        progress != null -> UpdateUiState(UpdateAction.CancelDownload, "取消下载", "正在下载更新",
            if (progress > 0) "下载进度 ${progress.coerceIn(0, 100)}%" else status.ifBlank { "正在连接下载地址…" }, target)
        checking -> UpdateUiState(UpdateAction.Checking, "正在检查…", "正在检查更新",
            "请稍候，正在获取最新版本信息")
        version != null -> UpdateUiState(UpdateAction.Download, "立即更新", "发现新版本 $target",
            status.takeIf { it.isNotBlank() && !it.startsWith("发现新版本") } ?: "", target)
        else -> UpdateUiState(UpdateAction.Check, "检查更新", if (status == "已是最新版本") status else "",
            if (status.isBlank() || status == "已是最新版本") "手动检查是否有可用的新版本" else status)
    }
}
