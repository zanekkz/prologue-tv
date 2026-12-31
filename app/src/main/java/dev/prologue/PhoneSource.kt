package dev.prologue

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.ImageView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import fi.iki.elonen.NanoHTTPD
import java.net.Inet4Address
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal class PhoneSource(context: Context) {
    private val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val main = Handler(Looper.getMainLooper())
    private val closed = AtomicBoolean()
    @Volatile private var server: NanoHTTPD? = null

    fun close() {
        if (closed.getAndSet(true)) return
        main.removeCallbacksAndMessages(null)
        server?.let { thread { it.stop() } }
    }

    fun open(image: ImageView, hint: TextView, tmdb: Boolean = false, search: Boolean = false, receive: (String) -> Unit) {
        val page = page(tmdb, search)
        val token = UUID.randomUUID().toString()
        val expires = SystemClock.elapsedRealtime() + 300000
        val used = AtomicBoolean()
        main.postDelayed({
            close()
            image.setImageDrawable(null)
            hint.text = "二维码已过期，请重新打开扫码窗口"
        }, 300000)
        thread {
            try {
                @Suppress("DEPRECATION")
                val ip = network.allNetworks.sortedByDescending {
                    network.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
                }.flatMap { network.getLinkProperties(it)?.linkAddresses.orEmpty() }
                    .map { it.address }.first { it is Inet4Address && it.isSiteLocalAddress }.hostAddress!!
                val listener = object : NanoHTTPD(ip, 0) {
                    override fun serve(session: IHTTPSession): Response {
                        fun reply(text: String) = newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", text).apply {
                            addHeader("Cache-Control", "no-store")
                            addHeader("X-Frame-Options", "DENY")
                            addHeader("Referrer-Policy", "no-referrer")
                            addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'")
                        }
                        val headers = session.headers
                        if (closed.get() || used.get() || SystemClock.elapsedRealtime() >= expires ||
                            headers["host"] != "$ip:$listeningPort" || session.uri != "/") return reply("链接已失效")
                        if (session.method == Method.GET) return reply(page)
                        if (session.method != Method.POST || headers["x-pair"] != token ||
                            headers["origin"] != "http://$ip:$listeningPort" || "transfer-encoding" in headers)
                            return reply("请重新扫码")
                        val size = headers["content-length"]?.toIntOrNull() ?: 0
                        if (size !in 1..4096) return reply(if (search) "请输入片名" else "请检查链接长度")
                        val bytes = ByteArray(size)
                        java.io.DataInputStream(session.inputStream).readFully(bytes)
                        val value = String(bytes, Charsets.UTF_8).trim()
                        if (search) {
                            if (value.isBlank() || value.length > 100 || value.any { it.isISOControl() })
                                return reply("请输入 1 至 100 个字符的片名")
                        } else if (tmdb) {
                            if (!validTmdbCredential(value)) return reply("请输入 32 位十六进制 API Key 或完整的 Read Access Token")
                        } else if (okhttp3.HttpUrl.parse(value) == null) return reply("请输入完整的 HTTP 或 HTTPS 链接")
                        if (!used.compareAndSet(false, true)) return reply("链接已失效")
                        main.postDelayed({ if (!closed.get()) receive(value) }, 400)
                        return reply(if (search) "已发送，请在电视上查看搜索结果" else "已发送，请在电视上查看添加结果")
                    }
                }
                listener.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
                server = listener
                if (closed.get()) { listener.stop(); return@thread }
                val bits = QRCodeWriter().encode("http://$ip:${listener.listeningPort}/#$token", BarcodeFormat.QR_CODE, 384, 384)
                val pixels = IntArray(384 * 384) { if (bits[it % 384, it / 384]) -16777216 else -1 }
                val bitmap = Bitmap.createBitmap(pixels, 384, 384, Bitmap.Config.ARGB_8888)
                main.post { if (!closed.get()) {
                    image.setImageBitmap(bitmap)
                    hint.text = if (search) "手机与电视连接同一局域网，扫码输入片名\n二维码 5 分钟内有效，仅可使用一次" else if (tmdb) "手机连接同一局域网，扫码输入凭据\n二维码 5 分钟内有效" else "手机连接同一局域网，扫码粘贴链接\n二维码 5 分钟内有效"
                } }
            } catch (_: Exception) {
                main.post { if (!closed.get()) { close(); hint.text = "手机输入暂不可用，请在电视上手动输入" } }
            }
        }
    }

    companion object {
        private fun page(tmdb: Boolean, search: Boolean): String {
            val title = if (search) "手机搜索" else if (tmdb) "配置 TMDB" else "添加影视源"
            val item = if (search) "片名" else if (tmdb) "凭据" else "链接"
            val control = if (search)
                """<input type="search" id="url" maxlength="100" placeholder="输入完整片名" autocomplete="off" enterkeyhint="search">"""
            else if (tmdb)
                """<input type="password" id="url" placeholder="粘贴 API Key 或 Read Access Token" autocomplete="off" autocapitalize="none" spellcheck="false">"""
            else """<textarea id="url" rows="4" placeholder="粘贴影视源链接" autocomplete="off" spellcheck="false"></textarea>"""
            return """<!doctype html><html lang="zh-CN"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>PROLOGUE · $title</title>
<style>body{background:#101115;color:white;font:16px system-ui;max-width:440px;margin:12vh auto;padding:24px}
small{letter-spacing:5px}input,textarea,button{display:block;width:100%;box-sizing:border-box;border:0;border-radius:16px;padding:16px;font:inherit;margin:20px 0}input,textarea{background:#242832;color:white}p{color:#bcc1cc;line-height:1.6}</style>
<small>PROLOGUE</small><h2>$title</h2><p>请保持电视上的扫码窗口打开。${item}通过局域网明文发送，仅在可信网络中使用。</p>
$control
<button id="send">${if (search) "在电视上搜索" else "发送到电视"}</button><p id="msg" role="status"></p>
<script>
const key=location.hash.slice(1),field=document.querySelector('#url'),btn=document.querySelector('#send'),statusLine=document.querySelector('#msg');
if(field.type==='search')field.onkeydown=e=>{if(e.key==='Enter'&&!e.isComposing){e.preventDefault();btn.click()}};
btn.onclick=async()=>{if(field.type==='search'&&!field.value.trim()){statusLine.textContent='请输入片名';field.focus();return}btn.disabled=true;try{
const r=await fetch('/',{method:'POST',headers:{'X-Pair':key},body:field.value.trim(),credentials:'omit'});
const text=await r.text();statusLine.textContent=text;
if(text.startsWith('已发送'))field.value='';else btn.disabled=false;
}catch(e){statusLine.textContent='连接失败，请检查电视上的结果或重新扫码';btn.disabled=false}};
</script></html>"""
        }
    }
}
