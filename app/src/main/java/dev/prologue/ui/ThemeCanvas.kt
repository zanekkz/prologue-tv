package dev.prologue.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as NativeCanvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import dev.prologue.ThemeArtwork
import dev.prologue.ints
import dev.prologue.items
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import kotlin.math.roundToInt

@Composable
private fun themeReducedMotion(refresh: Boolean): Boolean {
    val context = LocalContext.current
    return remember(context, refresh) { shouldReduceHolidayMotion(context) }
}

private fun shouldReduceHolidayMotion(context: Context): Boolean {
    val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    // ABI width alone does not predict animation capacity.
    return memory?.isLowRamDevice == true || (memory?.memoryClass ?: 128) < 96 ||
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}

private class ThemeRasterPainter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = RectF()
    private val reveal = Path()

    fun image(canvas: NativeCanvas, bitmap: Bitmap?, rect: IntArray, opacity: Float = 1f) {
        if (bitmap == null || opacity <= 0f) return
        destination(rect)
        paint.alpha = (opacity.coerceIn(0f, 1f) * 255).roundToInt()
        canvas.drawBitmap(bitmap, null, dst, paint)
    }

    fun atlas(canvas: NativeCanvas, bitmap: Bitmap?, rect: IntArray,
              index: Int, columns: Int, width: Int, height: Int, opacity: Float = 1f) {
        if (bitmap == null || opacity <= 0f) return
        val x = index % columns * width
        val y = index / columns * height
        if (x + width > bitmap.width || y + height > bitmap.height) return
        src.set(x, y, x + width, y + height)
        destination(rect)
        paint.alpha = (opacity.coerceIn(0f, 1f) * 255).roundToInt()
        canvas.drawBitmap(bitmap, src, dst, paint)
    }

    fun radially(canvas: NativeCanvas, bitmap: Bitmap?, rect: IntArray,
                 center: IntArray, radius: IntArray, phase: Float, opacity: Float) {
        if (phase <= 0f || bitmap == null) return
        val save = canvas.save()
        val x = center[0].toFloat()
        val y = center[1].toFloat()
        val width = radius[0] * phase
        val height = radius[1] * phase
        reveal.rewind()
        dst.set(x - width, y - height, x + width, y + height)
        reveal.addOval(dst, Path.Direction.CW)
        canvas.clipPath(reveal)
        image(canvas, bitmap, rect, opacity)
        canvas.restoreToCount(save)
    }

    private fun destination(rect: IntArray) {
        dst.set(rect[0].toFloat(), rect[1].toFloat(), (rect[0] + rect[2]).toFloat(), (rect[1] + rect[3]).toFloat())
    }
}

@Composable
internal fun ThemeNavigationCanvas(artwork: ThemeArtwork, modifier: Modifier, visible: Boolean) {
    val nav = artwork.theme.nav
    val reduced = themeReducedMotion(visible)
    val fallback by produceState<Bitmap?>(null, artwork) {
        value = withContext(Dispatchers.IO) { artwork.image(nav.fallback) }
    }
    var frame by remember(artwork, visible) { mutableFloatStateOf(-1f) }
    val batch = if (frame < 0f) 0 else nav.batches.indexOfLast { it.start <= (frame * .03f).toInt() }.coerceAtLeast(0)
    var loaded by remember(artwork, visible, reduced) { mutableStateOf<Map<Int, Bitmap>>(emptyMap()) }
    LaunchedEffect(artwork, visible, reduced, batch) {
        if (!visible || reduced) return@LaunchedEffect
        val next = if (batch == nav.batches.lastIndex) 0 else batch + 1
        val targets = listOf(batch, next).distinct()
        loaded = loaded.filterKeys(targets::contains)
        for (index in targets) {
            if (index in loaded) continue
            val image = withContext(Dispatchers.IO) { artwork.image(nav.batches[index].path) }
            if (image != null) loaded = loaded + (index to image)
        }
    }
    LaunchedEffect(artwork, visible, reduced) {
        if (!visible || reduced) return@LaunchedEffect
        val interval = nav.randomInterval
        while (true) {
            if (interval != null) {
                frame = -1f
                delay(interval.random().toLong())
            }
            val start = withFrameNanos { it }
            var painted = -1
            do {
                val elapsed = withFrameNanos { (it - start) / 1_000_000f }
                val time = if (interval == null) elapsed % nav.duration else elapsed.coerceAtMost(nav.duration.toFloat())
                val index = (time * .03f).toInt()
                if (index != painted) {
                    frame = time
                    painted = index
                }
            } while (interval == null || elapsed < nav.duration)
        }
    }
    val painter = remember { ThemeRasterPainter() }
    Canvas(modifier) {
        val scale = size.width / 488f
        val time = if (visible && !reduced) frame else -1f
        val index = (time * .03f).toInt()
        val part = nav.batches[batch]
        val sheet = loaded[batch]
        val blend = when {
            time < 0 || index >= nav.frames || sheet == null -> 0f
            nav.blend == 0 -> 1f
            else -> minOf(1f, time / nav.blend, (nav.duration - time) / nav.blend)
        }
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val saved = canvas.save()
            canvas.scale(scale, scale)
            if (blend < 1f) painter.image(canvas, fallback, nav.rect, 1f - blend)
            if (blend > 0f) painter.atlas(canvas, sheet, nav.rect, index - part.start, part.columns,
                nav.rect[2], nav.rect[3], blend)
            canvas.restoreToCount(saved)
        }
    }
}

private const val OriginalMark = "client-original-wordmark"
private val fullOpening = intArrayOf(0, 0, 1920, 1080)

private fun progress(time: Float, range: IntArray): Float =
    ((time - range[0]) / (range[1] - range[0]).coerceAtLeast(1)).coerceIn(0f, 1f)

private class OpeningTrack(raw: JSONObject) {
    val id = raw.getString("id")
    val path = raw.getString("asset")
    val rect = raw.ints("rectPx", 4)
    val pivot = raw.ints("pivotPx", 2)
    private val samples = raw.getJSONArray("samplesMsAlphaDxDyRotationScale").let { rows ->
        require(rows.length() in 2..151)
        Array(rows.length()) { index ->
            val row = rows.getJSONArray(index)
            require(row.length() == 6)
            FloatArray(6) { row.getDouble(it).toFloat().also { value -> require(value.isFinite()) } }
        }
    }
    fun draw(canvas: NativeCanvas, painter: ThemeRasterPainter, bitmap: Bitmap?, time: Float, opacity: Float) {
        val index = (time * .03f).toInt().coerceIn(0, samples.lastIndex)
        val here = samples[index]
        val next = samples[minOf(index + 1, samples.lastIndex)]
        val t = ((time - here[0]) / (next[0] - here[0]).coerceAtLeast(1f)).coerceIn(0f, 1f)
        fun value(channel: Int) = here[channel] + (next[channel] - here[channel]) * t
        val state = canvas.save()
        canvas.translate(pivot[0] + value(2), pivot[1] + value(3))
        canvas.rotate(value(4))
        canvas.scale(value(5), value(5))
        canvas.translate(-pivot[0].toFloat(), -pivot[1].toFloat())
        painter.image(canvas, bitmap, rect, value(1) * opacity)
        canvas.restoreToCount(state)
    }
}

private class OpeningProgram(raw: JSONObject) {
    private val color = Color.parseColor(raw.getString("background"))
    private val authoredWordmark = raw.ints("brandRectPx", 4)
    // Same center and 646×137 reference geometry as the platform starting cover.
    private val wordmark = intArrayOf(637, 471, 646, 137)
    private fun yearRect(raw: JSONObject): IntArray = raw.ints("rectPx", 4).also {
        it[1] += wordmark[1] - authoredWordmark[1]
    }
    private val fallbackArt = raw.getJSONObject("staticFallback").getString("art")
    private val fallbackYear = raw.getJSONObject("staticFallback").optString("year")
    private val timeline = raw.getJSONObject("timeline")
    private val exit = timeline.ints("exitFadeMs", 2)
    val transition = timeline.ints("homeTransitionMs", 2)
    val handoffAt = minOf(exit[0], transition[0])
    private val tracks = timeline.optJSONArray("tracks")?.items(12)?.map(::OpeningTrack)
    private val burst = timeline.optJSONObject("burst")
    private val fireworks = timeline.optJSONArray("fireworks")?.items(10).orEmpty()

    fun draw(canvas: NativeCanvas, painter: ThemeRasterPainter, images: Map<String, Bitmap>, time: Float, static: Boolean) {
        if (static || tracks != null) canvas.drawColor(color) else {
            // The platform preview is black; fade the color/paper in under the unchanged mark.
            canvas.drawColor(Color.BLACK)
            val arrival = progress(time, intArrayOf(0, 240))
            canvas.drawColor(Color.argb((arrival * 255).roundToInt(), Color.red(color), Color.green(color), Color.blue(color)))
        }
        if (static) {
            painter.image(canvas, images[fallbackArt], fullOpening)
            if (fallbackYear.isNotEmpty()) painter.image(canvas, images[fallbackYear],
                yearRect(timeline.getJSONObject("year")))
            painter.image(canvas, images[OriginalMark], wordmark)
            return
        }
        val fade = 1f - progress(time, exit)
        if (tracks != null) {
            for (track in tracks) {
                if (burst != null && track.id == burst.optString("zBefore")) {
                    val index = ((time - burst.getInt("startMs")) * .03f).toInt()
                    if (time >= burst.getInt("startMs") && index < burst.getInt("frameCount")) {
                        val image = images[burst.getString("asset")]
                        if (image != null) painter.atlas(canvas, image, burst.ints("rectPx", 4), index,
                            burst.getInt("columns"), image.width / burst.getInt("columns"),
                            image.height / burst.getInt("rows"), fade)
                    }
                }
                track.draw(canvas, painter, images[track.path], time, fade)
            }
            return
        }
        val settled = timeline.getJSONObject("settled")
        val dissolve = progress(time, settled.ints("crossfadeMs", 2))
        painter.image(canvas, images[timeline.getString("paperBase")], fullOpening, fade * progress(time, intArrayOf(0, 240)))
        if (dissolve < 1f) {
            for (firework in fireworks) {
                if (time > firework.getInt("holdUntilMs")) continue
                val phase = progress(time, intArrayOf(firework.getInt("startMs"), firework.getInt("endMs")))
                painter.radially(canvas, images[firework.getString("asset")], firework.ints("rectPx", 4),
                    firework.ints("centerPx", 2), firework.ints("radiusPx", 2), phase, (1f - dissolve) * fade)
            }
            val ambient = timeline.getJSONObject("ambient")
            painter.image(canvas, images[ambient.getString("asset")], ambient.ints("rectPx", 4),
                progress(time, ambient.ints("opacityMs", 2)) * (1f - dissolve) * fade)
        }
        painter.image(canvas, images[settled.getString("asset")], fullOpening, dissolve * fade)
        val year = timeline.getJSONObject("year")
        val rect = yearRect(year)
        val saved = canvas.save()
        canvas.clipRect(rect[0].toFloat(), rect[1].toFloat(),
            rect[0] + rect[2] * progress(time, year.ints("rangeMs", 2)), (rect[1] + rect[3]).toFloat())
        painter.image(canvas, images[year.getString("asset")], rect, fade)
        canvas.restoreToCount(saved)
        // One stable logo throughout; only the surrounding seasonal artwork animates.
        painter.image(canvas, images[OriginalMark], wordmark, fade)
    }
}

/** Decode the verified local opening before composing the large home screen. */
internal suspend fun prepareThemeOpening(context: Context, artwork: ThemeArtwork, replacementMark: Bitmap?): Map<String, Bitmap> =
    withContext(Dispatchers.IO) {
        val reduced = shouldReduceHolidayMotion(context)
        val fallback = artwork.theme.opening.getJSONObject("staticFallback")
        val allowed = setOf(fallback.getString("art"), fallback.optString("year"))
        val files = artwork.theme.files.filter { it.path.startsWith("assets/opening/") &&
            (!reduced || it.path in allowed) }
        val memory = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryClass = memory?.memoryClass ?: 128
        val budget = (memoryClass / 4).coerceIn(8, 32) * 1024L * 1024L
        var sampleSize = 1
        // Preserve the native pixels of approved packages that fit in the opening budget.
        // BitmapFactory uses a power-of-two sample; round the estimate up for odd dimensions.
        while (files.sumOf { file ->
                val width = (file.width + sampleSize - 1) / sampleSize
                val height = (file.height + sampleSize - 1) / sampleSize
                width.toLong() * height * 4
            } > budget) sampleSize *= 2
        val assets = files.mapNotNull { file ->
            artwork.image(file.path, sampleSize)?.let { file.path to it }
        }.toMap()
        if (dev.prologue.BuildConfig.DEBUG) {
            android.util.Log.i("PrologueStartup", "opening raster sample=$sampleSize assets=${assets.size}")
        }
        val mark = replacementMark ?: run {
            val drawable = context.getDrawable(dev.prologue.R.drawable.prologue_wordmark_light) ?: return@withContext assets
            Bitmap.createBitmap(646, 137, Bitmap.Config.ARGB_8888).also {
                drawable.setBounds(0, 0, it.width, it.height)
                drawable.draw(NativeCanvas(it))
            }
        }
        assets + (OriginalMark to mark)
    }

@Composable
internal fun PackagedThemeOpening(artwork: ThemeArtwork, replacementMark: Bitmap?,
                                  time: Animatable<Float, AnimationVector1D>,
                                  images: Map<String, Bitmap>, homeReady: Boolean, onFinished: () -> Unit) {
    val reduced = themeReducedMotion(true)
    val program = remember(artwork) { runCatching { OpeningProgram(artwork.theme.opening) }.getOrNull() }
    var elapsed by remember(artwork) { mutableFloatStateOf(0f) }
    val ready = rememberUpdatedState(homeReady)
    LaunchedEffect(artwork, reduced) {
        suspend fun awaitHomeFrame() {
            withTimeoutOrNull(750L) { snapshotFlow { ready.value }.first { it } }
        }
        if (program == null || images.size <= 1 || OriginalMark !in images) {
            awaitHomeFrame()
            onFinished()
            return@LaunchedEffect
        }
        val duration = if (reduced) 1050 else artwork.theme.duration
        android.util.Log.i("PrologueStartup", "theme opening started duration=$duration reduced=$reduced")
        var last = withFrameNanos { it }
        var animationTime = 0f
        var previous = -1
        var homeRequested = false
        val holdAt = if (reduced) 600f else program.handoffAt.toFloat().coerceIn(0f, duration.toFloat())
        while (elapsed < duration) {
            val next = withFrameNanos { it }
            // Preserve authored motion instead of fast-forwarding after a costly frame.
            animationTime = (animationTime + ((next - last) / 1_000_000f).coerceIn(0f, 100f)).coerceAtMost(duration.toFloat())
            last = next
            if (!homeRequested && animationTime >= holdAt) {
                animationTime = holdAt
                elapsed = holdAt
                // Keep the authored handoff frame until the already mounted shell is ready.
                awaitHomeFrame()
                homeRequested = true
                last = withFrameNanos { it }
            }
            val now = animationTime
            val frame = (now * .03f).toInt()
            if (frame != previous || now >= duration) {
                elapsed = now
                previous = frame
                if (homeRequested) {
                    val blend = if (reduced) progress(now, intArrayOf(600, duration)) else progress(now, program.transition)
                    val target = .48f + .52f * blend
                    if (time.value != target) time.snapTo(target)
                }
            }
        }
        if (!homeRequested) awaitHomeFrame()
        onFinished()
    }
    if (program == null || images.size <= 1 || OriginalMark !in images) {
        StartupBrandCover(replacementMark)
        return
    }
    val painter = remember { ThemeRasterPainter() }
    Canvas(Modifier.fillMaxSize()) {
        val scale = minOf(size.width / 1920, size.height / 1080)
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val saved = canvas.save()
            canvas.translate((size.width - 1920 * scale) / 2, (size.height - 1080 * scale) / 2)
            canvas.scale(scale, scale)
            val fade = if (reduced) progress(elapsed, intArrayOf(600, 1050)) else progress(elapsed, program.transition)
            val layer = if (fade > 0f) canvas.saveLayerAlpha(0f, 0f, 1920f, 1080f, ((1f - fade) * 255).roundToInt()) else -1
            program.draw(canvas, painter, images, elapsed, reduced)
            if (layer >= 0) canvas.restoreToCount(layer)
            canvas.restoreToCount(saved)
        }
    }
}
