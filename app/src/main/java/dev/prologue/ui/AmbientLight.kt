package dev.prologue.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithCache

internal val LocalHomeBackground = staticCompositionLocalOf { Color.Black }

internal fun homeBackground(style: String?) = when (style) {
    "graphite" -> Color(0xFF151719)
    "navy" -> Color(0xFF101622)
    else -> Color.Black
}

@Composable
internal fun SharedPageBackground(color: Color, artwork: Bitmap?, modifier: Modifier) {
    Box(modifier.background(color)) {
        if (artwork != null) {
            Image(
                bitmap = remember(artwork) { artwork.asImageBitmap() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .56f)))
        }
    }
}

internal fun Modifier.blendIntoPageBackground() = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val mask = Brush.verticalGradient(
        .75f to Color.Black, 1f to Color.Transparent, endY = size.height.coerceAtLeast(1f),
    )
    onDrawWithContent {
        drawContent()
        drawRect(mask, blendMode = BlendMode.DstIn)
    }
}
