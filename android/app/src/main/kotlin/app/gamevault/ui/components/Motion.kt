package app.gamevault.ui.components

import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import app.gamevault.ui.theme.Tokens
import kotlin.math.PI

/**
 * True when the person turned animations off (Settings > Accessibility >
 * Remove animations, or animator duration scale 0). Movement is then replaced
 * by short fades or nothing.
 */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** Provided once at the root, read by every tactile component. */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** Light haptics for presses and rejects; the implementation follows the haptics setting. */
interface TactileFeedback {
    fun press()
    fun reject()

    companion object {
        val None = object : TactileFeedback {
            override fun press() = Unit
            override fun reject() = Unit
        }
    }
}

val LocalTactileFeedback = staticCompositionLocalOf { TactileFeedback.None }

/**
 * Springs from the tokens. The tokens use the SwiftUI convention (response in
 * seconds, damping fraction); Compose wants stiffness, which is (2π / response)².
 */
object VaultMotion {
    private fun stiffness(responseSeconds: Float): Float {
        val w = (2 * PI / responseSeconds).toFloat()
        return w * w
    }

    /** Slab press and release. */
    fun <T> press(): AnimationSpec<T> =
        spring(dampingRatio = Tokens.Motion.springDamping, stiffness = stiffness(Tokens.Motion.springResponse))

    /** A piece landing, with a small overshoot. */
    fun <T> piece(): AnimationSpec<T> = spring(
        dampingRatio = Tokens.Motion.pieceSpringDamping,
        stiffness = stiffness(Tokens.Motion.pieceSpringResponse),
    )

    /** What every movement becomes with Reduce Motion: a short fade or a snap. */
    fun <T> reduced(): AnimationSpec<T> = tween(Tokens.Motion.quickMs)
}
