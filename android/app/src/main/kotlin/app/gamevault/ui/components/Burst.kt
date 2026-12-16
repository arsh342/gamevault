package app.gamevault.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private const val BURST_MS = 900
private const val PIECES = 26

private class Bit(
    val angle: Float,
    val speed: Float,
    val spin: Float,
    val size: Float,
    val shape: Int,
    val colorIndex: Int,
    val tilt: Float,
)

/**
 * A short burst of paper-cut shapes (§7, result card): squares, triangles,
 * discs and strips with lips, thrown up from [origin] (fractions of the
 * canvas) and falling under gravity, gone in under a second. Shown only
 * without Reduce Motion; [key] restarts it.
 */
@Composable
fun PaperBurst(colors: List<Color>, key: Any, modifier: Modifier = Modifier, origin: Offset = Offset(0.5f, 0.45f)) {
    val vault = VaultTheme.colors
    val tertiary = MaterialTheme.colorScheme.tertiary
    val success = if (vault.isDark) Tokens.Dark.success else Tokens.Light.success
    // Festive palette: caller colours first (game accent leads), then the
    // full seat palette plus brand/danger/success/tertiary roles, exactly
    // de-duplicated. All roles resolve light/dark via VaultTheme/Tokens.
    val palette = remember(colors, vault, tertiary) {
        (colors + vault.seats + listOf(vault.brand, success, vault.danger, tertiary)).distinct()
    }
    val t = remember(key) { Animatable(0f) }
    val bits = remember(key) {
        val r = Random(key.hashCode())
        List(PIECES) { index ->
            Bit(
                angle = (-90f + r.nextFloat() * 150f - 75f),
                speed = 0.55f + r.nextFloat() * 0.6f,
                spin = (r.nextFloat() - 0.5f) * 720f,
                size = 7f + r.nextFloat() * 7f,
                shape = r.nextInt(4),
                // Pure function of particle index: cycles evenly (2-3 pieces
                // per colour) instead of a seeded pick that can cluster.
                colorIndex = index,
                tilt = r.nextFloat() * 360f,
            )
        }
    }
    LaunchedEffect(key) { t.animateTo(1f, tween(BURST_MS, easing = LinearEasing)) }
    Canvas(modifier.clearAndSetSemantics {}) {
        val p = t.value
        if (p >= 1f) return@Canvas
        val o = Offset(size.width * origin.x, size.height * origin.y)
        val reach = size.minDimension * 0.75f
        val gravity = size.minDimension * 1.4f
        val alpha = if (p < 0.7f) 1f else 1f - (p - 0.7f) / 0.3f
        bits.forEach { b ->
            val rad = Math.toRadians(b.angle.toDouble())
            // Fast out, slowing, then gravity takes over.
            val travel = reach * b.speed * (1f - (1f - p) * (1f - p))
            val pos = Offset(
                o.x + (cos(rad) * travel).toFloat(),
                o.y + (sin(rad) * travel).toFloat() + gravity * p * p * 0.5f,
            )
            val s = b.size.dp.toPx()
            val base = palette[Math.floorMod(b.colorIndex, palette.size)]
            val face = base.copy(alpha = alpha)
            val lip = androidx.compose.ui.graphics.lerp(base, Color.Black, 0.3f).copy(alpha = alpha)
            rotate(b.tilt + b.spin * p, pos) {
                val path = when (b.shape) {
                    0 -> roundRectPath(Rect(pos, s * 0.6f), s * 0.15f)
                    1 -> polygonPath(listOf(Offset(pos.x, pos.y - s * 0.7f), Offset(pos.x + s * 0.65f, pos.y + s * 0.45f), Offset(pos.x - s * 0.65f, pos.y + s * 0.45f)))
                    2 -> circlePath(pos, s * 0.55f)
                    else -> roundRectPath(Rect(pos.x - s, pos.y - s * 0.25f, pos.x + s, pos.y + s * 0.25f), s * 0.25f)
                }
                drawTactile(path, face, lip, s * 0.18f, highlight = false)
            }
        }
    }
}
