package dev.prologue

import android.icu.text.Transliterator
import android.os.Build
import java.text.Normalizer
import java.util.Locale

internal val matchYear = Regex("(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])")
private const val editionLabel =
    "4K|8K|720P|1080P|2160P|HD|UHD|HDR10(?:\\+)?|HDR|杜比视界|杜比視界|真彩|臻彩|" +
        "原声版?|原聲版?|国语版?|國語版?|粤语版?|粵語版?|英语版?|英語版?|普通话版?|普通話版?|中字"
private val releaseSuffix = Regex(
    """(?:\s*[\[(（【]\s*(?:19[0-9]{2}|20[0-9]{2}|$editionLabel)\s*[\])）】]|[\s–—-]+(?:$editionLabel))\s*$""",
    RegexOption.IGNORE_CASE,
)
private val yearSuffix = Regex("""[（(【\[]\s*((?:19|20)[0-9]{2})\s*[）)】\]]\s*$""")
private val seasonSuffix = Regex(
    """(?:\s*[-–—:：]?\s*[（(]?\s*第\s*([0-9一二三四五六七八九十两兩]+)\s*季|(?:[\s（(–—-]+|(?<=[\u3400-\u9fff]))(?:season\s*|s)([0-9]+))\s*[）)]?$""",
    RegexOption.IGNORE_CASE,
)

internal data class MatchTitle(val base: String, val season: Int?, val taggedYear: Int?) {
    val key by lazy(LazyThreadSafetyMode.NONE) { matchTitleKey(base) }
}

internal fun parseMatchTitle(title: String): MatchTitle {
    var base = Normalizer.normalize(title.trim(), Normalizer.Form.NFKC)
    var year: Int? = null
    while (true) {
        val suffix = releaseSuffix.find(base) ?: break
        if (year == null) year = yearSuffix.find(base)?.groupValues?.get(1)?.toIntOrNull()
        val prefix = base.substring(0, suffix.range.first).trim()
        if (prefix.isEmpty()) break
        base = prefix
    }
    val suffix = seasonSuffix.find(base)
    val season = suffix?.let {
        val number = it.groupValues[1].ifBlank { it.groupValues[2] }
        number.toIntOrNull() ?: chineseSeason(number)
    }
    if (suffix != null && season != null) base = base.substring(0, suffix.range.first).trim()
    return MatchTitle(base, season, year)
}

internal fun chineseSeason(number: String): Int? {
    val digits = "一二三四五六七八九"
    fun digit(value: String): Int? = when (value) {
        "两", "兩" -> 2
        else -> value.singleOrNull()?.let(digits::indexOf)?.takeIf { it >= 0 }?.plus(1)
    }
    if ('十' !in number) return digit(number)
    val parts = number.split('十')
    if (parts.size != 2) return null
    val tens = if (parts[0].isEmpty()) 1 else digit(parts[0]) ?: return null
    val units = if (parts[1].isEmpty()) 0 else digit(parts[1]) ?: return null
    return 10 * tens + units
}

internal fun simplifiedTitle(title: String): String =
    if (Build.VERSION.SDK_INT >= 29 && title.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }) {
        ChineseTitleTransliteration.convert(title)
    } else title

@androidx.annotation.RequiresApi(29)
private object ChineseTitleTransliteration {
    private val converter by lazy { Transliterator.getInstance("Traditional-Simplified") }
    @Synchronized fun convert(title: String): String = converter.transliterate(title)
}

internal fun matchTitleKey(title: String): String =
    Normalizer.normalize(simplifiedTitle(Normalizer.normalize(title, Normalizer.Form.NFKC)), Normalizer.Form.NFD)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

/** Shared title relevance for typed search and automatic discovery. */
internal fun titleMatchScore(candidate: String, names: Set<String>): Int =
    names.filter(String::isNotBlank).maxOfOrNull { name ->
        when {
            candidate == name -> 100
            candidate.startsWith(name) -> 65
            name in candidate -> 45
            else -> 0
        }
    } ?: 0
