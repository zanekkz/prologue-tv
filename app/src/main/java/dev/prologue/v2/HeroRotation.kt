package dev.prologue.v2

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
    if (candidates.isEmpty()) return emptyList()
    val ranked = candidates.sortedWith(compareByDescending<HeroCandidate<T>> {
        it.quality + Random(window * 1_000_003 + it.id.hashCode()).nextDouble() -
            if (it.id in recent) .5 else 0.0
    }.thenBy { it.id })
    val size = count.coerceAtMost(ranked.size)
    val qualityFloor = candidates.map { it.quality }.sortedDescending()[size - 1] - 2.0
    val eligible = ranked.filter { it.quality >= qualityFloor }
    val previous = previousOrder.toSet()
    val first = eligible.firstOrNull {
        it.id != previousOrder.firstOrNull() && it.quality >= ranked.first().quality - 2.0
    } ?: ranked.first()
    val selected = mutableListOf(first)
    fun hasRoom(candidate: HeroCandidate<T>): Boolean =
        selected.count { it.kind == candidate.kind } < (size * .65).roundToInt() &&
            selected.count { it.language == candidate.language } < (size * .5).roundToInt()

    val regional = setOf("zh", "ko", "ja")
    for (candidate in eligible) {
        if (selected.size >= size || selected.count { it.language in regional } >= 2) break
        if (candidate !in selected && candidate.language in regional && selected.none { it.language == candidate.language } && hasRoom(candidate)) {
            selected += candidate
        }
    }

    val newTarget = (size * .6).roundToInt()
    while (selected.size < size) {
        val preferNew = selected.count { it.id !in previous } < newTarget
        val remaining = eligible.filterNot(selected::contains)
        val next = remaining.firstOrNull { hasRoom(it) && (it.id !in previous) == preferNew }
            ?: remaining.firstOrNull { (it.id !in previous) == preferNew }
            ?: remaining.firstOrNull(::hasRoom)
            ?: remaining.firstOrNull()
            ?: break
        selected += next
    }
    return selected
}
