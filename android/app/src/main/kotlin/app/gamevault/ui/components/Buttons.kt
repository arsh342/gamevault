package app.gamevault.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultColors
import app.gamevault.ui.theme.VaultTheme

/** The button looks from §5. */
sealed interface SlabStyle {
    /** Ink slab with an onInk label: the one main action on a screen. */
    data object Primary : SlabStyle

    /** surfaceRaised slab with a neutral lip (border in light, darkened face in dark). */
    data object Secondary : SlabStyle

    /** A secondary slab whose label is danger-coloured (destructive actions). */
    data object Danger : SlabStyle

    /** The game's own ink, for its primary actions inside its screens. */
    data class Game(val id: String) : SlabStyle
}

internal data class SlabColors(val face: Color, val lip: Color, val content: Color, val outline: Color?)

internal fun SlabStyle.colors(c: VaultColors): SlabColors = when (this) {
    SlabStyle.Primary -> SlabColors(c.ink, c.lip(c.ink), c.onInk, null)
    SlabStyle.Secondary -> SlabColors(c.surfaceRaised, c.neutralLip(c.surfaceRaised), c.textPrimary, if (c.isDark) c.border else null)
    SlabStyle.Danger -> SlabColors(c.surfaceRaised, c.neutralLip(c.surfaceRaised), c.danger, if (c.isDark) c.border else null)
    is SlabStyle.Game -> c.gameAccent(id).let { SlabColors(it, c.lip(it), c.gameOnAccent(id), null) }
}

private val ButtonMinHeight = 52.dp

/** Pill slab button with an optional leading icon (§5 "Button"). */
@Composable
fun SlabButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: SlabStyle = SlabStyle.Primary,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
) {
    val colors = style.colors(VaultTheme.colors)
    Slab(
        onClick = onClick,
        face = colors.face,
        lip = colors.lip,
        outline = colors.outline,
        shape = RoundedCornerShape(Tokens.Radius.pill),
        enabled = enabled,
        contentColor = colors.content,
        modifier = modifier.heightIn(min = ButtonMinHeight),
    ) {
        Row(
            Modifier.padding(horizontal = Tokens.Space.l, vertical = Tokens.Space.s),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp), tint = colors.content)
                Spacer(Modifier.width(Tokens.Space.s))
            }
            Text(
                text,
                style = VaultTheme.type.headline,
                color = colors.content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** A 48dp circular secondary slab with one icon (§5 "Icon button"). */
@Composable
fun SlabIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    enabled: Boolean = true,
    style: SlabStyle = SlabStyle.Secondary,
) {
    val colors = style.colors(VaultTheme.colors)
    Slab(
        onClick = onClick,
        face = colors.face,
        lip = colors.lip,
        outline = colors.outline,
        shape = CircleShape,
        enabled = enabled,
        contentColor = colors.content,
        modifier = modifier
            .size(size)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp), tint = colors.content)
        }
    }
}
