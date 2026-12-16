package app.gamevault.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.gamevault.R
import app.gamevault.ui.theme.Tokens

/**
 * Full-screen pass-and-play cover for hidden-information games: shown
 * between turns in local all-human play so the player who just finished
 * cannot peek at the next player's hand or dice. The only tap target is
 * the centred ready button; the rest of the surface is inert. Callers own
 * the cover state (when the seat to move changes) and clear it from
 * [onReady]; this composable is pure UI. Vs-AI and solo games never show
 * it.
 */
@Composable
fun PassDeviceCover(playerName: String, onReady: () -> Unit) {
    // Callers show/hide this with if{}: fade+rise in on entry so the cover
    // does not teleport over the board (exit stays caller-controlled).
    // With Reduce Motion it appears instantly.
    val reduceMotion = LocalReduceMotion.current
    var entered by remember { mutableStateOf(reduceMotion) }
    LaunchedEffect(Unit) { entered = true }
    val entrance by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(if (reduceMotion) 0 else Tokens.Motion.standardMs),
        label = "passCoverEnter",
    )
    val enterPx = with(LocalDensity.current) { 18.dp.toPx() }
    Surface(
        Modifier.fillMaxSize().graphicsLayer {
            alpha = entrance
            translationY = (1f - entrance) * enterPx
        },
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = Tokens.Space.xl, vertical = Tokens.Space.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_person),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp),
            )
            Text(
                text = stringResource(R.string.pass_to_player, playerName),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = Tokens.Space.m)
                    .semantics { heading() },
            )
            VaultButton(
                onClick = onReady,
                modifier = Modifier.padding(top = Tokens.Space.xl),
            ) {
                Text(stringResource(R.string.pass_ready_hint))
            }
        }
    }
}
