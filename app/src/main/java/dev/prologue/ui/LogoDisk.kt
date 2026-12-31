package dev.prologue.ui

import dev.prologue.TmdbId
import java.io.File

/** One selected TMDB wordmark per work, independent of the poster HTTP cache. */
internal class LogoDisk(private val dir: File, private val budget: Long = 16L * 1024 * 1024) {
    private fun prefix(id: TmdbId) = "${id.kind}-${id.id}-"
    private val validPath = Regex("/[A-Za-z0-9_.-]{1,160}\\.png")
    private val maxFile = 1024L * 1024
    @Synchronized fun read(id: TmdbId): Pair<String, ByteArray>? = runCatching {
        val key = prefix(id)
        val file = dir.listFiles()?.filter { it.name.startsWith(key) && it.name.endsWith(".png") }
            ?.maxByOrNull(File::lastModified) ?: return null
        val path = "/" + file.name.removePrefix(key)
        if (!validPath.matches(path) || file.length() !in 1..maxFile) return null
        val bytes = file.readBytes()
        file.setLastModified(System.currentTimeMillis())
        path to bytes
    }.getOrNull()

    @Synchronized fun put(id: TmdbId, path: String, bytes: ByteArray) {
        if (id.kind !in listOf("tv", "movie") || id.id <= 0 || !validPath.matches(path) ||
            bytes.size.toLong() !in 1..minOf(budget, maxFile)) return
        runCatching {
            dir.mkdirs()
            val key = prefix(id)
            val file = File(dir, key + path.drop(1))
            val tmp = File.createTempFile("logo", ".tmp", dir)
            try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) return
            } finally { tmp.delete() }
            var used = file.length()
            var kept = 1
            dir.listFiles().orEmpty().filterNot { it == file }.sortedByDescending(File::lastModified).forEach {
                if (it.name.startsWith(key) || it.extension != "png" || kept >= 160 || used + it.length() > budget)
                    it.delete()
                else { used += it.length(); kept++ }
            }
        }
    }
    @Synchronized fun bytes() = dir.listFiles().orEmpty().sumOf { it.length() }
    @Synchronized fun clear() { check(!dir.exists() || dir.deleteRecursively()) }
}
