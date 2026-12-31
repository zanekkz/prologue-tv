package dev.prologue.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// A static group owns the only clip. It includes any non-interactive header/footer.
internal fun Modifier.groupedSurface() =
    clip(PrologueTokens.Settings.GroupShape).background(PrologueTokens.Settings.GroupFill)

// Lazy rows may be off screen. Use logical group positions, never visible item indices.
internal fun groupRowShape(first: Boolean, last: Boolean, radius: Dp = PrologueTokens.ControlRadius): Shape {
    if (!first && !last) return RectangleShape
    val top = if (first) radius else 0.dp
    val bottom = if (last) radius else 0.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

internal fun groupRowShape(index: Int, count: Int) = groupRowShape(index == 0, index == count - 1)

// Draw inside the row so the divider never changes layout or the focus bounds.
internal fun Modifier.groupDivider() = drawBehind {
    drawRect(Color.White.copy(alpha = .04f), Offset(0f, size.height - 1f), Size(size.width, 1f))
}
