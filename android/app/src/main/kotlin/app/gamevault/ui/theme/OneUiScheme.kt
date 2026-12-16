package app.gamevault.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Samsung One UI-style fixed colour schemes (owner decision 2026-12-09:
 * Android follows the Pods/One UI look — near-black dark pages, grey light
 * pages, one blue primary, flat tone-separated surfaces). Values are the
 * One UI design tokens, written fresh here; game content colours (covers,
 * seats, brand mark) stay in [VaultColors] from design/tokens.json.
 * Dynamic wallpaper colour remains available as a Settings opt-in and is
 * applied by GameVaultTheme instead of these schemes when enabled.
 */
val OneUiLightScheme: ColorScheme =
    lightColorScheme(
        background = Color(0xFFF1F1F3),
        surface = Color(0xFFFCFCFF),
        surfaceContainer = Color(0xFFF1F1F3),
        surfaceContainerHigh = Color(0xFFECECEE),
        surfaceContainerHighest = Color(0xFFEAEAEA),
        surfaceContainerLow = Color(0xFFFCFCFF),
        onBackground = Color(0xFF1C1C1E),
        onSurface = Color(0xFF1C1C1E),
        onSurfaceVariant = Color(0xFF6E6E73),
        primary = Color(0xFF387AFF),
        primaryContainer = Color(0xFFDCEBFF),
        onPrimary = Color(0xFFFFFFFF),
        onPrimaryContainer = Color(0xFF00264D),
        secondary = Color(0xFF4C6F96),
        secondaryContainer = Color(0xFFDCEBFF),
        onSecondary = Color(0xFFFFFFFF),
        onSecondaryContainer = Color(0xFF00264D),
        tertiary = Color(0xFF6C5B7B),
        tertiaryContainer = Color(0xFFFADEF5),
        onTertiary = Color(0xFFFFFFFF),
        onTertiaryContainer = Color(0xFF231928),
        error = Color(0xFFBA1A1A),
        errorContainer = Color(0xFFFFDAD6),
        onError = Color(0xFFFFFFFF),
        onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF79747E),
        outlineVariant = Color(0xFFCAC4D0),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFF2F3033),
        inverseOnSurface = Color(0xFFF2F0F4),
        inversePrimary = Color(0xFFB0D0FF),
    )

val OneUiDarkScheme: ColorScheme =
    darkColorScheme(
        background = Color(0xFF010102),
        surface = Color(0xFF17171A),
        surfaceContainer = Color(0xFF010102),
        surfaceContainerHigh = Color(0xFF17171A),
        surfaceContainerHighest = Color(0xFF252528),
        surfaceContainerLow = Color(0xFF17171A),
        onBackground = Color(0xFFF5F5F5),
        onSurface = Color(0xFFF5F5F5),
        onSurfaceVariant = Color(0xFF98989C),
        primary = Color(0xFF387AFF),
        primaryContainer = Color(0xFF073B77),
        onPrimary = Color(0xFFFFFFFF),
        onPrimaryContainer = Color(0xFFDCEBFF),
        secondary = Color(0xFF8DBBFF),
        secondaryContainer = Color(0xFF073B77),
        onSecondary = Color(0xFF00264D),
        onSecondaryContainer = Color(0xFFDCEBFF),
        tertiary = Color(0xFFD0BCFF),
        tertiaryContainer = Color(0xFF3D2B44),
        onTertiary = Color(0xFF231928),
        onTertiaryContainer = Color(0xFFFADEF5),
        error = Color(0xFFFFB4AB),
        errorContainer = Color(0xFF93000A),
        onError = Color(0xFF690005),
        onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF8F8F8F),
        outlineVariant = Color(0xFF48484A),
        scrim = Color(0xFF000000),
        inverseSurface = Color(0xFFF2F0F4),
        inverseOnSurface = Color(0xFF2F3033),
        inversePrimary = Color(0xFF0066CC),
    )

/** One UI corner scale for MaterialTheme.shapes (components may use larger radii for blocks). */
val OneUiShapes: Shapes =
    Shapes(
        extraSmall = RoundedCornerShape(4.dp),
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(20.dp),
        extraLarge = RoundedCornerShape(24.dp),
    )

/** Radius of grouped list blocks and sheets (Pods/One UI signature block). */
val OneUiBlockRadius = RoundedCornerShape(28.dp)
