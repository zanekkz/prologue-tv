package dev.prologue.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/** One setting, independently bounded semantic size roles. No physical-inch guessing. */
internal data class TvSizeProfile(
    val text: Float,
    val control: Float,
    val height: Float,
    val spacing: Float,
    val caption: Float,
    val catalogColumns: Int,
) {
    fun row(base: Dp) = base * height
    fun gap(base: Dp) = base * spacing
    fun icon(base: Dp) = base * spacing
    fun controlText(base: TextUnit) = base * (control / text)
    fun captionText(base: TextUnit) = base * (caption / text)
    fun density(base: Density) = Density(base.density, base.fontScale.coerceIn(.85f, 1.2f) * text)
}

internal const val StandardTvSizeIndex = 1
internal val tvSizeProfiles = listOf(
    TvSizeProfile(1f, 1f, .96f, .97f, 1f, 6),
    TvSizeProfile(1.14f, 1.14f, 1f, 1f, 1.14f, 6),
    TvSizeProfile(1.21f, 1.17f, 1.06f, 1.03f, 1.19f, 6),
    TvSizeProfile(1.28f, 1.20f, 1.11f, 1.06f, 1.24f, 5),
    TvSizeProfile(1.35f, 1.23f, 1.15f, 1.08f, 1.29f, 5),
    TvSizeProfile(1.42f, 1.26f, 1.20f, 1.10f, 1.34f, 5),
    TvSizeProfile(1.50f, 1.29f, 1.24f, 1.12f, 1.38f, 4),
)

internal val LocalTvSizeProfile = staticCompositionLocalOf { tvSizeProfiles[StandardTvSizeIndex] }

/** Fit the 960 × 540 logical canvas to the actual window, keeping aspect ratio. */
internal fun logicalTvDensity(system: Density, widthDp: Float, heightDp: Float): Density {
    if (widthDp <= 0f || heightDp <= 0f) return system
    val factor = minOf(widthDp / 960f, heightDp / 540f)
    return Density(system.density * factor, system.fontScale)
}

@Composable internal fun tvControlText(base: TextUnit) = LocalTvSizeProfile.current.controlText(base)
@Composable internal fun tvCaptionText(base: TextUnit) = LocalTvSizeProfile.current.captionText(base)
@Composable internal fun tvRow(base: Dp) = LocalTvSizeProfile.current.row(base)
@Composable internal fun tvGap(base: Dp) = LocalTvSizeProfile.current.gap(base)
@Composable internal fun tvIcon(base: Dp) = LocalTvSizeProfile.current.icon(base)

/** Minimum vertical budget for a single line including the platform font scaling. */
internal fun Density.tvTextRow(base: Dp, text: TextUnit, lines: Int = 1): Dp =
    maxOf(base, (text.toDp() * (1.4f * lines) + 8.dp))

/** Spend the remaining Hero space on the second synopsis line only if the title still fits. */
internal fun heroSynopsisLines(available: Dp, titleMinimum: Dp, fixedContent: Dp, synopsisLine: Dp): Int =
    if (available >= titleMinimum + fixedContent + synopsisLine * 2) 2 else 1
