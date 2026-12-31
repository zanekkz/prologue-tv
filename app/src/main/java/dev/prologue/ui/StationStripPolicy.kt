package dev.prologue.ui

/** Reserve the More Sources button first; never make it the end of a scroll list. */
internal fun visibleStationStrip(widths: List<Int>, available: Int, gap: Int, selected: Int, focused: Int,
    limit: Int = 4): List<Int> {
    if (available <= 0 || limit <= 0) return emptyList()
    val shown = mutableSetOf<Int>()
    var used = 0
    val priority = (listOf(focused, selected) + widths.indices).distinct()
    for (index in priority) {
        if (index !in widths.indices || shown.size >= limit) continue
        val width = widths[index].coerceAtLeast(1)
        val next = used + width + if (shown.isEmpty()) 0 else gap
        if (next <= available) {
            shown.add(index)
            used = next
        }
    }
    return shown.sorted()
}
