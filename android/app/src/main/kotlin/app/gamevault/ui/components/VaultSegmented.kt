package app.gamevault.ui.components
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.theme.Tokens

/**
 * One UI-style pill segmented control: 56dp surface track (28dp radius) with a
 * sliding 24dp highlight (250ms tween). Tap-only (Pods pattern).
 */
@Composable
fun <T> VaultSegmented(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    dotColors: List<androidx.compose.ui.graphics.Color?> = emptyList(),
) {
    val tactile = LocalTactileFeedback.current
    val reduceMotion = LocalReduceMotion.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val containerWidth = maxWidth
        // Keep small choice sets (especially difficulty and theme) on one
        // width-adaptive row. Only larger sets such as Word Search themes
        // wrap into chips to keep them usable on phones.
        val chunkColumns = if (options.size > 4) 3 else 0
        if (chunkColumns > 0) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.withIndex().chunked(chunkColumns).forEach { rowOptions ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowOptions.forEach { (index, option) ->
                            val (value, label) = option
                            val isSelected = value == selected
                            val chipInteraction = remember(index) { MutableInteractionSource() }
                            val chipPressed by chipInteraction.collectIsPressedAsState()
                            val chipPressScale by animateFloatAsState(
                                if (chipPressed && !reduceMotion) 0.97f else 1f,
                                spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
                                label = "segmentPress",
                            )
                            val chipBg by animateColorAsState(
                                targetValue = if (isSelected) {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                animationSpec = if (reduceMotion) {
                                    VaultMotion.reduced()
                                } else {
                                    tween(Tokens.Motion.quickMs)
                                },
                                label = "segmentChip",
                            )
                            Box(
                                Modifier
                                    .weight(1f)
                                    .graphicsLayer {
                                        scaleX = chipPressScale
                                        scaleY = chipPressScale
                                    }
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(chipBg, RoundedCornerShape(24.dp))
                                    .selectable(
                                        selected = isSelected,
                                        interactionSource = chipInteraction,
                                        role = Role.RadioButton,
                                    ) {
                                        if (!isSelected) tactile.select()
                                        onSelect(value)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val dot = dotColors.getOrNull(index)
                                    if (dot != null) {
                                        Box(
                                            Modifier.size(14.dp).background(dot, androidx.compose.foundation.shape.CircleShape),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 18.sp),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                        repeat(chunkColumns - rowOptions.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            return@BoxWithConstraints
        }
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(MaterialTheme.colorScheme.surface),
        ) {
            val itemWidth = containerWidth / options.size
            val index = options.indexOfFirst { it.first == selected }
            val highlightOffset by animateDpAsState(
                targetValue = itemWidth * index.coerceAtLeast(0),
                animationSpec = if (reduceMotion) {
                    VaultMotion.reduced()
                } else {
                    tween(250, easing = FastOutSlowInEasing)
                },
                label = "segmentHighlight",
            )
            Box(Modifier.fillMaxWidth()) {
                if (index >= 0) {
                    // RTL-safe as-is: CenterStart + the Row both mirror, and
                    // Modifier.offset(x) is layout-direction aware (positive x
                    // moves toward End). Do not sign-flip the offset.
                    Box(
                        Modifier
                            .align(Alignment.CenterStart)
                            .offset(x = highlightOffset)
                            .width(itemWidth)
                            .heightIn(min = 48.dp)
                            .background(
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                RoundedCornerShape(24.dp),
                            ),
                    )
                }
                Row(Modifier.fillMaxWidth().align(Alignment.CenterStart)) {
                    options.forEachIndexed { optionIndex, (value, label) ->
                        val isSelected = value == selected
                        val itemInteraction = remember(optionIndex) { MutableInteractionSource() }
                        val itemPressed by itemInteraction.collectIsPressedAsState()
                        val itemPressScale by animateFloatAsState(
                            if (itemPressed && !reduceMotion) 0.97f else 1f,
                            spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
                            label = "segmentPress",
                        )
                        Box(
                            Modifier
                                .weight(1f)
                                .graphicsLayer {
                                    scaleX = itemPressScale
                                    scaleY = itemPressScale
                                }
                                .padding(4.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .selectable(
                                    selected = isSelected,
                                    interactionSource = itemInteraction,
                                    role = Role.RadioButton,
                                ) {
                                    if (!isSelected) tactile.select()
                                    onSelect(value)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val dot = dotColors.getOrNull(optionIndex)
                                if (dot != null) {
                                    Box(
                                        Modifier.size(14.dp).background(dot, androidx.compose.foundation.shape.CircleShape),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 18.sp),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
