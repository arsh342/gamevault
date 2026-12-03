package app.gamevault.ui.theme

import android.os.Build
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import app.gamevault.R

/**
 * Nunito (SIL OFL, res/font/nunito.ttf) is a variable font whose default
 * instance is ExtraLight. Each weight we use is registered with its own `wght`
 * axis value so it renders as a real weight. Font variations need API 26;
 * older devices use the system font.
 */
private val NunitoWeights = listOf(400, 500, 600, 700, 800)

val NunitoFamily: FontFamily = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
    FontFamily(
        NunitoWeights.map { w ->
            Font(R.font.nunito, weight = FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
        },
    )
} else {
    FontFamily.Default
}

private fun TextStyle.brand(weight: FontWeight) = copy(fontFamily = NunitoFamily, fontWeight = weight)

/**
 * The M3 type scale (DESIGN_LANGUAGE.md §9): Nunito is the brand face for the
 * display, headline and title roles; body and label stay Roboto, as Material
 * intends. Sizes and line heights are Material's own.
 */
val AppTypography: Typography = Typography().let { m ->
    m.copy(
        displayLarge = m.displayLarge.brand(FontWeight.SemiBold),
        displayMedium = m.displayMedium.brand(FontWeight.SemiBold),
        displaySmall = m.displaySmall.brand(FontWeight.SemiBold),
        headlineLarge = m.headlineLarge.brand(FontWeight.SemiBold),
        headlineMedium = m.headlineMedium.brand(FontWeight.SemiBold),
        headlineSmall = m.headlineSmall.brand(FontWeight.SemiBold),
        titleLarge = m.titleLarge.brand(FontWeight.Bold),
        titleMedium = m.titleMedium.brand(FontWeight.Bold),
        titleSmall = m.titleSmall.brand(FontWeight.Bold),
    )
}
