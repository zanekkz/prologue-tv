package dev.prologue.v2.ui

import android.os.Build
import android.os.Trace
import android.util.Log
import java.util.concurrent.atomic.AtomicInteger

private val motionCookies = AtomicInteger()

internal suspend fun traceMotion(name: String, run: suspend () -> Unit) {
    val cookie = motionCookies.incrementAndGet()
    val supported = Build.VERSION.SDK_INT >= 29
    if (supported) Trace.beginAsyncSection("PROLOGUE motion $name", cookie)
    Log.i("V2MotionTrace", "$name $cookie start ${System.nanoTime()}")
    try {
        run()
    } finally {
        Log.i("V2MotionTrace", "$name $cookie end ${System.nanoTime()}")
        if (supported) Trace.endAsyncSection("PROLOGUE motion $name", cookie)
    }
}
