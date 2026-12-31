package dev.prologue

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

/**
 * Search/detail probes own their adapter and never access the playback adapter.
 * A plugin can ignore cancellation; keep that worker quarantined while allowing
 * the caller's deadline to release the search slot. Bound the physical workers
 * and queue so a misbehaving provider cannot create unbounded background work.
 */
private val probeExecutor = java.util.concurrent.ThreadPoolExecutor(
    6, 6, 30L, java.util.concurrent.TimeUnit.SECONDS,
    java.util.concurrent.ArrayBlockingQueue<Runnable>(24),
    java.util.concurrent.ThreadFactory { job -> Thread(job, "PrologueStationProbe").apply { isDaemon = true } },
).apply { allowCoreThreadTimeOut(true) }
private val runningProbeSites = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

internal suspend fun <T> runIsolatedSourceProbe(site: String, block: () -> T): T =
    suspendCancellableCoroutine { continuation ->
        val request = SourceRequest()
        val task = java.util.concurrent.FutureTask<Unit> {
            if (!runningProbeSites.add(site)) {
                continuation.resumeWith(Result.failure(IllegalStateException("Station probe is still running")))
                return@FutureTask
            }
            val result = try { Result.success(request.run { block() }) }
            catch (error: Exception) { Result.failure(error) }
            catch (error: LinkageError) { Result.failure(IllegalStateException("影视源组件不兼容", error)) }
            finally { runningProbeSites.remove(site) }
            if (continuation.isActive) continuation.resumeWith(result)
        }
        continuation.invokeOnCancellation {
            request.cancel()
            task.cancel(true)
            probeExecutor.remove(task)
        }
        try {
            if (continuation.isActive) probeExecutor.execute(task)
        } catch (error: java.util.concurrent.RejectedExecutionException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(error))
        }
    }
