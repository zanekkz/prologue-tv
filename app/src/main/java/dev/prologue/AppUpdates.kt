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
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(9, TimeUnit.SECONDS)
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

    // The TV may reclaim our process while system settings are in front.
    private val authorizationMarker get() = File(directory, "awaiting-permission")

    fun awaitingAuthorization(waiting: Boolean) {
        runCatching {
            if (waiting) authorizationMarker.writeText(System.currentTimeMillis().toString())
            else authorizationMarker.delete()
        }
    }

    private fun recoverAuthorizedDownload(target: UpdateRelease?): File? {
        if (initialized || !authorizationMarker.exists()) return null
        val file = File(directory, "update.apk")
        return runCatching {
            val requested = authorizationMarker.readText().toLong()
            check(System.currentTimeMillis() - requested in 0L..900_000L)
            check(Build.VERSION.SDK_INT >= 26 && context.packageManager.canRequestPackageInstalls())
            check(target != null && target.code > installed.versionNumber() && file.length() == target.size)
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == target.sha)
            verifyPackage(file, target)
            check(authorizationMarker.delete())
            initialized = true
            file
        }.getOrNull()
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
    var installPromptPending by mutableStateOf(false)
        private set

    fun consumeInstallPrompt() { installPromptPending = false }

    suspend fun checkForUpdate(manual: Boolean): UpdateRelease? {
        if (context.packageName == "dev.prologue.test") {
            if (manual) status = "独立测试版不接收正式版更新，请手动安装新版测试包"
            return null
        }
        if (checking || progress != null || ready != null) return null
        if (!manual && automaticChecked) return null
        if (!manual) automaticChecked = true
        checking = true
        if (manifests.isNotEmpty()) telemetry.action(UsageAction.UpdateCheck)
        if (manual) status = ""
        try {
            val (found, recovered) = withContext(Dispatchers.IO) {
                val latest = resolveUpdate(manifests, installed.versionNumber(), ::readManifest)
                val cached = recoverAuthorizedDownload(latest)
                if (cached == null) cleanPreviousDownload()
                latest to cached
            }
            if (recovered != null) {
                ready = recovered
                installPromptPending = true
            }
            release = found?.takeIf { it.code > installed.versionNumber() }
            if (manifests.isNotEmpty()) UsageAnalytics.get(context).action(when {
                found == null -> UsageAction.UpdateFailed
                release == null -> UsageAction.UpdateCurrent
                else -> UsageAction.UpdateAvailable
            })
            status = when {
                manifests.isEmpty() -> "更新地址尚未配置"
                found == null -> "暂时无法获取版本信息，请检查网络后重试"
                recovered != null -> "校验通过，可以安装"
                release == null -> "已是最新版本"
                else -> "发现新版本 v${release?.version.orEmpty()}"
            }
            return release
        } finally {
            checking = false
        }
    }

    private suspend fun readManifest(url: String): UpdateRelease =
        client.newCall(request(url)).apply { timeout().timeout(8, TimeUnit.SECONDS) }.readOrNull { response ->
            check(response.isSuccessful)
            val input = checkNotNull(response.body()).byteStream()
            val bytes = input.readNBytesCompat(65_537)
            check(bytes.size <= 65_536)
            val json = JSONObject(bytes.toString(Charsets.UTF_8))
            val version = json.getString("versionName")
            val code = json.getLong("versionCode")
            check(code > 0 && version.isNotBlank() && version.length <= 80)
            check(json.getString("applicationId") == context.packageName)
            check(code >= installed.versionNumber())
            val apk = json.getJSONObject("apks").getJSONObject(checkNotNull(abi))
            val sha = apk.getString("sha256").lowercase()
            val size = apk.getLong("size")
            val primary = apk.getString("github")
            val mirror = apk.optString("gitee").takeIf(String::isNotBlank)
            val urls = if (url == context.getString(R.string.update_mirror)) {
                listOfNotNull(mirror, primary).distinct()
            } else listOfNotNull(primary, mirror).distinct()
            urls.forEach(::request)
            check(size in 1..500_000_000 && sha.matches(Regex("[a-f0-9]{64}")))
            UpdateRelease(code, version, json.optString("notes").take(3000),
                apk.getString("versionName"), size, sha, urls)
        } ?: throw IOException("Invalid or unavailable update manifest")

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
                        val pending = target.urls.toMutableList()
                        var retry = false
                        var slowFallback: String? = null
                        var checkMirror = pending.size == 1 && manifests.size > 1
                        while (pending.isNotEmpty()) {
                            val url = pending.removeAt(0)
                            ensureActive()
                            partial.delete()
                            if (directory.usableSpace < target.size + 8_388_608) {
                                failure = "存储空间不足"
                                break
                            }
                            try {
                                if (retry) withContext(Dispatchers.Main) {
                                    status = "已切换下载地址，重新下载中"
                                }
                                fetch(url, target, partial, pending.isNotEmpty() && slowFallback == null) { value ->
                                    withContext(Dispatchers.Main) { progress = value }
                                }
                                withContext(Dispatchers.Main) { progress = 0; status = "正在校验安装包…" }
                                verifyPackage(partial, target)
                                val verified = File(directory, "update.apk")
                                check(partial.renameTo(verified))
                                return@withContext verified
                            } catch (e: CancellationException) {
                                throw e
                            } catch (error: Exception) {
                                ensureActive()
                                // If the mirror fails too, give the slow but working URL one last try.
                                if (error is SlowTransfer && slowFallback == null) {
                                    slowFallback = url
                                    pending.add(url)
                                }
                                retry = true
                                withContext(Dispatchers.Main) { progress = 0; status = "正在尝试备用下载地址…" }
                                failure = "下载中断或安装包校验未通过，请重新下载"
                                // GitHub metadata can succeed even when its asset CDN is blocked.
                                if (checkMirror) {
                                    checkMirror = false
                                    val alternate = try {
                                        readManifest(manifests.last())
                                    } catch (cancel: CancellationException) {
                                        throw cancel
                                    } catch (_: Exception) { null }
                                    if (alternate != null && alternate.code == target.code && alternate.name == target.name &&
                                        alternate.sha == target.sha && alternate.size == target.size) {
                                        pending.addAll(alternate.urls.filterNot { it in target.urls })
                                    }
                                }
                            }
                        }
                        null
                    } finally {
                        partial.delete()
                    }
                }
                ready = file
                installPromptPending = file != null
                telemetry.action(if (file == null) UsageAction.UpdateDownloadFailed else UsageAction.UpdateDownloadOk)
                status = if (file == null) failure else "校验通过，可以安装"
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
            installPromptPending = false
        }
    }

    private class SlowTransfer : IOException()

    private suspend fun fetch(url: String, target: UpdateRelease, file: File, canSwitch: Boolean, report: suspend (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val call = client.newCall(request(url))
        // A read timeout alone never trips when a CDN trickles a few bytes at a time.
        call.timeout().timeout(180, TimeUnit.SECONDS)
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
                    var windowStart = android.os.SystemClock.elapsedRealtime()
                    var windowBytes = 0L
                    file.outputStream().use { output ->
                        while (true) {
                            val read = runInterruptible { input.read(buffer) }
                            if (read < 0) break
                            total += read
                            check(total <= target.size)
                            if (canSwitch) {
                                val now = android.os.SystemClock.elapsedRealtime()
                                val elapsed = now - windowStart
                                if (elapsed >= 8_000L) {
                                    if (target.size - total > 512 * 1024 &&
                                        (total - windowBytes) * 1000 < 64 * 1024 * elapsed) throw SlowTransfer()
                                    windowStart = now
                                    windowBytes = total
                                }
                            }
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            val percent = (total * 100 / target.size).toInt().coerceAtMost(99)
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

// Read both bounded manifests: a reachable but stale mirror must never win.
internal suspend fun resolveUpdate(
    urls: List<String>, installed: Long, read: suspend (String) -> UpdateRelease?,
): UpdateRelease? = coroutineScope {
    suspend fun attempt(url: String) = try { read(url) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
    val releases = urls.distinct().take(2).map { url -> async { attempt(url) } }
        .awaitAll().filterNotNull().filter { it.code >= installed }
    val latest = releases.maxByOrNull { it.code } ?: return@coroutineScope null
    // Only combine mirrors that describe the exact same APK.
    val matching = releases.filter { it.code == latest.code && it.name == latest.name &&
        it.size == latest.size && it.sha == latest.sha }
    latest.copy(urls = matching.flatMap { it.urls }.distinct().sortedByDescending {
        okhttp3.HttpUrl.parse(it)?.host() == "gitee.com"
    })
}
