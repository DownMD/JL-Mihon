package eu.kanade.presentation.theme.colorscheme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Colors for the JL-Mihon default theme, derived from the JL-Mihon logo palette:
 * - Deep navy primary: #243E59
 * - Warm off-white / cream surface: #F6F2E6
 * - Coral sakura accent (pairs with Phase 4's #FF6B6B unknown-word underlines): #E84E57
 */
internal object JlMihonColorScheme : BaseColorScheme() {

    override val darkScheme = darkColorScheme(
        primary = Color(0xFF9AC2EC),
        onPrimary = Color(0xFF0A2A46),
        primaryContainer = Color(0xFF243E59),
        onPrimaryContainer = Color(0xFFD6E6F7),
        inversePrimary = Color(0xFF243E59),
        secondary = Color(0xFFB4C9DF),
        onSecondary = Color(0xFF1D3248),
        secondaryContainer = Color(0xFF2A4562),
        onSecondaryContainer = Color(0xFFD7E5F4),
        tertiary = Color(0xFFFF8A8F),
        onTertiary = Color(0xFF560A13),
        tertiaryContainer = Color(0xFF7B1C27),
        onTertiaryContainer = Color(0xFFFFDADA),
        background = Color(0xFF101720),
        onBackground = Color(0xFFE6E9EE),
        surface = Color(0xFF101720),
        onSurface = Color(0xFFE6E9EE),
        surfaceVariant = Color(0xFF1B2430),
        onSurfaceVariant = Color(0xFFBFC8D4),
        surfaceTint = Color(0xFF9AC2EC),
        inverseSurface = Color(0xFFE6E9EE),
        inverseOnSurface = Color(0xFF1A222C),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF7E8B9B),
        outlineVariant = Color(0xFF334152),
        surfaceContainerLowest = Color(0xFF0C1219),
        surfaceContainerLow = Color(0xFF151E28),
        surfaceContainer = Color(0xFF1A2430),
        surfaceContainerHigh = Color(0xFF222D3C),
        surfaceContainerHighest = Color(0xFF2B3849),
    )

    override val lightScheme = lightColorScheme(
        primary = Color(0xFF243E59),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFD6E5F5),
        onPrimaryContainer = Color(0xFF0D2238),
        inversePrimary = Color(0xFF9AC2EC),
        secondary = Color(0xFF3A5572),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDCE7F2),
        onSecondaryContainer = Color(0xFF162C42),
        tertiary = Color(0xFFE84E57),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFDADA),
        onTertiaryContainer = Color(0xFF410008),
        background = Color(0xFFFAF7F2),
        onBackground = Color(0xFF1A222C),
        surface = Color(0xFFFAF7F2),
        onSurface = Color(0xFF1A222C),
        surfaceVariant = Color(0xFFEDE8DF),
        onSurfaceVariant = Color(0xFF46505C),
        surfaceTint = Color(0xFF243E59),
        inverseSurface = Color(0xFF2C3540),
        inverseOnSurface = Color(0xFFF3EFE8),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF727C88),
        outlineVariant = Color(0xFFC8C2B8),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF6F2E6),
        surfaceContainer = Color(0xFFF0ECE2),
        surfaceContainerHigh = Color(0xFFEAE5DA),
        surfaceContainerHighest = Color(0xFFE4DFD4),
    )
}
