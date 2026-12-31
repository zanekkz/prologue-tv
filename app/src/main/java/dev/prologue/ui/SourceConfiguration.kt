package dev.prologue.ui

import android.app.Activity
import android.app.Dialog
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.view.Gravity
import dev.prologue.readOrNull
import dev.prologue.CloudAccount
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.*
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import android.widget.LinearLayout
import android.widget.Toast

/** The source supplies the page and stores its own login credentials through the local proxy. */
internal fun Activity.showSourceConfiguration(url: String, onClosed: () -> Unit = {}) {
    val dialog = Dialog(this, android.R.style.Theme_Material_NoActionBar)
    val page = Uri.parse(url)
    val web = WebView(this)
    val scan = Button(this).apply {
        text = "夸克扫码登录"
        setOnClickListener { showSpiderLogin(url) { web.reload() } }
    }
    web.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
    }
    web.webViewClient = object : WebViewClient() {
        private fun outsideConfiguration(uri: Uri): Boolean =
            uri.scheme != page.scheme || uri.host != page.host || uri.port != page.port

        @Deprecated("Required by Android 5 and 6 WebView")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            outsideConfiguration(Uri.parse(url))

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            outsideConfiguration(request.url)

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) {
                Toast.makeText(this@showSourceConfiguration, "配置中心暂时不可用，请重试", Toast.LENGTH_SHORT).show()
            }
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                Toast.makeText(this@showSourceConfiguration, "配置中心加载失败，请重试", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val close = Button(this).apply {
        text = "返回"
        setOnClickListener { dialog.dismiss() }
    }
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(this@showSourceConfiguration).apply {
            addView(close, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(scan, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }
    dialog.setContentView(content)
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.setOnDismissListener {
        web.stopLoading()
        content.removeView(web)
        web.destroy()
        onClosed()
    }
    dialog.show()
    dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    close.requestFocus()
    web.loadUrl(url)
}


// Spider configuration is served in this process. Never send account requests to a system proxy.
private val configurationClient = OkHttpClient.Builder()
    .proxy(java.net.Proxy.NO_PROXY)
    .followRedirects(false).followSslRedirects(false)
    .callTimeout(18, TimeUnit.SECONDS).build()

private fun configurationBase(url: String) = HttpUrl.parse(url)?.takeIf {
    it.host() == "127.0.0.1" && it.scheme() == "http" && it.encodedPath() == "/proxy" &&
        it.username().isEmpty() && it.password().isEmpty()
}

private fun configurationRequest(base: HttpUrl, action: String, vararg parameters: Pair<String, String>): Request {
    val url = base.newBuilder().fragment(null).setQueryParameter("action", action)
    for ((name, value) in parameters) url.setQueryParameter(name, value)
    return Request.Builder().url(url.build()).build()
}

internal suspend fun spiderConfigurationJson(
    url: String, action: String, vararg parameters: Pair<String, String>,
): JSONObject? {
    val base = configurationBase(url) ?: return null
    return configurationClient.newCall(configurationRequest(base, action, *parameters)).readOrNull {
        it.body()?.string()?.let(::JSONObject)
    }
}

internal suspend fun spiderConfigurationImage(url: String, address: String): Bitmap? {
    val base = configurationBase(url) ?: return null
    val bytes = if (address.startsWith("data:image/")) {
        runCatching { android.util.Base64.decode(address.substringAfter(','), android.util.Base64.DEFAULT) }.getOrNull()
    } else {
        configurationClient.newCall(configurationRequest(base, "qr", "text" to address)).readOrNull { response ->
            val body = response.body() ?: return@readOrNull null
            if (body.source().request(1024L * 1024 + 1)) null else body.bytes()
        }
    }
    return bytes?.let { withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(it, 0, it.size) } }
}

internal suspend fun Activity.saveSpiderLog(url: String, name: String, destination: Uri): Boolean {
    val base = configurationBase(url) ?: return false
    return configurationClient.newCall(configurationRequest(base, "logDownload", "name" to name)).readOrNull { response ->
        val body = response.body() ?: return@readOrNull null
        contentResolver.openOutputStream(destination)?.use { output ->
            body.byteStream().use { it.copyTo(output) }
            true
        }
    } == true
}

internal fun Activity.loginPanel(qr: ImageView, status: TextView): LinearLayout {
    val density = resources.displayMetrics.density
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val padding = (24 * density).toInt()
        setPadding(padding, padding, padding, 0)
        val side = (resources.displayMetrics.heightPixels * .39f).toInt().coerceAtMost((220 * density).toInt())
        addView(qr, side, side)
        val scale = interfaceScales[interfaceSizeIndex(getSharedPreferences("home", android.content.Context.MODE_PRIVATE))]
        status.textSize = 14f * scale
        status.gravity = Gravity.CENTER
        status.setPadding(0, (16 * density).toInt(), 0, (8 * density).toInt())
        addView(status)
        // All source login entry points share the same clear third-party notice.
        addView(TextView(this@loginPanel).apply {
            text = "二维码及登录服务由第三方影视源提供，序幕无法保证其安全性。扫码前请核对官方页面与授权内容。"
            textSize = 13f * scale
            setTextColor(0xFFD0D0D0.toInt())
            gravity = Gravity.CENTER
            setPadding(0, (10 * density).toInt(), 0, (12 * density).toInt())
        })
    }
}

internal fun loginBitmap(address: String): Bitmap? =
    runCatching {
        val bits = QRCodeWriter().encode(address, BarcodeFormat.QR_CODE, 384, 384,
            mapOf(com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8"))
        val pixels = IntArray(384 * 384) { if (bits[it % 384, it / 384]) -16777216 else -1 }
        Bitmap.createBitmap(pixels, 384, 384, Bitmap.Config.ARGB_8888)
    }.getOrNull()

internal fun Activity.showSpiderLogin(
    configurationUrl: String, provider: String = "quark", name: String = "夸克",
    playbackAccount: CloudAccount? = null, onSignedIn: () -> Unit,
) {
    val base = configurationBase(configurationUrl) ?: return
    val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    val status = TextView(this).apply { text = "正在生成二维码…" }
    val qr = ImageView(this).apply {
        contentDescription = "${name}登录二维码"
        visibility = android.view.View.GONE
    }
    val content = loginPanel(qr, status)
    val dialog = AlertDialog.Builder(this, dev.prologue.R.style.PrologueDialog).setTitle("${name}扫码登录")
        .setView(content).setNegativeButton("取消", null).setPositiveButton("重试", null).create()
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.setOnDismissListener {
        scope.cancel()
    }
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()

    suspend fun json(action: String, parameter: Pair<String, String>? = null): JSONObject? =
        spiderConfigurationJson(base.toString(), action, *listOfNotNull("provider" to provider, parameter).toTypedArray())

    val retry = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    retry.isEnabled = false
    retry.setOnClickListener {
        dialog.dismiss()
        showSpiderLogin(configurationUrl, provider, name, playbackAccount, onSignedIn)
    }
    scope.launch {
        var taskId: String? = null
        var signedIn = false
        try {
            val response = json("loginStart")
            val task = response?.optString("taskId").orEmpty()
            val address = response?.optString("qrUrl").orEmpty()
            if (response?.optInt("code", -1) != 0 || task.isBlank() || address.isBlank()) {
                status.text = "二维码生成失败，请重试"
                return@launch
            }
            taskId = task
            // Use the payload supplied by the active source; don't impose a
            // provider-domain allowlist. Encode text locally without opening
            // the destination, or render a supplied QR image as in Settings.
            val bitmap = if (address.startsWith("data:image/")) {
                spiderConfigurationImage(configurationUrl, address)
            } else withContext(Dispatchers.Default) {
                loginBitmap(address)
            }
            if (bitmap == null) {
                status.text = "二维码加载失败，请重试"
                return@launch
            }
            qr.setImageBitmap(bitmap)
            qr.visibility = android.view.View.VISIBLE
            status.text = "请用手机扫码并确认 ${name} 授权"
            val outcome = withTimeoutOrNull(150_000) {
                var result: JSONObject?
                do {
                    delay(1_500)
                    result = json("loginPoll", "taskId" to task)
                } while (result?.optString("status") != "success" && result?.optBoolean("terminal") != true)
                result
            }
            signedIn = outcome?.optString("status") == "success" && outcome.optInt("code", 0) == 0
            if (signedIn && playbackAccount != null) {
                val confirmed = withTimeoutOrNull(4500L) { spiderConfigurationJson(configurationUrl, "status") }
                signedIn = confirmed?.opt(playbackAccount.loggedIn) == true && confirmed.optInt("code", 0) == 0
            }
            qr.visibility = android.view.View.GONE
            status.text = if (signedIn) "${name}登录成功" else "二维码已失效或登录失败，请重试"
            if (signedIn && dialog.isShowing) {
                dialog.dismiss()
                onSignedIn()
            }
        } finally {
            if (!signedIn && dialog.isShowing) retry.isEnabled = true
            val unfinished = taskId
            if (!signedIn && unfinished != null) withContext(NonCancellable) {
                json("loginCancel", "taskId" to unfinished)
            }
        }
    }
}
