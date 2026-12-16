package app.gamevault.ui.components
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
    var reduced by remember(context) {
        mutableStateOf(
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f,
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    reduced = Settings.Global.getFloat(
                        context.contentResolver,
                        Settings.Global.ANIMATOR_DURATION_SCALE,
                        1f,
                    ) == 0f
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return reduced
}

/** Provided once at the root. */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** The error haptic for an illegal tap; the implementation follows the haptics setting. */
interface TactileFeedback {
    fun reject()

    /** Selection/toggle tick; implementations gate on the haptics setting. */
    fun select() {}

    companion object {
        val None =
            object : TactileFeedback {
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

    /** A piece landing, with a small overshoot. */
    fun <T> piece(): AnimationSpec<T> = spring(
        dampingRatio = Tokens.Motion.pieceSpringDamping,
        stiffness = stiffness(Tokens.Motion.pieceSpringResponse),
    )

    /** What every movement becomes with Reduce Motion: a short fade or a snap. */
    fun <T> reduced(): AnimationSpec<T> = tween(Tokens.Motion.quickMs)
}
