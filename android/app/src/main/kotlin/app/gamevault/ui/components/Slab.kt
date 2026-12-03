package app.gamevault.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.gamevault.ui.theme.tokenShadow
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme

/**
 * The look of a slab with no behaviour: a face on top of a lip of the same
 * shape [lipDepth] below it, plus a 1px top highlight. [press] 0 = raised,
 * 1 = pushed flush with the lip (the face has moved down by [lipDepth]).
 *
 * The total height is the face plus [lipDepth], so pressing never moves layout.
 */
@Composable
fun SlabSurface(
    press: Float,
    face: Color,
    lip: Color,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Tokens.Radius.l),
    lipDepth: Dp = Tokens.Tactile.lipDepth,
    /** 1px outline around the face; dark mode uses it instead of shadows. */
    outline: Color? = null,
    /** Warm light-mode shadow under the slab (cards). */
    elevated: Boolean = false,
    showLip: Boolean = true,
    contentColor: Color = LocalContentColor.current,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = VaultTheme.colors
    Box(modifier, propagateMinConstraints = true) {
        if (showLip) {
            Box(
                Modifier
                    .matchParentSize()
                    .padding(top = lipDepth)
                    .then(
                        if (elevated && !colors.isDark) {
                            Modifier.tokenShadow(shape, Tokens.Elevation.card)
                        } else {
                            Modifier
                        },
                    )
                    .background(lip, shape),
            )
        }
        Box(
            Modifier
                .padding(bottom = lipDepth)
                .graphicsLayer { translationY = press * lipDepth.toPx() }
                .clip(shape)
                .background(face)
                .drawBehind {
                    // A 1px highlight just inside the top edge.
                    val o = shape.createOutline(size, layoutDirection, this)
                    clipRect(bottom = size.height * 0.5f) {
                        translate(top = 1.dp.toPx()) {
                            drawOutline(o, Color.White.copy(alpha = Tokens.Tactile.highlightOpacity * face.alpha * (1f - press * 0.5f)), style = Stroke(2.dp.toPx()))
                        }
                    }
                }
                .then(if (outline != null) Modifier.border(1.dp, outline, shape) else Modifier),
            propagateMinConstraints = true,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
        }
    }
}

/**
 * The base pressable: a raised slab that physically goes down when pressed
 * (spring from the tokens, plus a light haptic). Disabled slabs are flat at
 * 40% opacity. A keyboard focus ring appears around it when focused.
 */
@Composable
fun Slab(
    onClick: () -> Unit,
    face: Color,
    modifier: Modifier = Modifier,
    lip: Color = VaultTheme.colors.lip(face),
    shape: Shape = RoundedCornerShape(Tokens.Radius.l),
    lipDepth: Dp = Tokens.Tactile.lipDepth,
    enabled: Boolean = true,
    outline: Color? = null,
    elevated: Boolean = false,
    haptic: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = Role.Button,
    contentColor: Color = LocalContentColor.current,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val reduceMotion = LocalReduceMotion.current
    val feedback = LocalTactileFeedback.current
    val colors = VaultTheme.colors
    val press by animateFloatAsState(
        targetValue = if (!enabled || pressed) 1f else 0f,
        animationSpec = if (reduceMotion) snap() else VaultMotion.press(),
        label = "slabPress",
    )
    SlabSurface(
        press = press,
        face = face,
        lip = lip,
        shape = shape,
        lipDepth = lipDepth,
        outline = outline,
        elevated = elevated && enabled,
        showLip = enabled,
        contentColor = contentColor,
        modifier = modifier
            .then(if (enabled) Modifier else Modifier.graphicsLayer { alpha = 0.4f })
            .then(if (focused) Modifier.border(2.dp, colors.focus, shape) else Modifier)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                onClickLabel = onClickLabel,
                role = role,
            ) {
                if (haptic) feedback.press()
                onClick()
            },
        content = content,
    )
}
