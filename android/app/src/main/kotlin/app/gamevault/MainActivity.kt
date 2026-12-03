package app.gamevault

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.feedback.FeedbackEvent
import app.gamevault.ui.AppRoot
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.TactileFeedback
import app.gamevault.ui.components.rememberReduceMotion
import app.gamevault.ui.debug.CoverSheet
import app.gamevault.ui.theme.GameVaultTheme
import app.gamevault.ui.theme.isAppInDarkTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as GameVaultApp
        // Debug builds can open review screens directly (see CoverSheet).
        val debugScreen = if (BuildConfig.DEBUG) intent.getStringExtra("debugScreen") else null
        setContent {
            val settings by app.settings.settings.collectAsStateWithLifecycle()
            val dynamicColor by app.prefs.dynamicColor.collectAsStateWithLifecycle()
            val dark = isAppInDarkTheme(settings.theme)
            // System bar icons follow the app theme, which may differ from the system's.
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            GameVaultTheme(darkTheme = dark, dynamicColor = dynamicColor) {
                TabletopProviders(app) {
                    when (debugScreen) {
                        "covers" -> CoverSheet(large = false)
                        "covers-large" -> CoverSheet(large = true)
                        else -> AppRoot(app)
                    }
                }
            }
        }
    }
}

/** Reduce Motion and press/reject haptics (which follow the haptics setting). */
@Composable
private fun TabletopProviders(app: GameVaultApp, content: @Composable () -> Unit) {
    val view = LocalView.current
    val tactile = remember(view) {
        object : TactileFeedback {
            override fun reject() = app.feedback.play(FeedbackEvent.Reject, view)
        }
    }
    CompositionLocalProvider(
        LocalReduceMotion provides rememberReduceMotion(),
        LocalTactileFeedback provides tactile,
        content = content,
    )
}
