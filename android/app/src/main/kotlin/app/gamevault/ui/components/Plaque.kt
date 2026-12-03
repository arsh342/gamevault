package app.gamevault.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gamevault.ui.theme.tokenShadow
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme

/**
 * A player's plaque (§5): seat token, name and a number. The active seat
 * gets a 3dp marigold bar and a gentle 1.03 scale; while the AI thinks, three
 * dots bounce where the detail line was.
 */
@Composable
fun Plaque(
    name: String,
    detail: String,
    token: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    score: Int? = null,
    active: Boolean = false,
    thinking: Boolean = false,
    stateLabel: String? = null,
) {
    val colors = VaultTheme.colors
    val type = VaultTheme.type
    val reduceMotion = LocalReduceMotion.current
    val scale by animateFloatAsState(
        targetValue = if (active && !reduceMotion) 1.03f else 1f,
        animationSpec = if (reduceMotion) snap() else VaultMotion.press(),
        label = "plaqueScale",
    )
    val bar by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = if (reduceMotion) tween(Tokens.Motion.quickMs) else VaultMotion.press(),
        label = "plaqueBar",
    )
    val shape = RoundedCornerShape(Tokens.Radius.l)
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (!colors.isDark) {
                    Modifier.tokenShadow(shape, Tokens.Elevation.card)
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(colors.surfaceRaised)
            .then(if (colors.isDark) Modifier.border(1.dp, colors.border, shape) else Modifier)
            .semantics(mergeDescendants = true) { if (stateLabel != null) stateDescription = stateLabel },
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Tokens.Space.m, end = Tokens.Space.l, top = Tokens.Space.m, bottom = Tokens.Space.m + Tokens.Space.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        ) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { token() }
            Column(Modifier.weight(1f)) {
                Text(name, style = type.headline, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detailHeight = with(LocalDensity.current) { type.caption.lineHeight.toDp() }
                Box(Modifier.heightIn(min = detailHeight), contentAlignment = Alignment.CenterStart) {
                    if (thinking) {
                        ThinkingDots(colors.textSecondary)
                    } else {
                        Text(detail, style = type.caption, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (score != null) {
                AnimatedContent(
                    targetState = score,
                    transitionSpec = {
                        if (reduceMotion) {
                            fadeIn(tween(Tokens.Motion.quickMs)) togetherWith fadeOut(tween(Tokens.Motion.quickMs))
                        } else {
                            (slideInVertically { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut())
                        }
                    },
                    label = "score",
                ) { value ->
                    Text(value.toString(), style = type.numeric, color = colors.textPrimary)
                }
            }
        }
        // The active-turn bar along the bottom edge.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = Tokens.Space.l)
                .fillMaxWidth(bar.coerceAtLeast(0.001f))
                .height(3.dp)
                .graphicsLayer { alpha = bar }
                .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                .background(colors.brand),
        )
    }
}

/** Three dots that bounce in turn (or pulse, with Reduce Motion). */
@Composable
fun ThinkingDots(color: Color, modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val t = rememberInfiniteTransition(label = "thinking")
    val phase by t.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Restart),
        label = "phase",
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            // Each dot hops once per cycle, a third of a beat after the previous.
            val local = ((phase - i * 0.18f) % 1f + 1f) % 1f
            val hop = if (local < 0.36f) kotlin.math.sin(local / 0.36f * Math.PI).toFloat() else 0f
            Spacer(
                Modifier
                    .graphicsLayer {
                        if (reduceMotion) alpha = 0.4f + 0.6f * hop else translationY = -hop * 4.dp.toPx()
                    }
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}
