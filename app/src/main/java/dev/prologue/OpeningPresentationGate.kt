package dev.prologue

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Compose cannot cover a system Toast. Delay only callbacks into third-party
 * Spider code until the opening is gone; downloading, validation and cached
 * browsing data can continue beneath the cover.
 */
internal object OpeningPresentationGate {
    private class Opening(val owner: Any) {
        val finished = CountDownLatch(1)
    }
    private val current = AtomicReference<Opening?>(null)

    val isActive: Boolean get() = current.get() != null

    fun begin(owner: Any) {
        current.getAndSet(Opening(owner))?.finished?.countDown()
    }

    fun finish(owner: Any) {
        val opening = current.get() ?: return
        if (opening.owner === owner && current.compareAndSet(opening, null)) opening.finished.countDown()
    }

    fun awaitPlugin(cancelCheck: () -> Unit) {
        while (true) {
            cancelCheck()
            val opening = current.get() ?: return
            opening.finished.await(40, TimeUnit.MILLISECONDS)
        }
    }
}
