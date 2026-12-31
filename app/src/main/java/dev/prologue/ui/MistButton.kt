package dev.prologue.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.PlatformTextStyle
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.ProvideTextStyle
import androidx.tv.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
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
    softFocus: Boolean = false,
    fillContentWidth: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val profile = LocalTvSizeProfile.current
    val textHeight = with(LocalDensity.current) {
        tvTextRow(profile.row(height), profile.controlText(PrologueTokens.ButtonText))
    }
    val direction = LocalLayoutDirection.current
    val scaledPadding = PaddingValues(
        start = profile.gap(padding.calculateStartPadding(direction)),
        end = profile.gap(padding.calculateEndPadding(direction)),
        top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding(),
    )
    Button(
        onClick = onClick,
        modifier = modifier.height(textHeight),
        enabled = enabled,
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = focusedScale, pressedScale = 1f, focusedDisabledScale = 1f),
        border = ButtonDefaults.border(focusedBorder = Border.None, pressedBorder = Border.None, focusedDisabledBorder = Border.None),
        colors = ButtonDefaults.colors(
            containerColor = containerColor,
            contentColor = if (light) PrologueTokens.MistPalette.LightRestInk else PrologueTokens.TextPrimary,
            focusedContainerColor = if (softFocus) Color.White.copy(alpha = .27f) else mistFocus(light),
            focusedContentColor = if (softFocus) Color.White else mistOnFocus(light),
            pressedContainerColor = mistPressed(light),
            pressedContentColor = mistOnFocus(light),
            disabledContainerColor = PrologueTokens.MistPalette.Disabled,
            disabledContentColor = PrologueTokens.MistPalette.DisabledInk,
        ),
        contentPadding = scaledPadding,
    ) {
        // TV Button's minimum content height can be shorter than our visible surface.
        CenteredButtonContent(content, fillWidth = fillContentWidth)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun CenteredButtonContent(content: @Composable RowScope.() -> Unit, fillWidth: Boolean = false) {
    ProvideTextStyle(LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))) {
        Row(Modifier.fillMaxHeight().then(if (fillWidth) Modifier.fillMaxWidth() else Modifier),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
internal fun SettingsOperation(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    MistButton(onClick, modifier, enabled = enabled, shape = PrologueTokens.ControlShape) {
        Text(label, fontSize = tvControlText(PrologueTokens.ButtonText), maxLines = 1)
    }
}
