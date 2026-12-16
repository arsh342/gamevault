package app.gamevault.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun TextStyle.weighted(weight: FontWeight) = copy(fontWeight = weight)

/**
 * Type scale (DESIGN_LANGUAGE.md §9, One UI direction): the system font in
 * every role (no bundled brand font), with One UI sizes and tracking
 * (titleLarge 22sp, bodyLarge 17/23).
 */
val AppTypography: Typography =
    Typography().let { m ->
        m.copy(
            displayLarge =
            m.displayLarge
                .copy(
                    fontSize = 57.sp,
                    lineHeight = 64.sp,
                    letterSpacing = (-0.5).sp,
                ).weighted(FontWeight.SemiBold),
            displayMedium =
            m.displayMedium
                .copy(
                    fontSize = 45.sp,
                    lineHeight = 52.sp,
                    letterSpacing = (-0.25).sp,
                ).weighted(FontWeight.SemiBold),
            displaySmall = m.displaySmall.copy(fontSize = 36.sp, lineHeight = 44.sp).weighted(FontWeight.SemiBold),
            headlineLarge = m.headlineLarge.copy(fontSize = 32.sp, lineHeight = 40.sp).weighted(FontWeight.SemiBold),
            headlineMedium = m.headlineMedium.copy(fontSize = 28.sp, lineHeight = 36.sp).weighted(FontWeight.SemiBold),
            headlineSmall = m.headlineSmall.copy(fontSize = 24.sp, lineHeight = 32.sp).weighted(FontWeight.SemiBold),
            displayLargeEmphasized =
            m.displayLargeEmphasized
                .copy(
                    fontSize = 57.sp,
                    lineHeight = 64.sp,
                    letterSpacing = (-0.5).sp,
                ).weighted(FontWeight.Bold),
            displayMediumEmphasized =
            m.displayMediumEmphasized
                .copy(
                    fontSize = 45.sp,
                    lineHeight = 52.sp,
                    letterSpacing = (-0.25).sp,
                ).weighted(FontWeight.Bold),
            displaySmallEmphasized = m.displaySmallEmphasized.copy(fontSize = 36.sp, lineHeight = 44.sp).weighted(FontWeight.Bold),
            headlineLargeEmphasized = m.headlineLargeEmphasized.copy(fontSize = 32.sp, lineHeight = 40.sp).weighted(FontWeight.Bold),
            headlineMediumEmphasized = m.headlineMediumEmphasized.copy(fontSize = 28.sp, lineHeight = 36.sp).weighted(FontWeight.Bold),
            headlineSmallEmphasized = m.headlineSmallEmphasized.copy(fontSize = 24.sp, lineHeight = 32.sp).weighted(FontWeight.Bold),
            titleLarge = m.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp).weighted(FontWeight.SemiBold),
            titleMedium =
            m.titleMedium
                .copy(
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    letterSpacing = 0.15.sp,
                ).weighted(FontWeight.SemiBold),
            titleSmall = m.titleSmall.copy(fontSize = 13.sp, lineHeight = 18.sp).weighted(FontWeight.Medium),
            bodyLarge = m.bodyLarge.copy(fontSize = 17.sp, lineHeight = 23.sp),
            bodyMedium = m.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
            bodySmall = m.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
            labelLarge =
            m.labelLarge.copy(
                fontSize = 14.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.1.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            labelMedium =
            m.labelMedium.copy(
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.5.sp,
                fontWeight = FontWeight.Medium,
            ),
            labelSmall =
            m.labelSmall.copy(
                fontSize = 11.sp,
                lineHeight = 13.sp,
                letterSpacing = 0.5.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
    }
