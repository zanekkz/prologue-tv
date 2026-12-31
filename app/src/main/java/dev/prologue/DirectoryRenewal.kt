package dev.prologue

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

// Called from the foreground effect and manual actions on the same UI dispatcher.
internal class DirectoryRenewal {
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private var pending: CompletableDeferred<Boolean>? = null

    suspend fun check(manual: Boolean, refresh: suspend () -> Unit) {
        // A cancelled foreground effect can still be finishing synchronous I/O.
        // Join it on resume, but only reuse a check that actually completed.
        while (true) {
            val previous = pending ?: break
            if (manual || previous.await()) return
        }
        val result = CompletableDeferred<Boolean>()
        pending = result
        var completed = false
        try {
            refresh()
            completed = true
        } finally {
            pending = null
            result.complete(completed)
            if (manual) changed.trySend(Unit)
        }
    }

    suspend fun foreground(failed: () -> Boolean, refresh: suspend () -> Unit) {
        while (true) {
            check(false, refresh)
            // A manual refresh can shorten the lease. Recompute the deadline without
            // fetching a second time.
            while (true) {
                val waitMs = directoryRefreshDelayMs(OfficialSourceLease.remainingMs(), failed())
                withTimeoutOrNull(waitMs) { changed.receive() } ?: break
            }
        }
    }
}
