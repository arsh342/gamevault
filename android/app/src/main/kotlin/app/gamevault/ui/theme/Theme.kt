package app.gamevault.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import app.gamevault.core.Theme

/** Colours from the design tokens that Material's scheme has no slot for. */
@Immutable
data class VaultColors(
    val isDark: Boolean,
    val surfaceRaised: Color,
    val surfaceSunken: Color,
    val border: Color,
    val textTertiary: Color,
    val success: Color,
    val warning: Color,
    val seats: List<Color>,
) {
    fun gameAccent(id: String): Color =
        Tokens.gameAccent[id]?.let { if (isDark) it.second else it.first } ?: seats[0]
}

val LocalVaultColors = staticCompositionLocalOf { vaultColors(false) }

private fun vaultColors(dark: Boolean) = if (dark) {
    VaultColors(
        isDark = true,
        surfaceRaised = Tokens.Dark.surfaceRaised,
        surfaceSunken = Tokens.Dark.surfaceSunken,
        border = Tokens.Dark.border,
        textTertiary = Tokens.Dark.textTertiary,
        success = Tokens.Dark.success,
        warning = Tokens.Dark.warning,
        seats = Tokens.seat.map { it.second },
    )
} else {
    VaultColors(
        isDark = false,
        surfaceRaised = Tokens.Light.surfaceRaised,
        surfaceSunken = Tokens.Light.surfaceSunken,
        border = Tokens.Light.border,
        textTertiary = Tokens.Light.textTertiary,
        success = Tokens.Light.success,
        warning = Tokens.Light.warning,
        seats = Tokens.seat.map { it.first },
    )
}

private val LightScheme: ColorScheme = with(Tokens.Light) {
    lightColorScheme(
        primary = brand,
        onPrimary = onBrand,
        primaryContainer = brand.copy(alpha = 0.12f).compositeOver(surface),
        onPrimaryContainer = brand,
        secondary = textSecondary,
        onSecondary = surface,
        // Nav indicator and selected segmented buttons: a light brand tint.
        secondaryContainer = brand.copy(alpha = 0.14f).compositeOver(surface),
        onSecondaryContainer = textPrimary,
        background = background,
        onBackground = textPrimary,
        surface = background,
        onSurface = textPrimary,
        surfaceVariant = surfaceSunken,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = surface,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surface,
        surfaceContainerHighest = surfaceSunken,
        surfaceBright = surface,
        surfaceDim = surfaceSunken,
        outline = border,
        outlineVariant = border,
        error = danger,
        onError = onBrand,
    )
}

private val DarkScheme: ColorScheme = with(Tokens.Dark) {
    darkColorScheme(
        primary = brand,
        onPrimary = onBrand,
        primaryContainer = brand.copy(alpha = 0.22f).compositeOver(surface),
        onPrimaryContainer = textPrimary,
        secondary = textSecondary,
        onSecondary = background,
        secondaryContainer = brand.copy(alpha = 0.24f).compositeOver(surface),
        onSecondaryContainer = textPrimary,
        background = background,
        onBackground = textPrimary,
        surface = background,
        onSurface = textPrimary,
        surfaceVariant = surfaceRaised,
        onSurfaceVariant = textSecondary,
        surfaceContainerLowest = surfaceSunken,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = surfaceRaised,
        surfaceContainerHighest = surfaceRaised,
        surfaceBright = surfaceRaised,
        surfaceDim = surfaceSunken,
        outline = border,
        outlineVariant = border,
        error = danger,
        onError = background,
    )
}

private fun Color.compositeOver(background: Color): Color {
    val a = alpha
    return Color(
        red = red * a + background.red * (1 - a),
        green = green * a + background.green * (1 - a),
        blue = blue * a + background.blue * (1 - a),
        alpha = 1f,
    )
}

private fun Tokens.TextStyleToken.toStyle() = TextStyle(
    fontSize = size,
    lineHeight = lineHeight,
    fontWeight = FontWeight(weight),
    fontFeatureSettings = if (monospacedDigits) "tnum" else null,
)

private val VaultTypography = Typography().let { base ->
    val t = Tokens.Typography
    base.copy(
        displaySmall = t.display.toStyle(),
        headlineMedium = t.display.toStyle(),
        headlineSmall = t.title.toStyle(),
        titleLarge = t.title.toStyle(),
        titleMedium = t.headline.toStyle(),
        bodyLarge = t.body.toStyle(),
        bodyMedium = t.callout.toStyle().copy(fontWeight = FontWeight.Normal),
        bodySmall = t.caption.toStyle().copy(fontWeight = FontWeight.Normal),
        labelLarge = t.callout.toStyle(),
        labelMedium = t.caption.toStyle(),
        labelSmall = t.caption.toStyle(),
    )
}

private val VaultShapes = Shapes(
    extraSmall = RoundedCornerShape(Tokens.Radius.s),
    small = RoundedCornerShape(Tokens.Radius.s),
    medium = RoundedCornerShape(Tokens.Radius.m),
    large = RoundedCornerShape(Tokens.Radius.l),
    extraLarge = RoundedCornerShape(Tokens.Radius.xl),
)

/** Numbers that line up (scores, counts). */
val NumericStyle: TextStyle get() = Tokens.Typography.numeric.toStyle()

@Composable
fun isAppInDarkTheme(theme: Theme): Boolean = when (theme) {
    Theme.SYSTEM -> isSystemInDarkTheme()
    Theme.LIGHT -> false
    Theme.DARK -> true
}

/** Brand theme built from design/tokens.json (no dynamic colour, so games keep their look). */
@Composable
fun GameVaultTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalVaultColors provides vaultColors(darkTheme)) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            typography = VaultTypography,
            shapes = VaultShapes,
            content = content,
        )
    }
}
