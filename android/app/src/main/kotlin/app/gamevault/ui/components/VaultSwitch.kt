package app.gamevault.ui.components
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.theme.VaultTheme

/**
 * One UI-style switch (clean-room reimplementation of the Pods pattern):
 * 40x22dp pill track, 18dp thumb inset 2dp, primary when on, 150ms motion,
 * toggle haptic. Used for Settings rows instead of the M3 Switch.
 */
@Composable
fun VaultSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val tactile = LocalTactileFeedback.current
    val reduceMotion = LocalReduceMotion.current
    val isDark = VaultTheme.colors.isDark
    val trackColor by animateColorAsState(
        targetValue = if (!enabled) {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
        } else if (checked) {
            MaterialTheme.colorScheme.primary
        } else if (isDark) {
            Color(0xFF848487)
        } else {
            Color(0xFFC4C4C8)
        },
        animationSpec = if (reduceMotion) VaultMotion.reduced() else tween(150),
        label = "switchTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        animationSpec = if (reduceMotion) {
            VaultMotion.reduced()
        } else {
            tween(150, easing = FastOutSlowInEasing)
        },
        label = "switchThumb",
    )
    Box(
        modifier = modifier
            .semantics { role = Role.Switch }
            .clickable(enabled = enabled, role = Role.Switch) {
                tactile.select()
                onCheckedChange(!checked)
            }
            .padding(2.dp)
            .size(40.dp, 22.dp)
            .background(trackColor, CircleShape),
        contentAlignment = Alignment.CenterStart,
    ) {
        // RTL-safe as-is: CenterStart mirrors, and Modifier.offset(x) is
        // layout-direction aware (positive x moves toward End), so the thumb
        // travels Start->End in both directions. Do not sign-flip the offset.
        Box(
            Modifier
                .offset(x = thumbOffset)
                .size(18.dp)
                .background(Color(0xFFFAFAFA), CircleShape),
        )
    }
}
