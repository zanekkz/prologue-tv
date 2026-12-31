package dev.prologue

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class ThemeFile(val path: String, val digest: String, val bytes: Int, val width: Int, val height: Int)
internal data class ThemeAtlasBatch(val path: String, val start: Int, val count: Int, val columns: Int)
internal data class ThemeNavigation(
    val rect: IntArray,
    val fallback: String,
    val batches: List<ThemeAtlasBatch>,
    val frames: Int,
    val duration: Int,
    val randomInterval: IntRange?,
    val blend: Int,
    val fullBrand: Boolean,
)

internal class ThemePackage(
    val digest: String,
    val manifest: JSONObject,
    val files: List<ThemeFile>,
    val openingEnabled: Boolean = true,
    val navEnabled: Boolean = true,
) {
    val opening = manifest.getJSONObject("opening")
    val duration = opening.getInt("durationMs").also { require(it in 500..5000) }
    val nav = manifest.getJSONObject("nav").let { nav ->
        val atlas = nav.getJSONObject("atlas")
        val behavior = nav.getJSONObject("behavior")
        val anchor = nav.getJSONObject("anchor")
        val fullBrand = anchor.optBoolean("fullBrand", false)
        val rect = anchor.ints("relativePx", 4)
        require(rect[0] >= (if (fullBrand) -48 else 240) && rect[1] >= 0 && rect[2] > 0 && rect[3] > 0 &&
            rect[0] + rect[2] <= 490 && rect[1] + rect[3] <= 136)
        val fallback = nav.getString("fallback")
        val navFiles = files.filter { it.path.startsWith("assets/nav/") }.associateBy { it.path }
        require(navFiles.getValue(fallback).width == rect[2] && navFiles.getValue(fallback).height == rect[3])
        val duration = atlas.getInt("durationMs")
        val frames = atlas.getInt("frameCount")
        require(atlas.getInt("fps") == 30 && atlas.getString("frameOrder") == "row-major" &&
            frames in 1..240 && duration == (frames * 1000 + 29) / 30)
        var next = 0
        val batches = atlas.getJSONArray("frames").items(11).map { source ->
            val path = source.getString("asset")
            val start = source.getInt("start")
            val count = source.getInt("count")
            val columns = source.getInt("columns")
            val file = navFiles.getValue(path)
            require(start == next && count in 1..24 && columns in 1..12 &&
                file.width == columns * rect[2] && file.height % rect[3] == 0 &&
                file.height >= (count + columns - 1) / columns * rect[3])
            next += count
            ThemeAtlasBatch(path, start, count, columns)
        }
        require(next == frames && batches.map { it.path }.distinct().size == batches.size)
        require(behavior.getBoolean("pauseWhenHidden") && behavior.getBoolean("respectReducedMotion"))
        val interval = when (behavior.getString("mode")) {
            "random-trigger" -> {
                require(!atlas.getBoolean("loop"))
                val bounds = behavior.ints("triggerIntervalMs", 2)
                require(bounds[0] in 15000..30000 && bounds[1] in bounds[0]..30000)
                bounds[0]..bounds[1]
            }
            "continuous-seamless" -> {
                require(atlas.getBoolean("loop"))
                null
            }
            else -> error("Unknown built-in navigation timeline")
        }
        val blend = behavior.getInt("edgeBlendMs").also { require(it in 0..250 && (interval != null || it == 0)) }
        ThemeNavigation(rect, fallback, batches, frames, duration, interval, blend, fullBrand)
    }
}

internal class ThemeArtwork(val theme: ThemePackage, private val directory: File) {
    private val files = theme.files.associateBy { it.path }

    fun image(path: String, sampleSize: Int = 1): Bitmap? {
        val file = files[path] ?: return null
        return BitmapFactory.decodeFile(directory.resolve(file.digest).path, BitmapFactory.Options().apply {
            inSampleSize = sampleSize
        })
    }
}

internal fun JSONObject.ints(field: String, size: Int): IntArray {
    val values = getJSONArray(field)
    require(values.length() == size)
    return IntArray(size, values::getInt)
}

internal fun JSONArray.items(limit: Int): List<JSONObject> {
    require(length() in 1..limit)
    return List(length(), ::getJSONObject)
}

private val themePath = Regex("assets/(opening|nav)/[a-z0-9-]{1,60}\\.(png|jpg)")
private val themeHash = Regex("[a-f0-9]{64}")

internal fun readThemePackage(value: JSONObject, build: Int): ThemePackage {
    val digest = value.getString("digest")
    require(themeHash.matches(digest) && build in value.getInt("minBuild")..value.getInt("maxBuild"))
    val manifest = value.getJSONObject("manifest")
    require(manifest.getString("schema") == "prologue.theme.handoff.v1" &&
        manifest.ints("canvasPx", 2).contentEquals(intArrayOf(1920, 1080)) &&
        manifest.ints("logicalDp", 2).contentEquals(intArrayOf(960, 540)) &&
        manifest.getJSONObject("brand").getString("source") == "client-original-wordmark" &&
        !manifest.getJSONObject("brand").getBoolean("replace"))
    val files = manifest.getJSONArray("assets").items(24).map { item ->
        val file = ThemeFile(item.getString("path"), item.getString("sha256"), item.getInt("bytes"),
            item.getInt("width"), item.getInt("height"))
        require(themePath.matches(file.path) && themeHash.matches(file.digest) &&
            file.bytes in 1..(512 * 1024) && file.width in 1..1920 && file.height in 1..1080)
        file
    }
    require(files.distinctBy { it.path }.size == files.size && files.sumOf { it.bytes } <= 5 * 1024 * 1024)
    for (group in files.groupBy { it.path.substringBeforeLast('/') }.values) {
        require(group.size <= 12 && group.sumOf { it.bytes } <= 3 * 1024 * 1024)
    }
    return ThemePackage(digest, manifest, files, value.optBoolean("opening", true), value.optBoolean("nav", true)).also { require(!it.nav.fullBrand || build >= 28) }
}
