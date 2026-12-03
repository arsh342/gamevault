package app.gamevault.ui.theme

import android.os.Build
import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import app.gamevault.R

/**
 * Nunito (SIL OFL, res/font/nunito.ttf) is a variable font whose default
 * instance is ExtraLight. Each weight we use is registered with its own `wght`
 * axis value, so Bold (700) and Heavy (800) render as real weights, not faux
 * bold. Font variations need API 26; older devices use the system font.
 */
private val RoundedWeights = listOf(500, 600, 700, 800, 900)

val NunitoFamily: FontFamily = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
    FontFamily(
        RoundedWeights.map { w ->
            Font(
                R.font.nunito,
                weight = FontWeight(w),
                variationSettings = FontVariation.Settings(FontVariation.weight(w)),
            )
        },
    )
} else {
    FontFamily.Default
}

/** The seven Tabletop type roles (DESIGN_LANGUAGE.md §4), built from the tokens. */
@Immutable
data class VaultType(
    val display: TextStyle,
    val title: TextStyle,
    val headline: TextStyle,
    val body: TextStyle,
    val callout: TextStyle,
    val caption: TextStyle,
    val numeric: TextStyle,
)

private val TrimNone = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

private fun Tokens.TextStyleToken.toStyle(tracking: Float = 0f) = TextStyle(
    fontFamily = if (rounded) NunitoFamily else FontFamily.Default,
    fontSize = size,
    lineHeight = lineHeight,
    fontWeight = FontWeight(weight),
    letterSpacing = tracking.em,
    // Nunito's default figures are already equal-width; tnum covers the system font.
    fontFeatureSettings = if (monospacedDigits) "tnum" else null,
    lineHeightStyle = TrimNone,
)

val AppType: VaultType = with(Tokens.Typography) {
    VaultType(
        // Tight tracking on the two big roles (§4: -0.5 to -1%).
        display = display.toStyle(tracking = -0.01f),
        title = title.toStyle(tracking = -0.005f),
        headline = headline.toStyle(),
        body = body.toStyle(),
        callout = callout.toStyle(),
        caption = caption.toStyle(),
        numeric = numeric.toStyle(),
    )
}

/** Material's roles mapped onto ours, so stock components pick up the brand type. */
internal val MaterialTypography: Typography = Typography().let { base ->
    val t = AppType
    base.copy(
        displayLarge = t.display,
        displayMedium = t.display,
        displaySmall = t.display,
        headlineLarge = t.display,
        headlineMedium = t.title,
        headlineSmall = t.title,
        titleLarge = t.title,
        titleMedium = t.headline,
        titleSmall = t.callout.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = t.body,
        bodyMedium = t.callout.copy(fontWeight = FontWeight.Normal),
        bodySmall = t.caption.copy(fontWeight = FontWeight.Normal),
        labelLarge = t.callout,
        labelMedium = t.caption,
        labelSmall = t.caption,
    )
}
