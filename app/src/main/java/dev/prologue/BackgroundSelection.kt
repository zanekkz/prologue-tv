package dev.prologue

internal data class BackgroundEntry(val name: String, val digest: String, val isDefault: Boolean = false)

internal data class BackgroundSelection(
    val choice: String,
    val useActivity: Boolean,
    val permanent: BackgroundEntry?,
)

internal fun resolveBackgroundSelection(
    requested: String,
    previousOrdinary: String,
    activity: String?,
    permanent: List<BackgroundEntry>,
): BackgroundSelection {
    if (activity != null && requested == activity) return BackgroundSelection(activity, true, null)
    val ordinary = if (requested.startsWith("holiday:")) previousOrdinary else requested
    if (ordinary == "auto") {
        val useActivity = activity != null
        return BackgroundSelection("auto", useActivity,
            if (useActivity) null else permanent.firstOrNull(BackgroundEntry::isDefault))
    }
    val selected = permanent.firstOrNull { ordinary == "asset:" + it.digest }
    return BackgroundSelection(if (selected != null) ordinary else "black", false, selected)
}
