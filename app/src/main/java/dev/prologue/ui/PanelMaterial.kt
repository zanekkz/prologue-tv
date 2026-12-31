package dev.prologue.ui

import android.content.res.Resources
import android.util.TypedValue
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import dev.prologue.R

internal fun Resources.panelDimAmount(): Float =
    TypedValue().also { getValue(R.dimen.panel_dim_amount, it, true) }.float

private val DrawerShape = RoundedCornerShape(topStart = PrologueTokens.Panels.Corner, bottomStart = PrologueTokens.Panels.Corner,
    topEnd = 0.dp, bottomEnd = 0.dp)

@Composable
internal fun Modifier.panelSurface(drawer: Boolean = false): Modifier = background(
    brush = Brush.verticalGradient(
        0f to colorResource(R.color.panel_light),
        .5f to colorResource(R.color.panel_mid),
        1f to colorResource(R.color.panel_base),
    ),
    shape = if (drawer) DrawerShape else PrologueTokens.PanelShape,
)
