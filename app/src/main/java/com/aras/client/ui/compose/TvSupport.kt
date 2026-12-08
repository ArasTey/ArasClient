package com.aras.client.ui.compose

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * True while the app is running on a television.
 *
 * A remote cannot tap a small icon and cannot see a ripple that only exists while a
 * button is held, so TV builds get larger targets and a persistent focus ring
 * ([tvFocusRing]) drawn on whatever the D-pad is pointing at.
 */
val LocalTvMode = staticCompositionLocalOf { false }

/**
 * Android TV reports itself through the UI mode; leanback boxes whose mode is
 * generic still declare the leanback feature and no touchscreen.
 */
fun Context.isTelevision(): Boolean {
    val uiMode = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    if (uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
    val pm = packageManager
    // The explicit television marker. It is what catches the Android TV emulator,
    // whose image declares a touchscreen (so the leanback-without-touch rule below
    // misses it) even though the remote is the only input.
    if (pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)) return true
    return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) &&
        !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
}

/**
 * The layout width Android TV apps are designed against (the Leanback 960x540dp
 * baseline). A 1080p panel reports 1920dp at density 1.0, which would draw every
 * dp at half its familiar physical size; scaling the density to this width makes
 * the existing phone layout land at the size a viewer three metres away expects.
 */
internal const val TV_TARGET_WIDTH_DP = 960f

internal fun tvDensityFactor(screenWidthDp: Int): Float =
    (screenWidthDp / TV_TARGET_WIDTH_DP).coerceIn(1f, 2f)

@Composable
fun rememberIsTelevision(): Boolean {
    val context = LocalContext.current
    return remember(context.applicationContext) { context.applicationContext.isTelevision() }
}

@Composable
fun tvScreenWidthDp(): Int = LocalConfiguration.current.screenWidthDp

/**
 * Draws a ring around [shape] while this element (or the focus target inside the
 * same modifier chain) holds focus. It is a no-op off a TV, so phone behaviour is
 * untouched.
 *
 * Apply it outside the `clickable`/`focusable` modifier, e.g.
 * `Modifier.tvFocusRing(shape).clickable(...)`. The ring is painted after the
 * content, so a Material button's own background cannot cover it.
 */
@Composable
fun Modifier.tvFocusRing(
    shape: Shape,
    color: Color = Color.Unspecified,
    width: Dp = 2.5.dp,
    focusScale: Float = 1f,
): Modifier {
    if (!LocalTvMode.current) return this
    val ringColor = if (color == Color.Unspecified) LocalGlassPalette.current.accent else color
    var focused by remember { mutableStateOf(false) }
    val scaleAnim by animateFloatAsState(
        targetValue = if (focused) focusScale else 1f,
        label = "tvFocusScale",
    )
    return this
        .onFocusChanged { focused = it.isFocused }
        .graphicsLayer {
            if (focusScale != 1f) {
                scaleX = scaleAnim
                scaleY = scaleAnim
            }
        }
        .drawWithContent {
            drawContent()
            if (!focused) return@drawWithContent
            val stroke = width.toPx()
            if (stroke <= 0f) return@drawWithContent
            // Two passes: a wide, soft halo and the solid ring on top. A single
            // hairline is invisible from across the room, which is the whole point
            // of the ring on a TV.
            val halo = stroke * 2f
            val outline = shape.createOutline(size, layoutDirection, this)
            // Keep the widest pass inside the bounds so a parent clip cannot eat it.
            val sx = if (size.width > halo) (size.width - halo) / size.width else 1f
            val sy = if (size.height > halo) (size.height - halo) / size.height else 1f
            scale(sx, sy, pivot = center) {
                drawOutline(outline, ringColor.copy(alpha = 0.30f), style = Stroke(halo))
                drawOutline(outline, ringColor, style = Stroke(stroke))
            }
        }
}
