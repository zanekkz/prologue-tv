package dev.prologue.ui

import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale

private val labelSpacing = Regex("""[\s\p{Z}\p{Cc}]+""")
private val bidiControls = Regex("""[\u061C\u200E\u200F\u202A-\u202E\u2066-\u2069]""")
private val mediaExtension = Regex("""\.(?:mkv|mp4|mov|avi|m4v|webm|wmv|flv|rmvb|ts|m2ts|mpg|mpeg|m3u8|iso|strm)$""", RegexOption.IGNORE_CASE)
private val mediaSize = Regex("""^[\[【]\s*\d+(?:\.\d+)?\s*(?:[KMGT]i?B)\s*[\]】]""", RegexOption.IGNORE_CASE)
private val releaseMarker = Regex(
    """(?:^|[\s._\[\]()\-])(?:[48]k|\d{3,4}p|web[ ._-]?(?:dl|rip)|blu[ ._-]?ray|remux|[hx][ ._-]?26[45]|hevc|av1|hdr10\+?|dolby[ ._-]?vision|aac|dts(?:-hd)?|atmos)(?=$|[\s._\[\]()\-])""",
    RegexOption.IGNORE_CASE,
)
private val address = Regex("""^(?:[a-z][a-z0-9+.-]*://|magnet:)""", RegexOption.IGNORE_CASE)
private val chineseEpisode = Regex("""第\s*([零〇一二两三四五六七八九十百千\d]{1,5})\s*[集话話]""")
private val taggedEpisode = Regex("""(?<![\p{L}\d])(?:s\d{1,2}[ ._-]*)?(?:episode|ep|e)[ ._-]*(\d{1,4})(?![\p{L}\d])""", RegexOption.IGNORE_CASE)
private val episodeRangeTail = Regex("""^\s*[-–—~～至]\s*(?:第|\d|E[P]?\d)""", RegexOption.IGNORE_CASE)
private val comparisonNoise = Regex("""[^\p{L}\p{N}]""")

/** Label for the playback overlay only. The original line and episode remain untouched. */
internal fun playerResourceLabel(line: String?, episode: String?, title: String, fallbackEpisode: Int?): String {
    val route = line.orEmpty().displayText().takeUnless { it.isBlank() || address.containsMatchIn(it) }
    val original = episode.orEmpty().displayText()
    val basename = original.substringAfterLast('/').substringAfterLast('\\')
    val normalized = Normalizer.normalize(basename, Normalizer.Form.NFKC)
    val filename = basename != original || mediaExtension.containsMatchIn(normalized) ||
        mediaSize.containsMatchIn(normalized) || releaseMarker.containsMatchIn(normalized)
    val episodeLabel = when {
        original.isBlank() || address.containsMatchIn(original) -> null
        filename -> {
            // In a resource filename, keep only an explicit episode marker. The rest can
            // contain another title, release tags, or details already shown as player badges.
            val stem = normalized.replace(mediaExtension, "")
            val chinese = chineseEpisode.find(stem)?.takeUnless {
                episodeRangeTail.containsMatchIn(stem.substring(it.range.last + 1))
            }
            chinese?.let { "第 ${it.groupValues[1]} 集" }
                ?: taggedEpisode.find(stem)?.takeUnless {
                    episodeRangeTail.containsMatchIn(stem.substring(it.range.last + 1))
                }?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { "第 $it 集" }
        }
        else -> original
    }?.takeUnless { comparableLabel(it) == comparableLabel(title) }
        ?: fallbackEpisode?.let { "第 $it 集" }

    return listOfNotNull(route, episodeLabel).distinctBy(::comparableLabel)
        .joinToString(" · ") { it.shortOverlayLabel() }
}

private fun String.displayText() = replace(bidiControls, "").replace(labelSpacing, " ").trim()

private fun comparableLabel(label: String) =
    Normalizer.normalize(label, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(comparisonNoise, "")

private fun String.shortOverlayLabel(): String {
    val boundary = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(this@shortOverlayLabel) }
    var end = boundary.first()
    repeat(20) {
        end = boundary.next()
        if (end == BreakIterator.DONE) return this
    }
    return if (end == length) this else substring(0, end).trimEnd() + "…"
}
