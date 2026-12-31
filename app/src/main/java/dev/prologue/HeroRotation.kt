package dev.prologue

import kotlin.math.roundToInt
import kotlin.random.Random

internal val HeroCounts = listOf(8, 12, 16, 20, 24)
internal const val DefaultHeroCount = 12
internal const val HeroRefreshWindowMs = 4 * 60 * 60_000L

internal data class HeroCandidate<T>(
    val work: T,
    val id: String,
    val kind: String,
    val language: String,
    val quality: Double,
)

internal fun <T> rotateHeroes(
    candidates: List<HeroCandidate<T>>,
    count: Int,
    window: Long,
    previousOrder: List<String>,
    recent: Set<String>,
): List<HeroCandidate<T>> {
    if (candidates.isEmpty() || count <= 0) return emptyList()
    val ranked = candidates.sortedWith(compareByDescending<HeroCandidate<T>> {
        it.quality + Random(window * 1_000_003 + it.id.hashCode()).nextDouble() -
            if (it.id in recent) .5 else 0.0
    }.thenBy { it.id })
    val size = count.coerceAtMost(ranked.size)
    val qualityFloor = candidates.map { it.quality }.sortedDescending()[size - 1] - 2.0
    val eligible = ranked.filter { it.quality >= qualityFloor }
    val previous = previousOrder.toSet()
    // Keep the quality floor for repeat slots. It must not exclude every new work.
    val newcomers = ranked.filterNot { it.id in previous }
        .sortedBy { it.id in recent }
    val first = if (previous.isNotEmpty()) newcomers.firstOrNull() else null
    val selected = mutableListOf(first ?: eligible.firstOrNull { it.id != previousOrder.firstOrNull() } ?: ranked.first())
    fun hasRoom(candidate: HeroCandidate<T>): Boolean =
        selected.count { it.kind == candidate.kind } < (size * .65).roundToInt() &&
            selected.count { it.language == candidate.language } < (size * .5).roundToInt()

    val newTarget = minOf(newcomers.size, (size * .6).roundToInt().coerceAtLeast(1))
    while (previous.isNotEmpty() && selected.count { it.id !in previous } < newTarget) {
        val available = newcomers.filterNot(selected::contains)
        val next = available.firstOrNull { it.id !in recent && hasRoom(it) }
            ?: available.firstOrNull { it.id !in recent }
            ?: available.firstOrNull(::hasRoom) ?: available.firstOrNull() ?: break
        selected += next
    }
    val regional = setOf("zh", "ko", "ja")
    for (candidate in eligible) {
        if (selected.size >= size || selected.count { it.language in regional } >= 2) break
        if (candidate !in selected && candidate.language in regional && selected.none { it.language == candidate.language } && hasRoom(candidate)) {
            selected += candidate
        }
    }

    while (selected.size < size) {
        val remaining = eligible.filterNot(selected::contains)
        val next = remaining.firstOrNull(::hasRoom) ?: remaining.firstOrNull() ?: break
        selected += next
    }
    return selected
}


// Only commit a new window after a replacement has actually produced a usable image.
internal suspend fun <T> preparedHeroes(
    ranked: List<T>, pool: List<T>, previous: Set<String>, id: (T) -> String,
    offset: Int = 0, prepare: suspend (T) -> Boolean,
): List<T>? {
    if (ranked.isEmpty()) return null
    val options = (ranked + pool).distinctBy(id).filterNot { id(it) in previous }
    if (options.isEmpty()) return null
    val first = (0 until minOf(6, options.size)).map { options[(offset + it) % options.size] }
        .firstOrNull { prepare(it) } ?: return null
    return (listOf(first) + ranked.filterNot { id(it) == id(first) }).take(ranked.size)
}
