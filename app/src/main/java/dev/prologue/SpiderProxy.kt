package dev.prologue

import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.NetworkInterface

/** Hosts the TVBox Spider proxy contract on loopback for this JAR's login and media. */
internal class SpiderProxy private constructor(loader: ClassLoader, port: Int) : NanoHTTPD("127.0.0.1", port) {
    private val proxy = loader.loadClass("com.github.catvod.spider.Proxy").getMethod("proxy", Map::class.java)

    init {
        start(SOCKET_READ_TIMEOUT, true)
    }

    override fun serve(session: IHTTPSession): Response {
        if (BuildConfig.DEBUG) android.util.Log.i("PrologueBridge",
            "port=$listeningPort")
        if (session.uri != "/proxy" || session.parms["do"].isNullOrBlank()) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")
        }
        if (session.method != Method.GET && session.method != Method.HEAD) {
            return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "")
        }
        // Web pages on other origins must not be able to invoke the login/config actions.
        val origin = "http://127.0.0.1:$listeningPort"
        val referer = session.headers["referer"]
        if (session.headers["host"] != "127.0.0.1:$listeningPort" ||
            session.headers["sec-fetch-site"] == "cross-site" ||
            session.headers["origin"]?.let { it != origin } == true ||
            (session.headers.containsKey("sec-fetch-mode") && referer?.let { !it.startsWith("$origin/") } == true)) {
            return newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "")
        }
        return try {
            val params = HashMap(session.headers)
            params.putAll(session.parms)
            params["request-headers"] = JSONObject(session.headers as Map<*, *>).toString()
            val result = proxy.invoke(null, params) as? Array<*>
            if (result == null || result.isEmpty()) {
                return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")
            }
            (result[0] as? Response)?.let { return it }
            val status = Response.Status.lookup((result[0] as Number).toInt()) ?: Response.Status.INTERNAL_ERROR
            val mime = result[1] as? String ?: "application/octet-stream"
            val stream = result[2] as? InputStream ?: ByteArrayInputStream(byteArrayOf())
            val headers = (result.getOrNull(3) as? Map<*, *>).orEmpty()
            val length = headers.entries.firstOrNull { (it.key as? String)?.equals("Content-Length", true) == true }
                ?.value?.toString()?.toLongOrNull()?.takeIf { it >= 0 }
            val response = if (length == null) newChunkedResponse(status, mime, stream)
                else newFixedLengthResponse(status, mime, stream, length)
            for ((name, value) in headers) {
                if (name is String && value is String && name.lowercase() !in setOf(
                        "content-length", "transfer-encoding", "connection",
                    )) response.addHeader(name, value)
            }
            response
        } catch (_: Exception) {
            newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "影视源代理请求失败")
        }
    }

    companion object {
        // Some plugins discover the host during init, before returning a media URL.
        fun open(loader: ClassLoader): SpiderProxy {
            for (port in 9978..9999) {
                try { return SpiderProxy(loader, port) }
                catch (_: java.net.BindException) { continue }
            }
            return SpiderProxy(loader, 0)
        }

        fun isLocalHost(host: String): Boolean {
            if (host in setOf("127.0.0.1", "localhost", "::1")) return true
            return runCatching {
                NetworkInterface.getNetworkInterfaces().toList().any { network ->
                    network.inetAddresses.toList().any { it.hostAddress == host }
                }
            }.getOrDefault(false)
        }
    }
}
