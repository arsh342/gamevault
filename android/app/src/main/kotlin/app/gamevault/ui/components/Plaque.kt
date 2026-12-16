package app.gamevault.ui.components
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gamevault.ui.theme.Tokens

/**
 * A player's plaque: a Material card with the seat's mark, name, a detail
 * line and the score. The seat to move gets the secondaryContainer tone;
 * while the AI thinks, the Expressive LoadingIndicator turns beside the score.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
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
    val scheme = MaterialTheme.colorScheme
    val reduceMotion = LocalReduceMotion.current
    val container by animateColorAsState(
        if (active) scheme.secondaryContainer else scheme.surfaceContainerHigh,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "plaque",
    )
    val content = if (active) scheme.onSecondaryContainer else scheme.onSurface
    Card(
        modifier = modifier.semantics(mergeDescendants = true) { if (stateLabel != null) stateDescription = stateLabel },
        shape = CircleShape,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.m),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        ) {
            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { token() }
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) content else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
            if (thinking) LoadingIndicator(Modifier.size(32.dp), color = scheme.primary)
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
                    Text(value.toString(), style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"))
                }
            }
        }
    }
}
