package dev.prologue.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object PrologueTokens {
    // Semantic colors
    val ButtonFocus = Color(0xFFF3F3F1)
    val ButtonHeight = 40.dp
    val ButtonPadding = 18.dp
    val ButtonIcon = 13.dp
    val AuxiliaryIcon = 14.dp
    val ButtonText = 15.sp
    val PanelShape = RoundedCornerShape(Panels.Corner)
    val PanelScrim = Color(0x99000000)
    object Panels {
        val Corner = 16.dp
        const val PlaybackDim = .28f
        val CompactWidth = 460.dp
        val SelectionWidth = 520.dp
        val WideWidth = 620.dp
        val PreviewWidth = 680.dp
        val MaxWidth = 800.dp
        val MaxHeight = 456.dp
        val Inset = 24.dp
        val SectionGap = 14.dp
        val DrawerInset = 28.dp
    }

    val CardProgressHeight = 3.dp
    val Background = Color(0xFF101217)
    val BackgroundDeep = Color(0xFF080A0E)
    val Surface = Color(0xFF1B1F27)
    val SurfaceElevated = Color(0xFF242B38)
    val TextPrimary = Color(0xFFF1F0EC)
    val TextSecondary = Color(0xFFB9BCC6)
    val TextMuted = Color(0xFF858B97)
    val Accent = Color(0xFFE9DEC8)
    val OnAccent = Background
    val BorderSubtle = Color(0x14FFFFFF)
    val Error = Color(0xFFE58B86)
    val Success = Color(0xFF8FC6A5)

    // Shared spacing scale
    val Space4 = 4.dp
    val Space8 = 8.dp
    val Space12 = 12.dp
    val Space16 = 16.dp
    val Space24 = 24.dp
    val Space32 = 32.dp
    val Space40 = 40.dp
    val Space48 = 48.dp

    // Typography sizes. Weights and line heights remain with their text roles.
    val ContentTitle = 34.sp
    val HeroTitle = 40.sp
    val HeroTitleCompact = ContentTitle
    val PageTitle = 24.sp
    val SectionTitle = 18.sp
    val Body = 14.sp
    val FilmTitle = 16.sp
    val FilmTitleLine = 22.sp
    val Control = 16.sp
    val Metadata = 13.sp
    val Caption = 12.sp

    // Shared shapes and dimensions
    val CardRadius = 12.dp
    val ControlRadius = 8.dp
    val CardShape = RoundedCornerShape(CardRadius)
    val ControlShape = RoundedCornerShape(ControlRadius)
    val ControlHeight = 44.dp
    val NavItemWidth = 88.dp
    val PosterWidth = 104.dp
    val PosterRatio = 2f / 3f
    // Static focus treatment. Timing and easing live in TvMotion.
    val FocusBorder = 2.dp
    val FocusOutline = ButtonFocus
    const val FocusScale = 1.035f
    val LightFocusFill = Color(0xFFFFFCF7)

    // Existing component variants
    object MistPalette {
        val Primary = Color(0xFF393939).copy(alpha = .82f)
        val Secondary = Color(0xFF202020).copy(alpha = .76f)
        val Tertiary = Color.Black.copy(alpha = .60f)
        val LightPrimary = Color(0xFFF5F5F4).copy(alpha = .88f)
        val LightSecondary = Color(0xFFF2F2F2).copy(alpha = .74f)
        val LightFocus = Color(0xFF232323)
        val LightPress = Color(0xFF3B3B3B)
        val DarkPress = Color(0xFFDADAD8)
        val LightFocusInk = Color(0xFFF8F8F8)
        val DarkFocusInk = Color(0xFF181818)
        val LightRestInk = Color(0xFF1A1A1A)
        val Disabled = Color(0xFF232323).copy(alpha = .80f)
        val DisabledInk = Color(0xFFA2A2A2)
    }

    object Settings {
        val CategoryWidth = 201.dp
        val CategoryIcon = 18.dp
        val ColumnGap = 28.dp
        val SelectionWidth = 2.dp
        val ValueMaxWidth = 210.dp
        val TitleLineHeight = 30.sp
        val NoteLineHeight = 19.sp
        val FocusStroke = 1.dp
        val FocusEdge = Accent.copy(alpha = .70f)
        val GroupShape = RoundedCornerShape(12.dp)
        val GroupFill = Brush.linearGradient(listOf(Color(0x09FFFFFF), Color(0x05FFFFFF)))
        val FocusFill = Color(0xFF424448)
        val PressedFill = Color(0xFF505256)
    }

    object NavigationIcons {
        val HomeSettingsSize = 20.dp
        val SettingsSize = 22.dp
    }

    object HeroPlay {
        val Shape = RoundedCornerShape(18.dp)
        val Width = 138.dp
        val PlayIconSize = 15.dp
        val RestFill = Color(0xAD10161D)
        val RestInk = Color(0xFFF5F1EA)
        val FocusInk = Color(0xFF252423)
        val PressedFill = Color(0xFFE3DBCE)
        val BorderWidth = 0.75.dp
        val FocusElevation = 4.dp
        const val FocusScaleIncrease = 0.025f
    }

    object Poster {
        val HomeShape = CardShape
    }

    object DetailControl {
        val Shape = RoundedCornerShape(9.dp)
        val PrimaryShape = RoundedCornerShape(11.5.dp)
        val Height = 42.dp
        val PlayIconSize = 14.dp
        const val FocusScale = 1.02f
    }

    object SearchKey {
        val Height = 44.dp
    }

    object ArchiveBack {
        val Height = 36.dp
    }

    object PlayerControls {
        val PrimarySize = 52.dp
        val ActionSize = 52.dp
        val SecondaryFocusSize = 40.dp
        val LabelMinWidth = 64.dp
        val GroupGap = 10.dp
        val TimelineGap = Space12
        val TimelineHeight = 20.dp
        val TimelineInset = Space4
        val OverlayInset = 27.dp
        val ShadeHeight = 277.5.dp
        val TitleSize = 24.5.sp
        val TitleLineHeight = 29.sp
        val SubtitleClearance = 260.dp
        val TransportIcon = 24.dp
        val SkipIcon = 26.dp
        val SettingsIcon = 28.dp
        val PrimaryFill = Color(0xFF33363A).copy(alpha = .92f)
        val PrimaryEdge = Color.White.copy(alpha = .22f)
        val FocusInk = Color(0xFF171819)
    }
}
