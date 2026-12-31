package dev.prologue

/** Pure time and revision rules shared by the on-device repository and regression probes. */
internal object OperationsSchedulePolicy {
    fun acceptsGeneration(seen: Long, knownNext: Long?, incoming: Long, incomingNext: Long?, active: Long): Boolean {
        if (incoming < seen) return false
        // A same-generation manifest can lag readiness, not revoke it.
        return incoming > seen || knownNext == null || incomingNext == knownNext || active >= knownNext
    }

    fun hideSuperseded(currentRevision: Long?, nextRevision: Long?, nextAt: Long?, now: Long): Boolean =
        nextRevision!=null && nextAt!=null && now>=nextAt && nextRevision>(currentRevision ?: 0L)

    fun select(currentRevision: Long?, nextRevision: Long?, nextAt: Long?, now: Long): Boolean =
        nextRevision != null && nextAt != null && now >= nextAt && nextRevision >= (currentRevision ?: 0L)
}
