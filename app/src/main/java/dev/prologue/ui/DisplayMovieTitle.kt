package dev.prologue.ui

/** A cached original must not mask a localized title already supplied by the list. */
internal fun displayMovieTitle(metadata: String?, listing: String, original: String?): String {
    val title = metadata.orEmpty().trim()
    val local = listing.trim()
    val native = original.orEmpty().trim()
    fun chinese(value: String) = value.any { it in '\u3400'..'\u9fff' } &&
        value.none { it in '\u3040'..'\u30ff' }
    return when {
        title.isNotEmpty() && title != native && chinese(title) -> title
        local.isNotEmpty() && local != native && chinese(local) -> local
        title.isNotEmpty() && title != native -> title
        local.isNotEmpty() -> local
        else -> native.ifEmpty { title }
    }
}
