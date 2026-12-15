package dev.prologue.ui

import android.os.Build
import android.os.Trace
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

private val motionCookies = AtomicInteger()

internal suspend fun traceMotion(name: String, run: suspend () -> Unit) {
    val cookie = motionCookies.incrementAndGet()
    if (Build.VERSION.SDK_INT >= 29) Trace.beginAsyncSection("PROLOGUE motion $name", cookie)
    Log.i("PrologueMotionTrace", "$name $cookie start ${System.nanoTime()}")
    try {
        run()
    } finally {
        Log.i("PrologueMotionTrace", "$name $cookie end ${System.nanoTime()}")
        if (Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection("PROLOGUE motion $name", cookie)
    }
}
