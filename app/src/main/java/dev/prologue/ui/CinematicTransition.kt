package dev.prologue.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.prologue.R

@Composable
internal fun StartupBrandCover(logo: android.graphics.Bitmap? = null) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        val wordmark = Modifier.fillMaxWidth(646f / 1920f)
        if (logo != null) Image(remember(logo) { logo.asImageBitmap() }, "PROLOGUE 序幕", wordmark,
            contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        else Image(painterResource(R.drawable.prologue_wordmark_light), "PROLOGUE 序幕", wordmark)
    }
}

@Composable
internal fun BrandOpening(
    time: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    ready: Boolean,
    splash: android.graphics.Bitmap? = null,
    logo: android.graphics.Bitmap? = null,
    holiday: dev.prologue.OperationsSnapshot? = null,
    selectionReady: Boolean = true,
    preparedTheme: Map<String, android.graphics.Bitmap>? = null,
    onFinished: () -> Unit,
) {
    if (!selectionReady) {
        StartupBrandCover(logo)
        return
    }
    val theme = holiday?.themeArtwork?.takeIf { it.theme.openingEnabled }
    if (theme != null && preparedTheme != null) {
        PackagedThemeOpening(theme, logo, time, preparedTheme, ready, onFinished)
        return
    }
    val hasArtwork = rememberUpdatedState(ready)
    LaunchedEffect(Unit) {
        traceMotion("opening") {
            time.animateTo(.32f, TvMotion.brandOpening(reveal = true))
            withTimeoutOrNull(750L) { snapshotFlow { hasArtwork.value }.first { it } }
            time.animateTo(1f, TvMotion.brandOpening(reveal = false))
        }
        onFinished()
    }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Color.Black, alpha = 1f - motionPhase(time.value, .22f, .82f))
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (splash != null) Image(remember(splash) { splash.asImageBitmap() }, null,
            Modifier.fillMaxSize().graphicsLayer { alpha = 1f - motionPhase(time.value, .22f, .82f) },
            contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        if (holiday != null) HolidayCanvas(holiday, Modifier.fillMaxSize(), opening = true, openingTime = { time.value })
        val wordmark = Modifier.fillMaxWidth(646f / 1920f).graphicsLayer {
            val departure = motionPhase(time.value, .33f, .81f)
            // The launch cover already displayed the mark, so do not fade from black again.
            alpha = 1f - departure
            // Preserve the identical geometry across the system preview and branded opening.
            scaleX = 1f
            scaleY = 1f
            translationY = 0f
        }
        if (logo != null) Image(remember(logo) { logo.asImageBitmap() }, "PROLOGUE 序幕", wordmark,
            contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        else Image(painterResource(R.drawable.prologue_wordmark_light), "PROLOGUE 序幕", wordmark)
    }
}

internal data class HeroFlight(val slide: HomeSlide, val scroll: Int)

internal fun motionPhase(value: Float, start: Float, end: Float): Float {
    val t = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun mix(start: Float, end: Float, progress: Float) = start + (end - start) * progress

@Composable
internal fun SharedHeroBackdrop(flight: HeroFlight, progress: State<Float>) {
    val bitmap = flight.slide.image?.bitmap ?: return
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val homeBackground = LocalHomeBackground.current
    Canvas(Modifier.fillMaxSize()) {
        val t = progress.value
        val homeHeight = size.height * HomeBackdropHeightFraction
        val homeTop = -flight.scroll.toFloat()
        val homeScale = maxOf(size.width / image.width, homeHeight / image.height)
        val detailScale = maxOf(size.width / image.width, size.height / image.height) * 1.085f
        val scale = mix(homeScale, detailScale, t)
        val framing = t
        val overflowX = (image.width * detailScale - size.width).coerceAtLeast(0f)
        val left = mix((size.width - image.width * homeScale) / 2f, -overflowX * .23f, framing)
        val top = mix(homeTop, (size.height - image.height * detailScale) * .29f, framing)
        val clipTop = mix(homeTop, 0f, t)
        val clipBottom = mix(homeTop + homeHeight, size.height, t)
        drawRect(lerp(homeBackground, PrologueTokens.Background, t))
        clipRect(top = clipTop, bottom = clipBottom) {
            withTransform({
                translate(left, top)
                scale(scale, scale, pivot = Offset.Zero)
            }) {
                drawImage(image, filterQuality = FilterQuality.Low)
            }
            android.os.Trace.beginSection("PROLOGUE hero masks")
            try {
            val viewport = Size(size.width, clipBottom - clipTop)
            val origin = Offset(0f, clipTop)
            val ink = lerp(homeBackground, PrologueTokens.Background, t)
            drawRect(Brush.horizontalGradient(
                0f to ink.copy(alpha = .93f), .24f to ink.copy(alpha = mix(.82f, .83f, t)),
                .40f to ink.copy(alpha = mix(.61f, .73f, t)), .44f to ink.copy(alpha = mix(.55f, .67f, t)),
                .64f to ink.copy(alpha = mix(.10f, .37f, t)), .68f to ink.copy(alpha = mix(.07f, .34f, t)),
                .78f to ink.copy(alpha = mix(0f, .27f, t)), 1f to ink.copy(alpha = .12f * t),
            ), topLeft = origin, size = viewport)
            fun shade(position: Float, home: Float, detail: Float) = position to ink.copy(alpha = mix(home, detail, t))
            drawRect(Brush.verticalGradient(
                shade(0f, .68f, .15f), shade(.12f, .43f, .14f), shade(.20f, 0f, .13f),
                shade(.38f, 0f, .12f), shade(.62f, 0f, .63f), shade(.66f, .09f, .72f),
                shade(.82f, .45f, .94f), shade(.86f, .59f, 1f), shade(.94f, .88f, 1f),
                1f to ink, startY = clipTop, endY = clipBottom,
            ), topLeft = origin, size = viewport)
            } finally { android.os.Trace.endSection() }
        }
    }
}

internal fun Modifier.heroDetailLayer(progress: State<Float>?, start: Float, end: Float): Modifier =
    if (progress == null) this else graphicsLayer {
        val phase = motionPhase(progress.value, start, end)
        alpha = .12f + .88f * phase
        translationY = 12.dp.toPx() * (1f - phase)
    }

internal fun Modifier.homeFlightLayer(progress: State<Float>?, returning: Boolean = false, start: Float = 0f, end: Float = .42f): Modifier =
    if (progress == null) this else graphicsLayer {
        val phase = if (returning) motionPhase(progress.value, .08f, .78f)
            else motionPhase(progress.value, start, end)
        alpha = 1f - phase
        translationY = -8.dp.toPx() * phase
    }

@Composable
internal fun OutgoingHeroContent(flight: HeroFlight, progress: State<Float>) {
    val visible = remember(progress) { derivedStateOf { progress.value < .54f } }
    if (!visible.value) return
    BoxWithConstraints(Modifier.fillMaxSize().clearAndSetSemantics { }) {
        val height = homeHeroHeight(maxHeight - TopNavigationHeight)
        HomeHero(flight.slide, Modifier.fillMaxWidth().height(height)
            .offset { IntOffset(0, TopNavigationHeight.roundToPx() - flight.scroll) }
            , interactive = false, departure = progress)
    }
}
