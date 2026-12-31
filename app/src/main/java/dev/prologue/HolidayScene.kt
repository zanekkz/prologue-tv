package dev.prologue

import org.json.JSONObject

internal data class HolidayAsset(val digest: String, val size: Int, val path: String)
internal enum class HolidayMotion { Static, Sway, Hop, Frames, Burst, Crackle }
internal data class HolidayLayer(
    val opening: Boolean, val x: Int, val y: Int, val width: Int, val height: Int,
    val z: Int, val motion: HolidayMotion, val duration: Int, val delay: Int, val images: List<String>,
)
internal data class HolidayScene(
    val interval: IntRange,
    val layers: List<HolidayLayer>, val files: Map<String, HolidayAsset>,
    val fullBrand: Boolean = false,
)

private val hash = Regex("[a-f0-9]{64}")

internal fun holidayScene(body: JSONObject, fullBrand: Boolean = false): HolidayScene {
    require(body.getInt("version") == 1)
    require(BuildConfig.VERSION_CODE in body.getInt("minBuild")..body.getInt("maxBuild"))
    val first = body.getInt("intervalMin")
    val last = body.getInt("intervalMax")
    require(first in 15..30 && last in first..30)
    val assets = body.getJSONArray("files")
    require(assets.length() in 0..12)
    val files = (0 until assets.length()).associate { i ->
        val item = assets.getJSONObject(i)
        val digest = item.getString("digest")
        val size = item.getInt("size")
        val path = item.getString("url")
        require(hash.matches(digest) && size in 1..512 * 1024 &&
            path in setOf("/v1/operations-asset/$digest", "/v1/operations-test-asset/$digest"))
        digest to HolidayAsset(digest, size, path)
    }
    require(files.size == assets.length() && files.values.sumOf { it.size } <= 3 * 1024 * 1024)
    val source = body.getJSONArray("layers")
    require(source.length() <= 10)
    val layers = (0 until source.length()).map { i ->
        val item = source.getJSONObject(i)
        val anchor = item.getString("anchor")
        require(anchor == "opening" || anchor == "brand")
        val opening = anchor == "opening"
        val x = item.getInt("x")
        val y = item.getInt("y")
        val width = item.getInt("width")
        val height = item.getInt("height")
        val maxWidth = if (opening) 960 else 244
        val maxHeight = if (opening) 540 else 54
        require(x in (if (opening || fullBrand) 0 else 132)..maxWidth && y in 0..maxHeight)
        require(width in 1..(maxWidth - x) && height in 1..(maxHeight - y))
        val motion = when (item.getString("template")) {
            "static" -> HolidayMotion.Static
            "sway" -> HolidayMotion.Sway
            "hop" -> HolidayMotion.Hop
            "frames" -> HolidayMotion.Frames
            "burst" -> HolidayMotion.Burst
            "crackle" -> HolidayMotion.Crackle
            else -> error("Unsupported holiday motion")
        }
        val frames = item.getJSONArray("frames")
        require(frames.length() in (if (motion == HolidayMotion.Frames) 1..4 else 0..0))
        val images = listOf(item.getString("asset")) + (0 until frames.length()).map(frames::getString)
        require(images.all(files::containsKey))
        val z = item.getInt("z")
        val duration = item.getInt("duration")
        val delay = item.getInt("delay")
        require(z in 0..20 && duration in 150..1800 && delay in 0..1000)
        HolidayLayer(opening, x, y, width, height, z, motion, duration, delay, images)
    }.sortedBy(HolidayLayer::z)
    return HolidayScene(first..last, layers, files, fullBrand)
}
