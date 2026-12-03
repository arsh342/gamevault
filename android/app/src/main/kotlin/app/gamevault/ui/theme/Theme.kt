package app.gamevault.ui.theme

import androidx.compose.ui.unit.DpOffset

import androidx.compose.ui.graphics.Shape

import androidx.compose.ui.draw.dropShadow

import androidx.compose.ui.Modifier

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import app.gamevault.core.Theme

/** Every Tabletop colour for the current appearance (DESIGN_LANGUAGE.md §3). */
@Immutable
data class VaultColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceSunken: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val brand: Color,
    val onBrand: Color,
    val ink: Color,
    val onInk: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val focus: Color,
    val seats: List<Color>,
    /** The paper tone used inside cover art (cream in both appearances). */
    val paper: Color,
) {
    fun gameAccent(id: String): Color =
        Tokens.gameAccent[id]?.let { if (isDark) it.second else it.first } ?: ink

    fun gameOnAccent(id: String): Color =
        Tokens.gameOnAccent[id]?.let { if (isDark) it.second else it.first } ?: onInk

    fun seat(index: Int): Color = seats[Math.floorMod(index, seats.size)]

    /** The darker "lip" under a slab face (§5): face mixed with black. */
    fun lip(face: Color): Color =
        lerp(face, Color.Black, if (isDark) Tokens.Tactile.lipDarkenDark else Tokens.Tactile.lipDarken)

    /**
     * The lip under a neutral (surface-coloured) slab: the border in light mode,
     * and in dark mode always the face darkened by lipDarkenDark (§4).
     */
    fun neutralLip(face: Color): Color = if (isDark) lip(face) else border

    /** Lip colour that always reads as darker, even on light surfaces in dark mode. */
    fun lipLight(face: Color): Color = lerp(face, Color.Black, Tokens.Tactile.lipDarken)
}

/**
 * Warm shadow under raised surfaces in light mode (dark mode uses a 1px
 * border). Mirrors `elevation` in design/tokens.json, which gen-tokens.py does
 * not emit for Kotlin yet.
 */
/** A generated elevation token as a Compose drop shadow (light mode only; dark uses a border). */
fun Modifier.tokenShadow(shape: Shape, token: Tokens.Shadow): Modifier = dropShadow(
    shape,
    androidx.compose.ui.graphics.shadow.Shadow(
        radius = token.blur,
        color = token.color,
        offset = DpOffset(0.dp, token.y),
        alpha = token.opacity,
    ),
)

private val LightColors = with(Tokens.Light) {
    VaultColors(
        isDark = false, background = background, surface = surface, surfaceRaised = surfaceRaised,
        surfaceSunken = surfaceSunken, border = border, textPrimary = textPrimary,
        textSecondary = textSecondary, textTertiary = textTertiary, brand = brand, onBrand = onBrand,
        ink = ink, onInk = onInk, success = success, warning = warning, danger = danger, focus = focus,
        seats = Tokens.seat.map { it.first }, paper = surface,
    )
}

private val DarkColors = with(Tokens.Dark) {
    VaultColors(
        isDark = true, background = background, surface = surface, surfaceRaised = surfaceRaised,
        surfaceSunken = surfaceSunken, border = border, textPrimary = textPrimary,
        textSecondary = textSecondary, textTertiary = textTertiary, brand = brand, onBrand = onBrand,
        ink = ink, onInk = onInk, success = success, warning = warning, danger = danger, focus = focus,
        seats = Tokens.seat.map { it.second }, paper = textPrimary,
    )
}

val LocalVaultColors = staticCompositionLocalOf { LightColors }
val LocalVaultType = staticCompositionLocalOf { AppType }

/** Shorthand: `VaultTheme.colors.brand`, `VaultTheme.type.headline`. */
object VaultTheme {
    val colors: VaultColors
        @Composable @ReadOnlyComposable get() = LocalVaultColors.current
    val type: VaultType
        @Composable @ReadOnlyComposable get() = LocalVaultType.current
}

/**
 * Material's scheme filled from the tokens, so stock components (sheets,
 * menus, dialogs, switches, text fields) look like paper and ink. Marigold is
 * `primary` (switch tracks, focus, the nav indicator); no dynamic colour.
 */
private fun VaultColors.toScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = brand,
        onPrimary = onBrand,
        primaryContainer = brand,
        onPrimaryContainer = onBrand,
        inversePrimary = brand,
        secondary = ink,
        onSecondary = onInk,
        secondaryContainer = brand,
        onSecondaryContainer = onBrand,
        tertiary = textSecondary,
        onTertiary = surface,
        tertiaryContainer = surfaceSunken,
        onTertiaryContainer = textPrimary,
        background = background,
        onBackground = textPrimary,
        surface = background,
        onSurface = textPrimary,
        surfaceVariant = surfaceSunken,
        onSurfaceVariant = textSecondary,
        surfaceTint = Color.Transparent,
        inverseSurface = ink,
        inverseOnSurface = onInk,
        surfaceContainerLowest = surfaceRaised,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = if (isDark) surfaceRaised else surface,
        surfaceContainerHighest = if (isDark) surfaceRaised else surfaceSunken,
        surfaceBright = surfaceRaised,
        surfaceDim = surfaceSunken,
        outline = if (isDark) textTertiary else border,
        outlineVariant = border,
        error = danger,
        onError = if (isDark) background else surface,
        errorContainer = surfaceSunken,
        onErrorContainer = danger,
        scrim = Color.Black,
    )
}

private val LightScheme = LightColors.toScheme()
private val DarkScheme = DarkColors.toScheme()

private val VaultShapes = Shapes(
    extraSmall = RoundedCornerShape(Tokens.Radius.s),
    small = RoundedCornerShape(Tokens.Radius.s),
    medium = RoundedCornerShape(Tokens.Radius.m),
    large = RoundedCornerShape(Tokens.Radius.l),
    extraLarge = RoundedCornerShape(Tokens.Radius.xl),
)

@Composable
fun isAppInDarkTheme(theme: Theme): Boolean = when (theme) {
    Theme.SYSTEM -> isSystemInDarkTheme()
    Theme.LIGHT -> false
    Theme.DARK -> true
}

/** Tabletop theme: tokens mapped into Material 3 Expressive, with its springy motion scheme. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GameVaultTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalVaultColors provides if (darkTheme) DarkColors else LightColors,
        LocalVaultType provides AppType,
    ) {
        MaterialExpressiveTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            motionScheme = MotionScheme.expressive(),
            typography = MaterialTypography,
            shapes = VaultShapes,
            content = content,
        )
    }
}
