package dev.prologue.v2.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.tv.material3.Text

@Composable
internal fun TvFeedback(text: String, modifier: Modifier = Modifier, error: Boolean = false, maxLines: Int = 3) {
    Text(
        text = text,
        modifier = modifier,
        color = if (error) PrologueTokens.Error else PrologueTokens.TextSecondary,
        fontSize = PrologueTokens.Body,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}
