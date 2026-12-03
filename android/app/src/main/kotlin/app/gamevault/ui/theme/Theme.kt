package app.gamevault.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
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
    fun gameAccent(id: String): Color =
        Tokens.gameAccent[id]?.let { if (isDark) it.second else it.first } ?: brand

    fun gameOnAccent(id: String): Color =
        Tokens.gameOnAccent[id]?.let { if (isDark) it.second else it.first } ?: onBrand

    fun seat(index: Int): Color = seats[Math.floorMod(index, seats.size)]

    /** A darker edge for artwork (the brand mark's lip), per mode. */
    fun lip(face: Color): Color =
        lerp(face, Color.Black, if (isDark) Tokens.Tactile.lipDarkenDark else Tokens.Tactile.lipDarken)
}

private val LightColors = with(Tokens.Light) {
    VaultColors(
        isDark = false, surface = surface, textPrimary = textPrimary, brand = brand, onBrand = onBrand,
        danger = danger, seats = Tokens.seat.map { it.first },
    )
}

private val DarkColors = with(Tokens.Dark) {
    VaultColors(
        isDark = true, surface = surface, textPrimary = textPrimary, brand = brand, onBrand = onBrand,
        danger = danger, seats = Tokens.seat.map { it.second },
    )
}

val LocalVaultColors = staticCompositionLocalOf { LightColors }

/** Shorthand for the fixed content colours: `VaultTheme.colors.seat(0)`. */
object VaultTheme {
    val colors: VaultColors
        @Composable @ReadOnlyComposable get() = LocalVaultColors.current
}

@Composable
fun isAppInDarkTheme(theme: Theme): Boolean = when (theme) {
    Theme.SYSTEM -> isSystemInDarkTheme()
    Theme.LIGHT -> false
    Theme.DARK -> true
}

/** True where Material You dynamic colour exists (Android 12+). */
val dynamicColorAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Material 3 Expressive as Google intends (§9): dynamic colour from the
 * wallpaper on Android 12+ when [dynamicColor] is on, otherwise the M3 scheme
 * generated from the marigold seed; M3's own shapes; the expressive motion
 * scheme; Nunito on the display, headline and title roles.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GameVaultTheme(darkTheme: Boolean, dynamicColor: Boolean = true, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme = when {
        dynamicColor && dynamicColorAvailable -> if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> BrandScheme.dark
        else -> BrandScheme.light
    }
    CompositionLocalProvider(LocalVaultColors provides if (darkTheme) DarkColors else LightColors) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            typography = AppTypography,
            content = content,
        )
    }
}
