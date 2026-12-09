package dev.prologue.v2.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api

internal enum class MistRole { Primary, Secondary, Tertiary }

internal fun mistRest(role: MistRole, light: Boolean = false): Color = when {
    light && role == MistRole.Primary -> Color(0xFFF5F5F4).copy(alpha = .88f)
    light -> Color(0xFFF2F2F2).copy(alpha = .74f)
    role == MistRole.Primary -> Color(0xFF393939).copy(alpha = .82f)
    role == MistRole.Tertiary -> Color.Black.copy(alpha = .60f)
    else -> Color(0xFF202020).copy(alpha = .76f)
}

internal fun mistFocus(light: Boolean) = if (light) Color(0xFF232323) else PrologueTokens.ButtonFocus
internal fun mistOnFocus(light: Boolean) = if (light) Color(0xFFF8F8F8) else Color(0xFF181818)
internal fun mistPressed(light: Boolean) = if (light) Color(0xFF3B3B3B) else Color(0xFFDADAD8)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun MistButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    role: MistRole = MistRole.Secondary,
    enabled: Boolean = true,
    light: Boolean = false,
    shape: Shape = CircleShape,
    height: Dp = PrologueTokens.ButtonHeight,
    focusedScale: Float = 1f,
    padding: PaddingValues = PaddingValues(horizontal = PrologueTokens.ButtonPadding),
    containerColor: Color = mistRest(role, light),
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(height),
        enabled = enabled,
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = focusedScale),
        border = ButtonDefaults.border(focusedBorder = Border.None, pressedBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = containerColor,
            contentColor = if (light) Color(0xFF1A1A1A) else PrologueTokens.TextPrimary,
            focusedContainerColor = mistFocus(light),
            focusedContentColor = mistOnFocus(light),
            pressedContainerColor = mistPressed(light),
            pressedContentColor = mistOnFocus(light),
            disabledContainerColor = Color(0xFF232323).copy(alpha = .80f),
            disabledContentColor = Color(0xFFA2A2A2),
        ),
        contentPadding = padding,
        content = content,
    )
}
