package dev.prologue.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dev.prologue.R

internal enum class DetailVisualReview(
    val background: Color,
    val ink: Color,
    val quiet: Color,
    val surface: Color,
    val highlight: Color,
) {
    Cinema(Color(0xFF101217), Color(0xFFF5F5F6), Color(0xFFC7CAD0), Color(0xFF24282E), Color(0xFFF3F4F6)),
    Editorial(Color(0xFF171819), Color(0xFFF2F2F2), Color(0xFFC1C3C5), Color(0xFF222426), Color(0xFFF1F2F3));

    val titleFont get() = if (this == Editorial) FontFamily.Serif else FontFamily.SansSerif
    val titleSize get() = if (this == Editorial) 46.sp else 50.sp
    val previewRadius get() = if (this == Editorial) 4.dp else 10.dp
}

internal val LocalDetailVisualReview = staticCompositionLocalOf<DetailVisualReview?> { null }

@Composable
internal fun ReviewDetailControl(
    visual: DetailVisualReview,
    label: String,
    modifier: Modifier,
    current: Boolean,
    playing: Boolean,
    primary: Boolean,
    secondary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val action = primary || secondary
    val shape = RoundedCornerShape(if (visual == DetailVisualReview.Cinema) 7.dp else 3.dp)
    var focused by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill = when {
        !enabled -> Color.Transparent
        pressed -> visual.highlight.copy(alpha = .82f)
        focused -> visual.highlight
        primary -> visual.surface
        secondary -> visual.surface.copy(alpha = .75f)
        else -> Color.Transparent
    }
    val ink = when {
        !enabled -> visual.quiet.copy(alpha = .52f)
        focused || pressed -> visual.background
        current || playing -> visual.highlight
        else -> visual.ink
    }
    Row(
        modifier.height(if (action) 46.dp else 38.dp)
            .widthIn(min = if (primary) 138.dp else if (secondary) 106.dp else 0.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(fill)
            .semantics { if (current) selected = true }
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (action) 16.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, if (action) Alignment.CenterHorizontally else Alignment.Start),
    ) {
        if (primary) Icon(painterResource(R.drawable.ic_action_play), null, Modifier.size(14.dp), tint = ink)
        if (current || playing) {
            Icon(painterResource(if (playing) R.drawable.ic_player_pause else R.drawable.ic_panel_check),
                null, Modifier.size(PrologueTokens.AuxiliaryIcon), tint = ink)
        }
        Text(label, color = ink, fontSize = if (action) 16.sp else 14.sp,
            fontWeight = if (primary || current || focused) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
