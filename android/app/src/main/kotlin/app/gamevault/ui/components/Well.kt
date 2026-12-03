package app.gamevault.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme

/**
 * A recessed area for boards and pads (§5 "Well"): surfaceSunken with an
 * inner shadow of `wellInset` along the top edge. Not pressable.
 */
@Composable
fun Well(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Tokens.Radius.l),
    color: Color = VaultTheme.colors.surfaceSunken,
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = VaultTheme.colors.isDark
    Box(
        modifier
            .clip(shape)
            .background(color)
            .innerShadow(
                shape,
                Shadow(
                    radius = Tokens.Tactile.wellInset * 2,
                    color = Color.Black,
                    offset = DpOffset(0.dp, Tokens.Tactile.wellInset),
                    alpha = if (dark) 0.7f else 0.16f,
                ),
            ),
        content = content,
    )
}

/**
 * A flat pill label in caption text (§5 "Chip"), for modes, difficulty and
 * status. Use textSecondary on sunken paper (textTertiary fails contrast there).
 */
@Composable
fun Chip(
    text: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    iconTint: Color = VaultTheme.colors.textSecondary,
    container: Color = VaultTheme.colors.surfaceSunken,
    contentColor: Color = VaultTheme.colors.textSecondary,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(Tokens.Radius.pill))
            .background(container)
            .padding(horizontal = Tokens.Space.s + Tokens.Space.xxs, vertical = Tokens.Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(14.dp), tint = iconTint)
        Text(text, style = VaultTheme.type.caption, color = contentColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
