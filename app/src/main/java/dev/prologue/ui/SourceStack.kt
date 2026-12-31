package dev.prologue.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.animation.core.Animatable
import android.graphics.Color as Pixel
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.tv.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.prologue.model.Film
import dev.prologue.model.FilmDetail
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

private fun String.cleanIntro() = trim().removePrefix("免费分享").trim().takeUnless {
    it in setOf("暂无简介","暂无剧情简介","暂无","无","null")
}.orEmpty()

internal data class StackCover(val film: Film, val poster: Bitmap, val field: Bitmap)

// Sample saturated pixels once per decoded cover. Only this tiny colour field is scaled at draw time.
private const val AmbientWidth = 192
private const val AmbientHeight = 108
private val orderedDither = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

private fun ambient(bitmap: Bitmap): Bitmap {
    val bins = FloatArray(24)
    val hsv = FloatArray(3)
    for (i in 1..24) for (j in 1..32) {
        Pixel.colorToHSV(bitmap.getPixel(bitmap.width*i/25, bitmap.height*j/33), hsv)
        bins[(hsv[0]/15).toInt()%24] += hsv[1]*hsv[1]*hsv[2]
    }
    val hue = if (bins.sum() < 10f) 213f else bins.indices.maxBy { bins[it] }*15f + 7.5f
    val pixels = IntArray(AmbientWidth * AmbientHeight)
    fun smooth(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    for (i in pixels.indices) {
        val column = i % AmbientWidth
        val row = i / AmbientWidth
        val position = (column.toFloat() / (AmbientWidth - 1) + .16f * row / (AmbientHeight - 1)) / 1.16f
        val strength = smooth((position - .08f) / .82f)
        hsv[0] = (hue + (if (hue in 28f..90f || hue < 14f) -32f else 34f) * strength + 360) % 360
        hsv[1] = .73f
        hsv[2] = .48f - .12f * smooth((hsv[0] - 32) / 30) * smooth((190 - hsv[0]) / 30)
        val color = Pixel.HSVToColor(hsv)
        // Distribute rounding error in the translucent color field before it is scaled.
        val threshold = (orderedDither[(row % 4) * 4 + column % 4] + .5f) / 16f
        pixels[i] = Pixel.argb((strength * 255 + threshold).toInt(), Pixel.red(color), Pixel.green(color), Pixel.blue(color))
    }
    return Bitmap.createBitmap(pixels, AmbientWidth, AmbientHeight, Bitmap.Config.ARGB_8888)
}

@Composable
internal fun rememberSourceStack(
    films: List<Film>, limit: Int, visible: Boolean, idle: Boolean,
    detail: suspend (Film) -> FilmDetail?,
): Pair<HomeSlide?, (Int) -> Unit> {
    val pool = remember(films) { films.filter { it.id.isNotBlank() && it.title.isNotBlank() }.distinctBy { it.id } }
    val urls = remember(pool) { pool.filter { it.poster.isNotBlank() }.distinctBy { it.poster }.take(40) }
    val covers = remember(urls, limit) { mutableStateListOf<StackCover>() }
    val info = remember(pool) { mutableStateMapOf<String, Film>() }
    var selectedId by remember(pool, limit) { mutableStateOf<String?>(null) }
    val enabled by rememberUpdatedState(idle)
    val fetch by rememberUpdatedState(detail)
    val scanned = remember(urls, limit) { mutableSetOf<String>() }
    LaunchedEffect(urls, limit, visible) {
        if (!visible) return@LaunchedEffect
        for (group in urls.chunked(2)) {
            if (covers.size >= limit) break
            if (covers.isNotEmpty()) snapshotFlow { enabled }.first { it }
            coroutineScope {
                val pending = group.filterNot { it.id in scanned }.map { film ->
                    film to async(Dispatchers.IO) {
                        val art = try {
                            withTimeoutOrNull(4500) { ArtworkCache.load(film.poster, 600) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        // Small thumbnails remain available in the ordinary shelf.
                        if (art == null || art.height < 292 || art.width < 190 ||
                            art.width.toFloat() / art.height !in .51f..0.90f) null
                        else StackCover(film, art, ambient(art))
                    }
                }
                for ((film, task) in pending) {
                    val cover = task.await()
                    scanned.add(film.id)
                    if (cover != null && covers.size < limit) covers.add(cover)
                }
            }
            if (covers.size >= 4) delay(350)
        }
    }
    val coverById = remember(covers.size, urls, limit) { covers.associateBy { it.film.id } }
    val slots = remember(coverById, pool, limit, selectedId) {
        val preferred = (coverById.values.map { it.film } + pool).distinctBy { it.id }.take(limit)
        val selected = pool.firstOrNull { it.id == selectedId }
        if (selected != null && preferred.none { it.id == selectedId } && preferred.isNotEmpty())
            preferred.dropLast(1) + selected else preferred
    }
    val size = slots.size
    val index = slots.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val active = slots.getOrNull(index)
    val next = slots.getOrNull((index + 1) % size.coerceAtLeast(1))
    val stack = remember(slots, index, coverById) {
        if (active?.id !in coverById) emptyList() else
            List(size) { slots[(index + it) % size] }.mapNotNull { coverById[it.id] }.take(4)
    }
    LaunchedEffect(visible, idle, active, next) {
        if (!visible || !idle) return@LaunchedEffect
        delay(350)
        for (film in listOfNotNull(active,next)) {
            if (film.id in info || (film.summary.cleanIntro().isNotBlank() &&
                    film.year.isNotBlank() && film.genre.isNotBlank())) continue
            val data = try {
                fetch(film)?.takeIf { it.sourceId == film.id ||
                    (it.sourceId.isBlank() && it.sourceTitle == film.title) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            info[film.id] = film.copy(summary=film.summary.cleanIntro().ifBlank { data?.summary.orEmpty() },
                year=film.year.ifBlank { data?.year.orEmpty() },genre=film.genre.ifBlank { data?.genre.orEmpty() })
        }
    }
    val currentSlots by rememberUpdatedState(slots)
    val currentCovers by rememberUpdatedState(coverById)
    LaunchedEffect(visible, active?.id, coverById.size > 1) {
        if (visible && coverById.size > 1) {
            delay(9000)
            snapshotFlow { enabled }.first { it }
            val ready = currentSlots.filter { it.id in currentCovers }
            val position = ready.indexOfFirst { it.id == active?.id }
            if (ready.isNotEmpty() && position >= 0) selectedId = ready[(position + 1) % ready.size].id
        }
    }
    return active?.let { HomeSlide(info[it.id] ?: it, slot = index, count = size, stack = stack) } to { direction ->
        if (visible && size > 1) {
            val from = slots.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 } ?: index
            selectedId = slots[(from + direction + size) % size].id
        }
    }
}

@Composable
internal fun SourceStackBackdrop(stack: List<StackCover>, modifier: Modifier) {
    BoxWithConstraints(modifier.background(LocalHomeBackground.current)) {
        val width = maxWidth
        val height = maxHeight
        val field = stack.firstOrNull()?.field
        // A reattached stack already has decoded covers. Only animate new arrivals.
        val initialStack = remember { stack.map { it.film.id }.toSet() }
        var previous by remember { mutableStateOf<Bitmap?>(null) }
        val blend = remember(field) { Animatable(if (previous == null) 1f else 0f) }
        LaunchedEffect(field) {
            if (blend.value < 1f) blend.animateTo(1f, TvMotion.hero())
            previous = field
        }
        val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
        val bounds = remember { RectF() }
        val homeBackground = LocalHomeBackground.current
        val bottomFade = remember(homeBackground) {
            androidx.compose.ui.graphics.Brush.verticalGradient(
                0.6f to androidx.compose.ui.graphics.Color.Transparent, 1f to homeBackground,
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            bounds.set(0f, 0f, size.width, size.height)
            val canvas = drawContext.canvas.nativeCanvas
            paint.alpha = 255
            if (blend.value < 1f) previous?.let { canvas.drawBitmap(it, null, bounds, paint) }
            paint.alpha = (255 * blend.value).toInt()
            field?.let { canvas.drawBitmap(it, null, bounds, paint) }
            drawRect(bottomFade)
        }
        val density = LocalDensity.current
        val heightPx = with(density) { height.toPx() }
        val widthPx = with(density) { width.toPx() }
        val lead = stack.firstOrNull()?.poster
        val cap = if (lead == null) 1f else (lead.height*1.65f/(heightPx*.786f)).coerceIn(.73f,1f)

        // Retain overlap for narrower or lower-resolution posters instead of leaving gaps.
        val positions = mutableListOf(.445f)
        for (i in 0 until stack.lastIndex) {
            val art = stack[i].poster
            val projected = minOf(listOf(.786f,.666f,.556f)[i]*heightPx*cap, art.height*1.65f) *
                art.width / art.height / widthPx
            positions.add(positions.last()+minOf(listOf(.151f,.129f,.103f)[i], projected*.76f))
        }
        val heights = listOf(.786f,.666f,.556f,.453f)
        val opacity = listOf(1f,.83f,.63f,.46f)

        for (slot in stack.indices.reversed()) {
            val cover = stack[slot]
            key(cover.film.id) {
                val image = cover.poster
                val ratio = image.width.toFloat()/image.height
                val x by animateFloatAsState(positions[slot],TvMotion.hero(),label="stack offset")
                val h by animateFloatAsState(heights[slot]*cap,TvMotion.hero(),label="stack height")
                val depth by animateFloatAsState(opacity[slot],TvMotion.hero(),label="stack depth")
                // Use a single rounded shader draw per poster instead of clipping
                // and blending a translucent offscreen layer for every moving card.
                val shader = remember(image) { BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
                val posterPaint = remember(shader) {
                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
                }
                val shade = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pixel.rgb(16,18,23) } }
                val enter = remember { Animatable(if (cover.film.id in initialStack) 1f else 0f) }
                LaunchedEffect(Unit) { if (enter.value < 1f) enter.animateTo(1f, TvMotion.hero()) }
                Canvas(Modifier.fillMaxSize()) {
                    val canvas = drawContext.canvas.nativeCanvas
                    val drawHeight = minOf(h*heightPx, image.height*1.65f, (.958f-x)*widthPx/ratio)
                    val left = x*widthPx
                    val top = heightPx*.565f - drawHeight/2
                    val radius = image.height*.036f
                    val scale = drawHeight/image.height
                    canvas.save()
                    canvas.translate(left, top)
                    canvas.scale(scale, scale)
                    posterPaint.alpha = (255*enter.value).toInt()
                    canvas.drawRoundRect(0f, 0f, image.width.toFloat(), image.height.toFloat(), radius, radius, posterPaint)
                    if (depth < 1f) {
                        shade.alpha = (255*(1-depth)*enter.value).toInt()
                        canvas.drawRoundRect(0f, 0f, image.width.toFloat(), image.height.toFloat(), radius, radius, shade)
                    }
                    canvas.restore()
                }
            }
        }
    }
}

@Composable
internal fun SourceStackInfo(film: Film) {
    val measure = rememberTextMeasurer()
    AnimatedContent(
        targetState = film, contentKey = { it.id },
        transitionSpec = { (fadeIn(TvMotion.hero()) togetherWith fadeOut(TvMotion.hero())).using(null) },
        label = "source information",
    ) { item ->
        val summary = remember(item.summary) {
            item.summary.cleanIntro()
        }
        val meta = listOf(item.year,item.genre.ifBlank { item.category },item.rating.takeUnless {
            it in setOf("0","0.0") }.orEmpty()).filter(String::isNotBlank).distinct().joinToString("   ·   ")
        BoxWithConstraints(Modifier.fillMaxWidth(.865f).height(tvRow(208.dp))) {
            val density = LocalDensity.current
            val metadataLine = tvCaptionText(19.sp)
            val metadataHeight = with(density) { metadataLine.toDp() + 4.dp }
            val metadataGap = tvGap(PrologueTokens.Space16)
            val summaryGap = tvGap(PrologueTokens.Space12)
            val lines = with(density) {
                heroSynopsisLines(maxHeight, 42.sp.toDp() + 6.dp,
                    metadataHeight + metadataGap + summaryGap, 24.sp.toDp())
            }
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.BottomStart) {
                    val room = constraints
                    val style = remember(item.title,room,measure) {
                        val sizes = listOf(48,46,44,41,38,35,32,30,28,26,23,20)
                        val options = sizes.map { TextStyle(fontSize=it.sp,lineHeight=(it*1.15f).sp,
                            fontWeight=FontWeight.Medium,color=PrologueTokens.TextPrimary) }
                        options.firstOrNull { !measure.measure(item.title,it,maxLines=1,
                            constraints=Constraints(maxWidth=room.maxWidth, maxHeight=room.maxHeight)).hasVisualOverflow }
                            ?: options.drop(4).firstOrNull { !measure.measure(item.title,it,maxLines=2,
                                constraints=room).hasVisualOverflow } ?: options.last()
                    }
                    Text(item.title,style=style,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(metadataGap))
                Box(Modifier.height(metadataHeight), contentAlignment = Alignment.CenterStart) {
                    Text(meta, color = PrologueTokens.TextSecondary, fontSize = tvCaptionText(PrologueTokens.Metadata),
                        lineHeight = metadataLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(summaryGap))
                Text(summary, color = PrologueTokens.TextPrimary.copy(alpha = .87f),
                    fontSize = PrologueTokens.Body, lineHeight = 24.sp, minLines = lines, maxLines = lines,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
