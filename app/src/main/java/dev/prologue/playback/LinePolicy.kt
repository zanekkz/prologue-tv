package dev.prologue.playback

/** Session-local estimates. Never store URLs, episode IDs or account data. */
internal class LinePolicy {
    private data class Sample(
        var successes: Double = 0.0, var failures: Double = 0.0,
        var delay: Double = 0.0, var stalls: Double = 0.0, var width: Int = 0,
    )
    private val samples = object : LinkedHashMap<Pair<String, String>, Sample>(128, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, String>, Sample>) = size > 128
    }

    @Synchronized fun record(key: Pair<String, String>, firstMs: Long?, width: Int = 0) {
        val s = samples.getOrPut(key) { Sample() }
        s.successes *= .85
        s.failures *= .85
        s.delay *= .85
        if (firstMs == null) s.failures++ else {
            s.successes++
            s.delay += firstMs.coerceIn(0, 60000)
            if (width > 0) s.width = width
        }
    }

    @Synchronized fun quality(key: Pair<String, String>, played: Long, buffered: Long, count: Int) {
        if (played < 5000 && buffered < 1000) return
        val s = samples[key] ?: return
        val ratio = buffered.toDouble() / (played + buffered).coerceAtLeast(1)
        s.stalls = .55 * s.stalls + .45 * (ratio + count.coerceIn(0, 5) * .04)
    }

    @Synchronized fun proven(key: Pair<String, String>): Boolean {
        val s = samples[key] ?: return false
        return s.successes > s.failures && s.width >= 1920 && s.stalls < .25
    }

    // Rank reliability first, then resolution, then latency and rebuffering within a tier.
    @Synchronized fun rank(key: Pair<String, String>): Double {
        val s = samples[key]
        val width = s?.width ?: 0
        val name = key.second.uppercase()
        val tier = when {
            width >= 3840 -> 0
            width >= 1920 -> 1
            width > 0 -> 3
            "2160" in name || "4K" in name -> 0
            "1080" in name || "FHD" in name -> 1
            "720" in name || "480" in name -> 3
            else -> 2
        }
        val wins = s?.successes ?: 0.0
        val losses = s?.failures ?: 0.0
        val reliability = (wins + 2) / (wins + losses + 3)
        val ms = if (wins > 0) s!!.delay / wins else 8000.0
        return (if (reliability < .5 || wins == 0.0 && losses > 0) 1000 else 0) +
            tier * 100 + (1 - reliability) * 40 + ms.coerceAtMost(30000.0) / 1500 + (s?.stalls ?: 0.0) * 30
    }
}

internal fun bilingualLabel(label: String?) = label != null &&
    Regex("双语|雙語|中英|英中|简英|繁英|簡英|bilingual|dual[ _-]?lang|(?:zh|chi)[+& /_-]+en", RegexOption.IGNORE_CASE).containsMatchIn(label)

internal fun chineseTrack(language: String?, label: String?): Boolean {
    val tag = language.orEmpty().lowercase().replace('_','-').substringBefore('-')
    return tag in setOf("zh","chi","zho","cmn") ||
        (tag in setOf("", "und") && Regex("中文|简体|簡體|繁体|繁體|Chinese", RegexOption.IGNORE_CASE).containsMatchIn(label.orEmpty()))
}

internal fun sameEpisodeOrder(original: List<String>, alternate: List<String>, index: Int): Boolean {
    val title = original.getOrNull(index)?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    if (original.size != alternate.size || original.count { it.trim() == title } != 1) return false
    return original.indices.all { original[it].trim() == alternate[it].trim() }
}

internal fun previewLimit(kind: String?) = when (kind) {
    "movie" -> 3
    "tv" -> 2
    else -> 1
}

internal fun seekDestination(base: Long, delta: Long, duration: Long): Long =
    (base + delta).coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE)

internal fun skipStartupRetry(rendered: Boolean, status: Int?): Boolean =
    !rendered && when (status) {
        400, 401, 403, 404, 410, 413, 429 -> true
        else -> false
    }

// Compare identifiers only within one verified work/season. EP01, 01 and 第1集 are
// equivalent. Do not strip ranges, season prefixes, recaps or part numbers.
private val numberedEpisode = Regex("""(?:第\s*)?0*([1-9]\d{0,3})\s*[集话話]?|(?:ep|episode)\s*0*([1-9]\d{0,3})""", RegexOption.IGNORE_CASE)

private fun episodeKey(label: String): String? {
    val title = java.text.Normalizer.normalize(label, java.text.Normalizer.Form.NFKC).trim()
    if (title.isEmpty()) return null
    val match = numberedEpisode.matchEntire(title) ?: return "title:$title"
    return "number:" + match.groupValues.drop(1).first(String::isNotEmpty)
}

internal fun equivalentEpisode(
    from: List<String>, to: List<String>, current: Int, movie: Boolean,
): Int? {
    if (current !in from.indices) return null
    if (movie && from.size == 1 && to.size == 1) {
        val sample = Regex("预告|預告|花絮|片段|trailer|sample", RegexOption.IGNORE_CASE)
        if (sample.containsMatchIn(from[0]) || sample.containsMatchIn(to[0])) return null
        return 0
    }
    val key = episodeKey(from[current]) ?: return null
    if (from.count { episodeKey(it) == key } != 1) return null
    return to.indices.singleOrNull { episodeKey(to[it]) == key }
}
