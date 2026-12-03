package app.gamevault.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme

/**
 * Segmented choice (§5 "Chip", pressable): a sunken track whose selected
 * option rises into a mini slab. Each option is a radio button for TalkBack.
 * [itemContent] replaces the text label, e.g. to show real pieces.
 */
@Composable
fun <T> SlabPicker(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier,
    minItemHeight: Dp = 48.dp,
    cornerRadius: Dp = Tokens.Radius.pill,
    itemContent: (@Composable (option: T, selected: Boolean) -> Unit)? = null,
) {
    val colors = VaultTheme.colors
    val reduceMotion = LocalReduceMotion.current
    val feedback = LocalTactileFeedback.current
    val trackShape = RoundedCornerShape(cornerRadius)
    Row(
        modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(trackShape)
            .background(colors.surfaceSunken)
            .padding(Tokens.Space.xs)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val rise by animateFloatAsState(
                targetValue = if (isSelected) 1f else 0f,
                animationSpec = if (reduceMotion) snap() else VaultMotion.press(),
                label = "segmentRise",
            )
            val text = label(option)
            SlabSurface(
                press = 1f - rise,
                face = colors.surfaceRaised.copy(alpha = rise),
                lip = colors.neutralLip(colors.surfaceRaised).copy(alpha = rise),
                outline = if (colors.isDark && isSelected) colors.border else null,
                shape = RoundedCornerShape((cornerRadius - Tokens.Space.xs).coerceAtLeast(0.dp)),
                contentColor = if (isSelected) colors.textPrimary else colors.textSecondary,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = minItemHeight)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = {
                            if (!isSelected) {
                                feedback.press()
                                onSelect(option)
                            }
                        },
                    ),
            ) {
                // Keep labels level across the row: undo the sunk face's offset for the content.
                Box(
                    Modifier.graphicsLayer { translationY = -(1f - rise) * Tokens.Tactile.lipDepth.toPx() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (itemContent != null) {
                        itemContent(option, isSelected)
                    } else {
                        Text(
                            text,
                            style = VaultTheme.type.callout.copy(fontFamily = VaultTheme.type.headline.fontFamily),
                            fontWeight = VaultTheme.type.headline.fontWeight,
                            color = if (isSelected) colors.textPrimary else colors.textSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.xs),
                        )
                    }
                }
            }
        }
    }
}
