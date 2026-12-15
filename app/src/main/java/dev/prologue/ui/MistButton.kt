package dev.prologue.ui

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
    light && role == MistRole.Primary -> PrologueTokens.MistPalette.LightPrimary
    light -> PrologueTokens.MistPalette.LightSecondary
    role == MistRole.Primary -> PrologueTokens.MistPalette.Primary
    role == MistRole.Tertiary -> PrologueTokens.MistPalette.Tertiary
    else -> PrologueTokens.MistPalette.Secondary
}

internal fun mistFocus(light: Boolean) = if (light) PrologueTokens.MistPalette.LightFocus else PrologueTokens.ButtonFocus
internal fun mistOnFocus(light: Boolean) = if (light) PrologueTokens.MistPalette.LightFocusInk else PrologueTokens.MistPalette.DarkFocusInk
internal fun mistPressed(light: Boolean) = if (light) PrologueTokens.MistPalette.LightPress else PrologueTokens.MistPalette.DarkPress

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
            contentColor = if (light) PrologueTokens.MistPalette.LightRestInk else PrologueTokens.TextPrimary,
            focusedContainerColor = mistFocus(light),
            focusedContentColor = mistOnFocus(light),
            pressedContainerColor = mistPressed(light),
            pressedContentColor = mistOnFocus(light),
            disabledContainerColor = PrologueTokens.MistPalette.Disabled,
            disabledContentColor = PrologueTokens.MistPalette.DisabledInk,
        ),
        contentPadding = padding,
        content = content,
    )
}
