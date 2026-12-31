package dev.prologue

internal fun leaseRemaining(duration: Long, wall: Long, uptime: Long, now: Long, elapsed: Long): Long {
    if (duration !in 1..300_000 || wall !in 1..now || uptime !in 0..elapsed) return 0
    return (duration - maxOf(now - wall, elapsed - uptime)).coerceAtLeast(0)
}

// The directory can grant less than the normal 60 s refresh cadence.
// A short lease affects only when we ask again, never when access expires.
internal fun directoryRefreshDelayMs(remainingMs: Long, failed: Boolean): Long {
    if (failed) return if (remainingMs <= 0) 15_000L else (remainingMs / 2).coerceIn(5_000L, 15_000L)
    return (remainingMs / 2).coerceIn(500L, 60_000L)
}
