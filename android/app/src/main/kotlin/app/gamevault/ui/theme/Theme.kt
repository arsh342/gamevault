package app.gamevault.ui.theme
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import app.gamevault.core.Theme

/**
 * Content colours that stay fixed whatever the Material scheme is: game
 * accents, seat colours and the cover-art tones (DESIGN_LANGUAGE.md §9).
 * UI chrome never reads these; it uses MaterialTheme.colorScheme.
 */
@Immutable
data class VaultColors(
    val isDark: Boolean,
    /** Cover-art paper (cream in both modes) and the light surface tone. */
    val surface: Color,
    val textPrimary: Color,
    val brand: Color,
    val onBrand: Color,
    val danger: Color,
    val seats: List<Color>,
) {
    fun gameAccent(id: String): Color = Tokens.gameAccent[id]?.let { if (isDark) it.second else it.first } ?: brand

    fun gameOnAccent(id: String): Color = Tokens.gameOnAccent[id]?.let { if (isDark) it.second else it.first } ?: onBrand

    fun seat(index: Int): Color = seats[Math.floorMod(index, seats.size)]

    /** A darker edge for artwork (the brand mark's lip), per mode. */
    fun lip(face: Color): Color = lerp(face, Color.Black, if (isDark) Tokens.Tactile.lipDarkenDark else Tokens.Tactile.lipDarken)
}

private val LightColors = with(Tokens.Light) {
    VaultColors(
        isDark = false,
        surface = surface,
        textPrimary = textPrimary,
        brand = brand,
        onBrand = onBrand,
        danger = danger,
        seats = Tokens.seat.map { it.first },
    )
}

private val DarkColors = with(Tokens.Dark) {
    VaultColors(
        isDark = true,
        surface = surface,
        textPrimary = textPrimary,
        brand = brand,
        onBrand = onBrand,
        danger = danger,
        seats = Tokens.seat.map { it.second },
    )
}

val LocalVaultColors = staticCompositionLocalOf { LightColors }

/** Shorthand for the fixed content colours: `VaultTheme.colors.seat(0)`. */
object VaultTheme {
    val colors: VaultColors
        @Composable @ReadOnlyComposable
        get() = LocalVaultColors.current
}

@Composable
fun isAppInDarkTheme(theme: Theme): Boolean = when (theme) {
    Theme.SYSTEM -> isSystemInDarkTheme()
    Theme.LIGHT -> false
    Theme.DARK -> true
}

/** True where Material You dynamic colour exists (Android 12+). */

/**
 * Pods/One UI look (owner decision 2026-12-09, superseding the earlier
 * Material 3 Expressive direction in DESIGN_LANGUAGE §9): fixed One UI
 * schemes by default, fixed schemes always (wallpaper dynamic colour removed)
 * via Settings; One UI shapes; the system font in every role. Content colours (covers, seats, brand) stay fixed via [VaultColors].
 */
@Composable
fun GameVaultTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val scheme = if (darkTheme) OneUiDarkScheme else OneUiLightScheme
    CompositionLocalProvider(LocalVaultColors provides if (darkTheme) DarkColors else LightColors) {
        MaterialTheme(
            colorScheme = scheme,
            typography = AppTypography,
            shapes = OneUiShapes,
            content = content,
        )
    }
}
