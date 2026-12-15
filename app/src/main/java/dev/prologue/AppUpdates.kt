package dev.prologue

import dev.prologue.analytics.UsageAction
import dev.prologue.analytics.UsageAnalytics

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class UpdateRelease(
    val code: Long, val version: String, val notes: String, val name: String,
    val size: Long, val sha: String, val urls: List<String>,
)

internal class AppUpdates(private val context: Context) {
    private val telemetry = UsageAnalytics.get(context)
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .followSslRedirects(false).build()
    private val directory = File(context.cacheDir, "app-update")
    private val installed = context.packageManager.getPackageInfo(context.packageName, signatureFlags())
    private val abi = listOf("arm64-v8a", "armeabi-v7a")
        .firstOrNull { installed.versionName.orEmpty().endsWith("-$it") }
    private val manifests = listOf(R.string.update_primary, R.string.update_mirror)
        .map(context::getString).filter(String::isNotBlank)
    private var transfer: Job? = null
    private var initialized = false

    companion object {
        private var automaticChecked = false
    }

    private fun cleanPreviousDownload() {
        if (!initialized) {
            directory.listFiles()?.forEach(File::delete)
            initialized = true
        }
    }
    var release by mutableStateOf<UpdateRelease?>(null)
        private set
    var status by mutableStateOf("")
        private set
    var checking by mutableStateOf(false)
        private set
    var progress by mutableStateOf<Int?>(null)
        private set
    var ready by mutableStateOf<File?>(null)
        private set

    suspend fun checkForUpdate(manual: Boolean): UpdateRelease? {
        if (checking || progress != null || ready != null) return null
        if (!manual && automaticChecked) return null
        if (!manual) automaticChecked = true
        checking = true
        if (manifests.isNotEmpty()) telemetry.action(UsageAction.UpdateCheck)
        if (manual) status = "Checking for updates…"
        try {
            val found = withContext(Dispatchers.IO) {
                cleanPreviousDownload()
                var result: UpdateRelease? = null
                for (url in manifests) {
                    result = runCatching {
                        readManifest(url)
                    }.getOrElse { if (it is CancellationException) throw it else null }
                    if (result != null) break
                }
                result
            }
            release = found?.takeIf { it.code > installed.versionNumber() }
            if (manifests.isNotEmpty()) UsageAnalytics.get(context).action(when {
                found == null -> UsageAction.UpdateFailed
                release == null -> UsageAction.UpdateCurrent
                else -> UsageAction.UpdateAvailable
            })
            if (manual) status = when {
                manifests.isEmpty() -> "更新地址尚未配置"
                found == null -> "无法检查更新，请重试"
                release == null -> "Up to date"
                else -> ""
            }
            return release
        } finally {
            checking = false
        }
    }

    private suspend fun readManifest(url: String): UpdateRelease = runInterruptible {
        client.newCall(request(url)).apply { timeout().timeout(8, TimeUnit.SECONDS) }.execute().use { response ->
            check(response.isSuccessful)
            val input = checkNotNull(response.body()).byteStream()
            val bytes = input.readNBytesCompat(65_537)
            check(bytes.size <= 65_536)
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            val version = json.getString("versionName")
            val code = json.getLong("versionCode")
            check(code > 0 && version.isNotBlank() && version.length <= 80)
            // The original public release omitted this field. Its already older code cannot be installed.
            val legacyCurrent = !json.has("applicationId") && code <= installed.versionNumber()
            check(legacyCurrent || json.getString("applicationId") == context.packageName)
            val apk = json.getJSONObject("apks").getJSONObject(checkNotNull(abi))
            val sha = apk.getString("sha256").lowercase()
            val size = apk.getLong("size")
            val primary = apk.getString("github")
            val mirror = apk.optString("gitee").takeIf(String::isNotBlank)
            val urls = listOfNotNull(primary, mirror).distinct()
            urls.forEach(::request)
            check(size in 1..500_000_000 && sha.matches(Regex("[a-f0-9]{64}")))
            UpdateRelease(code, version, json.optString("notes").take(3000),
                apk.getString("versionName"), size, sha, urls)
        }
    }

    fun download(scope: CoroutineScope) {
        val target = release ?: return
        if (transfer?.isActive == true || ready != null || checking) return
        telemetry.action(UsageAction.UpdateDownload)
        progress = 0
        status = ""
        transfer = scope.launch {
            var failure = "下载失败，请重试"
            try {
                val file = withContext(Dispatchers.IO) {
                    cleanPreviousDownload()
                    directory.mkdirs()
                    val partial = File(directory, "partial.apk")
                    try {
                        for (url in target.urls) {
                            ensureActive()
                            partial.delete()
                            if (directory.usableSpace < target.size + 8_388_608) {
                                failure = "存储空间不足"
                                break
                            }
                            try {
                                fetch(url, target, partial) { value ->
                                    withContext(Dispatchers.Main) { progress = value }
                                }
                                verifyPackage(partial, target)
                                val verified = File(directory, "update.apk")
                                check(partial.renameTo(verified))
                                return@withContext verified
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failure = "下载或安装包校验失败，请重试"
                            }
                        }
                        null
                    } finally {
                        partial.delete()
                    }
                }
                ready = file
                telemetry.action(if (file == null) UsageAction.UpdateDownloadFailed else UsageAction.UpdateDownloadOk)
                if (file == null) status = failure
            } catch (e: CancellationException) {
                telemetry.action(UsageAction.UpdateDownloadCancelled)
                status = "已取消下载"
                throw e
            } catch (_: Exception) {
                telemetry.action(UsageAction.UpdateDownloadFailed)
                status = "无法保存更新，请重试"
            } finally {
                progress = null
            }
        }
    }

    fun installerRequested() { release?.let { telemetry.installRequested(it.code) } }

    fun installerCancelled() = telemetry.installCancelled()

    fun cancel() { transfer?.cancel() }

    fun installerReturned(message: String, retain: Boolean) {
        status = message
        if (!retain) {
            ready?.delete()
            ready = null
        }
    }

    private suspend fun fetch(url: String, target: UpdateRelease, file: File, report: suspend (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val call = client.newCall(request(url))
        // Cancellation also closes a blocked socket, including stalled response headers.
        coroutineScope {
            val cancelSocket = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                report(0)
                runInterruptible { call.execute() }.use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code()}")
                    val body = checkNotNull(response.body())
                    val input = body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    var last = 0
                    file.outputStream().use { output ->
                        while (true) {
                            val read = runInterruptible { input.read(buffer) }
                            if (read < 0) break
                            total += read
                            check(total <= target.size)
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            val percent = (total * 100 / target.size).toInt()
                            if (last != percent) { last = percent; report(percent) }
                        }
                    }
                    check(total == target.size && digest.digest().joinToString("") { "%02x".format(it) } == target.sha)
                }
            } finally {
                cancelSocket.cancel()
            }
        }
    }

    private fun verifyPackage(file: File, target: UpdateRelease) {
        val apk = checkNotNull(context.packageManager.getPackageArchiveInfo(file.path, signatureFlags()))
        check(apk.packageName == context.packageName && apk.versionNumber() == target.code &&
            apk.versionName == target.name && apk.signers().isNotEmpty() && apk.signers() == installed.signers())
    }

    private fun request(url: String): Request = Request.Builder().url(url).build().also {
        require(it.url().isHttps && it.url().username().isEmpty() && it.url().password().isEmpty())
    }
}

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

@Suppress("DEPRECATION")
private fun signatureFlags() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
    else PackageManager.GET_SIGNATURES

@Suppress("DEPRECATION")
private fun android.content.pm.PackageInfo.signers() =
    (if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures).orEmpty().toSet()

@Suppress("DEPRECATION")
private fun android.content.pm.PackageInfo.versionNumber() =
    if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

class UpdateFileProvider : androidx.core.content.FileProvider()
