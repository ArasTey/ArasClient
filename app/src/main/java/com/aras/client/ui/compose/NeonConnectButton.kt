package com.aras.client.ui.compose

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aras.client.R
import kotlin.math.max
import kotlin.math.min

/**
 * The connect button: a thin halo ring with a same-colour glyph, no filled disc.
 *
 * - Idle: ring and play glyph carry the theme accent; pressing adds a faint
 *   accent wash and a small sink.
 * - Connecting: the ring becomes a dim amber track with one rotating arc and
 *   the glyph turns amber; tapping again cancels.
 * - Connected: a filled disc in the theme's running green grows inside the
 *   ring and the glyph becomes stop.
 *
 * Colours come straight from the active theme palette (accent, amber, lit), so
 * the button follows every appearance — Glass, Normal and custom schemes — and
 * the stop glyph picks whichever ink actually contrasts with the filled disc.
 */
@Composable
fun NeonConnectButton(
    isRunning: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isConnecting: Boolean = false,
) {
    val palette = LocalGlassPalette.current
    val isTv = LocalTvMode.current
    val liquid = palette.isLiquid
    val accent = if (liquid) palette.accent else MaterialTheme.colorScheme.primary
    val pending = palette.amber
    val lit = palette.lit
    val active = isRunning || isConnecting
    val ringColor by animateColorAsState(
        targetValue = when {
            isRunning -> lit
            isConnecting -> pending
            else -> accent
        },
        animationSpec = tween(220),
        label = "connectRing",
    )
    val ink by animateColorAsState(
        targetValue = when {
            isRunning -> contentInk(lit)
            isConnecting -> pending
            else -> accent
        },
        animationSpec = tween(180),
        label = "connectInk",
    )
    // 0 = idle/connected ring, 1 = connecting track + rotating arc.
    val arcReveal by animateFloatAsState(
        targetValue = if (isConnecting) 1f else 0f,
        animationSpec = tween(180),
        label = "connectArc",
    )

    val size: Dp = if (isTv) 66.dp else if (liquid) 52.dp else 58.dp
    val ringWidth: Dp = if (isTv) 3.4.dp else 3.dp
    val ringInset = size * (0.7f / 52f)
    val discInset = size * (3f / 52f)
    val playSize: Dp = if (isTv) 30.dp else if (liquid) 24.dp else 26.dp
    val stopSize: Dp = if (isTv) 22.dp else if (liquid) 17.dp else 19.dp

    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "connectPress",
    )
    val wash by animateFloatAsState(
        targetValue = when {
            pressed -> 0.16f
            hovered -> 0.10f
            else -> 0f
        },
        animationSpec = tween(150),
        label = "connectWash",
    )

    // 0 = filled disc hidden, 1 = fully grown.
    val disc = remember { Animatable(0f) }
    LaunchedEffect(isRunning) {
        if (isRunning) {
            disc.snapTo(0f)
            disc.animateTo(1f, spring(dampingRatio = 0.58f, stiffness = 560f))
        } else {
            disc.animateTo(0f, tween(140))
        }
    }

    // Only spins while connecting, so an idle button costs nothing.
    val rotation = remember { Animatable(0f) }
    LaunchedEffect(isConnecting) {
        if (isConnecting) {
            rotation.snapTo(0f)
            rotation.animateTo(
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    tween(1000, easing = LinearEasing),
                    RepeatMode.Restart,
                ),
            )
        } else {
            rotation.snapTo(0f)
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .scale(pressScale)
            .tvFocusRing(CircleShape, width = 3.dp, focusScale = 1.05f)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = ringWidth.toPx()
            val radius = (this.size.minDimension - stroke) / 2f - ringInset.toPx()
            val center = Offset(this.size.width / 2f, this.size.height / 2f)

            if (wash > 0.001f) {
                drawCircle(
                    color = accent,
                    radius = this.size.minDimension / 2f,
                    center = center,
                    alpha = wash,
                )
            }

            val grown = disc.value
            if (grown > 0.001f) {
                val discRadius = (this.size.minDimension / 2f - discInset.toPx()) *
                    (0.55f + 0.45f * grown)
                drawCircle(
                    color = lit,
                    radius = discRadius,
                    center = center,
                    alpha = grown.coerceIn(0f, 1f),
                )
            }

            val baseAlpha = 1f - arcReveal
            if (baseAlpha > 0.001f) {
                drawCircle(
                    color = ringColor,
                    radius = radius,
                    center = center,
                    alpha = baseAlpha,
                    style = Stroke(width = stroke),
                )
            }

            if (arcReveal > 0.001f) {
                drawCircle(
                    color = pending,
                    radius = radius,
                    center = center,
                    alpha = 0.24f * arcReveal,
                    style = Stroke(width = stroke),
                )
                drawArc(
                    color = pending,
                    startAngle = rotation.value - 90f,
                    sweepAngle = 91.5f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                    alpha = arcReveal,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }

        Icon(
            painter = painterResource(
                if (isRunning) R.drawable.ic_stop_24dp else R.drawable.ic_play_24dp
            ),
            contentDescription = stringResource(
                if (active) R.string.acc_stop else R.string.acc_start
            ),
            tint = ink,
            modifier = Modifier.size(if (isRunning) stopSize else playSize),
        )
    }
}

/** Whichever ink the app uses (deep navy or near-white) reads better on [background]. */
private fun contentInk(background: Color): Color {
    val dark = Color(0xFF14161C)
    val light = Color(0xFFF5F6FA)
    return if (contrast(dark, background) >= contrast(light, background)) dark else light
}

private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
}
