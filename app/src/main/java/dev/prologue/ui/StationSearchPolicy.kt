package dev.prologue.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Keep results already received if an alias or a slow provider later fails. */
internal data class StationSearchOutcome<T>(
    val matches: List<T>,
    val responded: Boolean,
    val incomplete: Boolean,
    val failureKind: String? = null,
    val attempted: Set<String> = emptySet(),
)

internal suspend fun <T> collectStationMatches(
    requests: List<String>,
    budgetMillis: Long,
    search: suspend (String) -> List<T>,
    satisfies: (T) -> Boolean,
    onMatches: suspend (List<T>) -> Unit,
    requestBudgetMillis: Long = budgetMillis,
): StationSearchOutcome<T> {
    val matches = mutableListOf<T>()
    var responded = false
    var failure: String? = null
    val attempted = mutableSetOf<String>()
    val completed = withTimeoutOrNull(budgetMillis) {
        for (request in requests) {
            attempted.add(request)
            val batch = try {
                withTimeoutOrNull(requestBudgetMillis) { search(request) } ?: run {
                    failure = failure ?: "timeout"
                    null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                failure = error.javaClass.simpleName
                null
            } ?: continue
            responded = true
            if (batch.isNotEmpty()) {
                matches += batch
                onMatches(matches.toList())
            }
            if (matches.any(satisfies)) break
        }
        true
    } == true
    return StationSearchOutcome(matches.toList(), responded, failure != null || !completed,
        if (!completed) "timeout" else failure, attempted)
}

// Give earlier stations one shared grace window. Late matches never replace playback.
internal suspend fun <S, T> kotlinx.coroutines.channels.ReceiveChannel<Pair<S, List<T>?>>.receiveInSourceOrder(
    order: List<Int>, index: (S) -> Int, alreadyOpened: Boolean, graceMs: Long = 1800L,
    score: (T) -> Int = { 0 }, bestScore: Int = 0,
    publish: suspend (S, List<T>?) -> Unit,
) {
    if (!alreadyOpened) {
        val pending = order.toMutableSet()
        val ready = sortedMapOf<Int, Pair<S, List<T>?>>()
        suspend fun accept(result: Pair<S, List<T>?>) {
            val id = index(result.first)
            pending.remove(id)
            if (result.second.isNullOrEmpty()) publish(result.first, result.second)
            else ready[id] = result
        }
        while (ready.isEmpty()) accept(receiveCatching().getOrNull() ?: return)
        fun orderedReady() = ready.values.sortedWith(
            compareByDescending<Pair<S, List<T>?>> { it.second.orEmpty().maxOf(score) }
                .thenBy { index(it.first) })
        withTimeoutOrNull(graceMs) {
            while (pending.isNotEmpty()) {
                val leading = orderedReady().first()
                val rank = leading.second.orEmpty().maxOf(score)
                if (rank >= bestScore && pending.none { it < index(leading.first) }) break
                accept(receiveCatching().getOrNull() ?: break)
            }
        }
        for ((site, hits) in orderedReady()) publish(site, hits)
    }
    for ((site, hits) in this) publish(site, hits)
}
