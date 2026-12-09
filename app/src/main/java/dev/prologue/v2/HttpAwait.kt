package dev.prologue.v2

import com.github.catvod.net.SourceRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume

internal suspend fun <T> Call.readOrNull(
    includeHttpErrors: Boolean = false,
    read: (Response) -> T?,
): T? =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resume(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = response.use {
                    if (continuation.isActive && (it.isSuccessful || includeHttpErrors)) {
                        try { read(it) } catch (_: Exception) { null }
                    } else null
                }
                continuation.resume(result)
            }
        })
    }

/** Cancel host HTTP immediately, but keep the caller's lock until synchronous source code unwinds. */
internal suspend fun <T> runSourceRequest(block: () -> T): T = coroutineScope {
    suspendCancellableCoroutine { continuation ->
        val request = SourceRequest()
        continuation.invokeOnCancellation { request.cancel() }
        launch(Dispatchers.IO) {
            try {
                continuation.resume(request.run { block() })
            } catch (error: Exception) {
                continuation.resumeWith(Result.failure(error))
            } catch (error: LinkageError) {
                continuation.resumeWith(Result.failure(IllegalStateException("影视源组件不兼容", error)))
            }
        }
    }
}
