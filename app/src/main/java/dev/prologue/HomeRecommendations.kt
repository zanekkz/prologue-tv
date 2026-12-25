package dev.prologue

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ln

internal data class HomeRecommendations(
    val trending: List<TmdbWork> = emptyList(),
    val recent: List<TmdbWork> = emptyList(),
    val rated: List<TmdbWork> = emptyList(),
    val tv: List<TmdbWork> = emptyList(),
) {
    val isEmpty get() = trending.isEmpty() && recent.isEmpty() && rated.isEmpty() && tv.isEmpty()
}

internal data class HomeDates(val today: String, val recentStart: String)

internal fun homeDates(now: Long = System.currentTimeMillis()): HomeDates {
    val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { isLenient = false }
    val calendar = Calendar.getInstance().apply { timeInMillis = now }
    val today = format.format(calendar.time)
    calendar.add(Calendar.DAY_OF_YEAR, -60)
    return HomeDates(today, format.format(calendar.time))
}

private val releaseDate = Regex("""\d{4}-\d{2}-\d{2}""")

private val dateParser = ThreadLocal<SimpleDateFormat>()

private fun dayMillis(date: String): Long? {
    if (!releaseDate.matches(date)) return null
    val format = dateParser.get() ?: SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
        dateParser.set(this)
    }
    return runCatching { format.parse(date)?.time }.getOrNull()
}

internal fun TmdbWork.homeEligible(today: String): Boolean =
    film.title.isNotBlank() && film.title != "null" && film.summary.isNotBlank() && film.summary != "null" &&
        poster != null && date <= today && dayMillis(date) != null

internal fun TmdbWork.homeScore(today: String): Double {
    val age = ((dayMillis(today) ?: 0) - (dayMillis(date) ?: 0)) / 86_400_000L
    val recent = (1.0 - age.coerceIn(0, 365) / 365.0) * 1.5
    val evidence = votes.coerceAtLeast(0)
    val rating = score.takeIf { it.isFinite() && it in 0.0..10.0 } ?: 0.0
    val adjustedRating = (rating * evidence + 6.5 * 80) / (evidence + 80.0)
    val heat = popularity.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    return ln(1.0 + heat) * .65 + adjustedRating * .85 + ln(1.0 + evidence) * .19 + recent
}

internal fun curateHome(input: HomeRecommendations, dates: HomeDates, weekly: List<TmdbWork>): HomeRecommendations {
    val seen = mutableSetOf<TmdbId>()
    fun row(works: List<TmdbWork>, mixedKinds: Boolean = false, highRated: Boolean = false, limit: Int = 24): List<TmdbWork> {
        val scored = works.asSequence().filter { it.id !in seen && it.homeEligible(dates.today) }
            .distinctBy { it.id }
            .map { work ->
                val extra = if (highRated) work.score * 1.2 else 0.0
                work to work.homeScore(dates.today) + extra
            }.sortedWith(compareByDescending<Pair<TmdbWork, Double>> { it.second }
                .thenByDescending { it.first.date }.thenBy { it.first.film.id })
            .map { it.first }.toList()
        val choices = listOf<(TmdbWork) -> Boolean>(
            { it.originalLanguage in setOf("zh", "cn") },
            { it.originalLanguage == "ko" },
            { it.originalLanguage == "ja" },
            { 16 in it.genres },
        ) + if (mixedKinds) listOf({ work: TmdbWork -> work.id.kind == "movie" },
            { work: TmdbWork -> work.id.kind == "tv" }) else emptyList()
        val selected = scored.take(minOf(2, limit)).toMutableList()
        for (group in choices) {
            if (selected.size < limit && selected.none(group)) scored.firstOrNull(group)?.let { selected += it }
        }
        selected += scored.filterNot(selected::contains).take(limit - selected.size)
        seen += selected.map { it.id }
        return selected
    }

    // Keep this week's trends visible even when the same works qualify for other shelves.
    val featured = row(weekly, mixedKinds = true, limit = 6)
    val recent = row(input.recent.filter { it.date >= dates.recentStart }, mixedKinds = true)
    val rated = row(input.rated.filter { it.id.kind == "movie" && it.score >= 7.5 && it.votes >= 150 }, highRated = true)
    val tv = row(input.tv.filter { it.id.kind == "tv" })
    val trending = featured + row(input.trending, mixedKinds = true, limit = 24 - featured.size)
    return HomeRecommendations(trending, recent, rated, tv)
}

// Source update timestamps are not release dates. Only trust an unambiguous date/year.
internal fun dev.prologue.model.Film.upcoming(today: String): Boolean {
    val date = premiere.orEmpty()
    if (dayMillis(date) != null) return date > today
    return year.length == 4 && (year.toIntOrNull() ?: 0) in (today.take(4).toInt() + 1)..2100
}

internal fun TmdbWork.displayRating(): String? = film.rating.takeIf {
    votes > 0 && it.toDoubleOrNull()?.let { number -> number > 0 && number <= 10 } == true
}
