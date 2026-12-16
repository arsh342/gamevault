package app.gamevault.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Progressive edge fades (Pods/One UI style): the page background colour
 * fades in at the very top/bottom edges so content dissolves under the
 * status bar and tab bar instead of cutting off hard. Purely decorative —
 * no pointer input, touches pass through.
 */
@Composable
fun TopEdgeFade(modifier: Modifier = Modifier) {
    val bg = MaterialTheme.colorScheme.background
    Box(
        modifier.background(
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to bg.copy(alpha = 0.95f),
                    0.6f to bg.copy(alpha = 0.75f),
                    1f to Color.Transparent,
                ),
            ),
        ),
    )
}

/**
 * Bottom fade, matching the top edge treatment while staying transparent
 * across most of the game surface. Scroll-under clearance is the content's
 * own bottom padding, not this fade.
 */
@Composable
fun BottomEdgeFade(modifier: Modifier = Modifier) {
    val bg = MaterialTheme.colorScheme.background
    Box(
        modifier.background(
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to Color.Transparent,
                    0.55f to bg.copy(alpha = 0.22f),
                    1f to bg.copy(alpha = 0.9f),
                ),
            ),
        ),
    )
}
