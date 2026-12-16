package app.gamevault.ui.components
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.gamevault.R
import app.gamevault.ui.TopDestination
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.oneuiproject.oneui.R as OneUiR

/**
 * Floating capsule tab bar (Pods/One UI style): blurred pill over scrolling
 * content with a sliding highlight behind the selected tab. Content is the
 * haze source; the bar itself carries the blur + 90% tint.
 *
 * Window-adaptive: wide, non-portrait windows (unfolded foldables, landscape
 * phones/tablets) get a vertical bottom-right rail; everything else keeps the
 * horizontal bottom-center pill. Selection state lives in the caller, so
 * rotating/resizing only swaps the layout branch.
 */
@Composable
fun FloatingTabBar(
    selected: TopDestination,
    onSelect: (TopDestination) -> Unit,
    hazeState: HazeState,
    onSearchClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val barColor = if (VaultTheme.colors.isDark) Color(0xFF252527) else Color.White
    val tactile = LocalTactileFeedback.current
    val reduceMotion = LocalReduceMotion.current
    val containerDpSize = LocalWindowInfo.current.containerDpSize
    // Vertical rail only on wide, not-tall windows: >=600dp is above phone
    // widths (foldable inner / tablet / landscape), and aspect >= 0.75
    // excludes portrait phones/tablets. Re-read on resize/rotate, live.
    val useVertical = containerDpSize.height > 0.dp &&
        containerDpSize.width >= 600.dp &&
        containerDpSize.width.value / containerDpSize.height.value >= 0.75f
    if (useVertical) {
        VerticalFloatingTabBar(
            selected = selected,
            onSelect = onSelect,
            hazeState = hazeState,
            barColor = barColor,
            onSearchClick = onSearchClick,
            modifier = modifier,
        )
    } else {
        BoxWithConstraints(
            modifier
                .padding(horizontal = 12.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .shadow(6.dp, CircleShape)
                .clip(CircleShape)
                .hazeEffect(hazeState) {
                    blurRadius = 12.dp
                    backgroundColor = barColor
                    tints = listOf(HazeTint(barColor.copy(alpha = 0.9f)))
                    noiseFactor = 0f
                }
                .padding(4.dp),
        ) {
            val itemWidth = maxWidth / TopDestination.entries.size
            val highlightOffset by animateDpAsState(
                targetValue = itemWidth * selected.ordinal,
                animationSpec = if (reduceMotion) {
                    VaultMotion.reduced()
                } else {
                    tween(250, easing = FastOutSlowInEasing)
                },
                label = "tabHighlight",
            )
            Box(Modifier.fillMaxWidth()) {
                // RTL-safe as-is: CenterStart + the Row both mirror, and
                // Modifier.offset(x) is layout-direction aware (positive x
                // moves toward End), so the highlight lands on the selected
                // item in both directions. Do not sign-flip the offset.
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = highlightOffset)
                        .width(itemWidth)
                        .heightIn(min = 48.dp)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.11f), CircleShape),
                )
                Row(Modifier.fillMaxWidth()) {
                    TopDestination.entries.forEach { dest ->
                        val isSelected = selected == dest
                        val (label, icon) = tabVisual(dest, isSelected)
                        val tabInteraction = remember(dest) { MutableInteractionSource() }
                        val tabPressed by tabInteraction.collectIsPressedAsState()
                        val tabPressScale by animateFloatAsState(
                            if (tabPressed && !reduceMotion) 0.97f else 1f,
                            spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
                            label = "tabPress",
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer {
                                    scaleX = tabPressScale
                                    scaleY = tabPressScale
                                }
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .selectable(
                                    selected = isSelected,
                                    interactionSource = tabInteraction,
                                    role = Role.Tab,
                                    onClick = {
                                        if (!isSelected) tactile.select()
                                        onSelect(dest)
                                    },
                                )
                                .semantics {
                                    role = Role.Tab
                                    this.selected = isSelected
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            TabIcon(
                                dest = dest,
                                isSelected = isSelected,
                                icon = icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(24.dp),
                            )
                            Text(
                                text = stringResource(label),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                                    letterSpacing = 0.sp,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * (label string res, icon drawable res) for [dest]; same in both orientations.
 *
 * Games/Settings swap One UI filled/outline drawable variants. Stats was
 * meant to swap local drawables the same way, but `ic_bar_chart` and
 * `ic_bar_chart_filled` turned out to be byte-identical solid bars (same
 * pathData), so the unselected Stats icon always looked filled. The
 * unselected Stats case is therefore rendered by [StatsOutlineIcon]
 * instead (see [TabIcon]); the drawable returned here for it is unused
 * in that state and kept only so the selected state stays a plain swap.
 */
private fun tabVisual(dest: TopDestination, isSelected: Boolean): Pair<Int, Int> = when (dest) {
    TopDestination.Games ->
        R.string.nav_games to if (isSelected) OneUiR.drawable.ic_oui_game else OneUiR.drawable.ic_oui_game_outline

    TopDestination.Stats ->
        R.string.nav_stats to if (isSelected) R.drawable.ic_bar_chart_filled else R.drawable.ic_bar_chart

    TopDestination.Settings ->
        R.string.nav_settings to if (isSelected) OneUiR.drawable.ic_oui_settings else OneUiR.drawable.ic_oui_settings_outline
}

/**
 * Tab icon shared by the horizontal pill and the vertical rail, so the
 * filled/outline behaviour is identical in both orientations. Games and
 * Settings use the filled/outline drawable swap from [tabVisual]. Stats
 * uses the filled drawable when selected and the outline bars drawn by
 * [StatsOutlineIcon] when not — matching the other tabs instead of the
 * (identical, always-solid) `ic_bar_chart` drawable.
 */
@Composable
private fun TabIcon(
    dest: TopDestination,
    isSelected: Boolean,
    icon: Int,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    if (dest == TopDestination.Stats && !isSelected) {
        StatsOutlineIcon(contentDescription = contentDescription, tint = tint, modifier = modifier)
    } else {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier,
        )
    }
}

/**
 * Unselected Stats icon: the same three bars as `ic_bar_chart_filled`
 * (960-unit viewport: left 140.78..318.3 x 340.78..819.22, middle
 * 391.52..568.48 x 140.78..819.22, right 641.7..819.22 x 512.09..819.22,
 * ~53-unit corner radius) stroked instead of filled, inset by half the
 * stroke so the outer bounds match the filled icon exactly. Stroke
 * weight (1.6dp at the 24dp tab size) matches the line weight of the
 * One UI outline icons used for Games/Settings. Drawn in code here
 * because the editable surface for this fix is this file; no new
 * drawable resource is introduced.
 */
@Composable
private fun StatsOutlineIcon(
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val desc = contentDescription
    val described = if (desc != null) {
        modifier.semantics { this.contentDescription = desc }
    } else {
        modifier
    }
    Canvas(described) {
        val strokeWidth = 1.6.dp.toPx()
        val half = strokeWidth / 2f
        val unit = size.width / 960f
        val corner = CornerRadius(53f * unit)
        val bars = listOf(
            floatArrayOf(140.78f, 340.78f, 318.3f, 819.22f),
            floatArrayOf(391.52f, 140.78f, 568.48f, 819.22f),
            floatArrayOf(641.7f, 512.09f, 819.22f, 819.22f),
        )
        bars.forEach { bar ->
            val left = bar[0]
            val top = bar[1]
            val right = bar[2]
            val bottom = bar[3]
            drawRoundRect(
                color = tint,
                topLeft = Offset(left * unit + half, top * unit + half),
                size = Size((right - left) * unit - strokeWidth, (bottom - top) * unit - strokeWidth),
                cornerRadius = corner,
                style = Stroke(width = strokeWidth, join = StrokeJoin.Round),
            )
        }
    }
}

/**
 * Bottom-right vertical rail for wide windows. Slim icon-only rail: 60dp
 * wide capsule (48dp touch targets + 6dp padding each side, so the width
 * matches the ~60dp height of the horizontal phone pill), RoundedCornerShape
 * (30dp) = width/2. Same container (shadow, clip, haze) as the horizontal
 * bar. Items are centered 24dp icons with no visible labels; TalkBack gets
 * each tab's name from the icon content description. Selected item gets a
 * gray 48dp circle highlight (onSurface at 0.11 alpha, same as the
 * horizontal pill) sliding on Y.
 *
 * Search is NOT a row inside the rail: when [onSearchClick] is non-null a
 * separate 56dp circle sits BELOW the rail (12dp gap, bottom-most element
 * of the BottomEnd column, closest to the screen bottom / thumb rest). It
 * is a button, not a tab: tapping it does not change the selection.
 * Absolute overlay: the fillMaxSize Box anchors the column BottomEnd
 * without reserving layout space — content scrolls underneath, like the
 * horizontal pill. The caller already applies the bottom navigation-bar
 * inset (only Bottom side) plus 2dp, so the column adds end/bottom
 * clearance on top of that.
 */
@Composable
private fun VerticalFloatingTabBar(
    selected: TopDestination,
    onSelect: (TopDestination) -> Unit,
    hazeState: HazeState,
    barColor: Color,
    onSearchClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val tactile = LocalTactileFeedback.current
    val reduceMotion = LocalReduceMotion.current
    val searchInteraction = remember { MutableInteractionSource() }
    val searchPressed by searchInteraction.collectIsPressedAsState()
    val searchPressScale by animateFloatAsState(
        if (searchPressed && !reduceMotion) 0.97f else 1f,
        spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
        label = "searchPress",
    )
    val railShape = RoundedCornerShape(30.dp)
    // fillMaxSize overrides the caller's BottomCenter alignment so the
    // column can anchor to the bottom-end corner of the (inset) window
    // area, with Search as the bottom-most element.
    Box(modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = Tokens.Space.l, bottom = Tokens.Space.m),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Slim icon-only rail: 60dp wide = 48dp touch targets + 6dp
            // padding each side.
            Box(
                modifier = Modifier
                    .width(60.dp)
                    .shadow(6.dp, railShape)
                    .clip(railShape)
                    .hazeEffect(hazeState) {
                        blurRadius = 12.dp
                        backgroundColor = barColor
                        tints = listOf(HazeTint(barColor.copy(alpha = 0.9f)))
                        noiseFactor = 0f
                    }
                    .padding(6.dp),
            ) {
                val itemSize = 48.dp
                val highlightOffsetY by animateDpAsState(
                    targetValue = itemSize * selected.ordinal,
                    animationSpec = if (reduceMotion) {
                        VaultMotion.reduced()
                    } else {
                        tween(250, easing = FastOutSlowInEasing)
                    },
                    label = "tabHighlight",
                )
                Box(
                    Modifier
                        .width(itemSize)
                        .height(itemSize * TopDestination.entries.size),
                ) {
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .offset(y = highlightOffsetY)
                            .size(itemSize)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.11f), CircleShape),
                    )
                    Column {
                        TopDestination.entries.forEach { dest ->
                            val isSelected = selected == dest
                            val (label, icon) = tabVisual(dest, isSelected)
                            val labelText = stringResource(label)
                            val tabInteraction = remember(dest) { MutableInteractionSource() }
                            val tabPressed by tabInteraction.collectIsPressedAsState()
                            val tabPressScale by animateFloatAsState(
                                if (tabPressed && !reduceMotion) 0.97f else 1f,
                                spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
                                label = "tabPress",
                            )
                            Box(
                                modifier = Modifier
                                    .graphicsLayer {
                                        scaleX = tabPressScale
                                        scaleY = tabPressScale
                                    }
                                    .size(itemSize)
                                    .clip(CircleShape)
                                    .selectable(
                                        selected = isSelected,
                                        interactionSource = tabInteraction,
                                        role = Role.Tab,
                                        onClick = {
                                            if (!isSelected) tactile.select()
                                            onSelect(dest)
                                        },
                                    )
                                    .semantics {
                                        role = Role.Tab
                                        this.selected = isSelected
                                        contentDescription = labelText
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                TabIcon(
                                    dest = dest,
                                    isSelected = isSelected,
                                    icon = icon,
                                    contentDescription = stringResource(label),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }
                }
            }
            // Search: its own 56dp circle BELOW the rail, same container
            // styling (shadow, clip, haze) as the rail.
            if (onSearchClick != null) {
                val searchLabel = stringResource(R.string.home_search_hint)
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = searchPressScale
                            scaleY = searchPressScale
                        }
                        .size(56.dp)
                        .shadow(6.dp, CircleShape)
                        .clip(CircleShape)
                        .hazeEffect(hazeState) {
                            blurRadius = 12.dp
                            backgroundColor = barColor
                            tints = listOf(HazeTint(barColor.copy(alpha = 0.9f)))
                            noiseFactor = 0f
                        }
                        .clickable(
                            interactionSource = searchInteraction,
                            role = Role.Button,
                            onClick = {
                                tactile.select()
                                onSearchClick()
                            },
                        )
                        .semantics {
                            role = Role.Button
                            contentDescription = searchLabel
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(OneUiR.drawable.ic_oui_search),
                        contentDescription = searchLabel,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}
