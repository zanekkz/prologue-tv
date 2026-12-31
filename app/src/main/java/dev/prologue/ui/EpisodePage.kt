package dev.prologue.ui

internal const val EpisodesPerPage = 24

/** All callbacks use absolute source indices. Page boundaries never depend on display labels. */
internal class EpisodePage(size: Int, requested: Int) {
    val last = (size - 1).coerceAtLeast(0) / EpisodesPerPage
    val index = requested.coerceIn(0, last)
    val start = index * EpisodesPerPage
    val end = minOf(size, start + EpisodesPerPage)
    val range = "${start + 1}–$end"
}
