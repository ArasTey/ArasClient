package com.aras.client.ui.compose

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Glass Mode materials ported from NullUI (github.com/kakaxvpn-ctrl/NullUI,
 * Apache-2.0 / MIT), specifically:
 *
 *  - crates/nullui-effects/src/shaders/effects/liquid_glass_shape.wgsl
 *  - crates/nullui-effects/src/shaders/effects/liquid_glass.wgsl
 *  - crates/nullui-effects/src/shaders/effects/liquid_glass_shadow.wgsl
 *  - crates/nullui-effects/src/liquid_glass.rs (preset parameters)
 *
 * Android has no portable WGPU layer in this project, so the two face shaders
 * are translated to AGSL RuntimeShader (API 33+) and run over the pane's real
 * canvas colour, which is the backdrop this app paints behind its panes. On
 * older devices the same preset body/tint values are drawn with solid fills
 * and a continuous rim, without any top highlight line.
 */
enum class GlassMaterial {
    Regular,
    Clear,
    Dark,
    Soft,
    Lens,
}

/**
 * Continuous ("squircle") rounded rectangle: the corner reaches 1.28 r along
 * each edge, so a capsule stays a capsule and a card gets the fuller superellipse
 * corner. Matches NullUI's `glass_shape` (liquid_glass_shape.wgsl).
 */
data class SquircleShape(
    val radius: Dp = 20.dp,
    val smoothing: Float = 1f,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density): Outline {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return Outline.Rectangle(Rect(0f, 0f, w, h))
        val limit = min(w, h) / 2f
        val r = with(density) { radius.toPx() }.coerceIn(0f, limit)
        val reach = min(r * (1f + 0.28f * smoothing), limit)
        if (reach <= 0.01f) return Outline.Rectangle(Rect(0f, 0f, w, h))
        val ratio = (r / reach).coerceIn(0f, 1f)
        val n = (0.693147f / -ln(1f - 0.292893f * ratio)).coerceAtLeast(2f)
        val e = 2f / n
        val path = Path()
        val steps = 10
        val halfPi = (PI / 2.0).toFloat()
        path.moveTo(reach, 0f)
        path.lineTo(w - reach, 0f)
        for (i in 1..steps) {
            val t = halfPi * i / steps
            path.lineTo(
                w - reach + reach * sin(t).coerceAtLeast(0f).pow(e),
                reach - reach * cos(t).coerceAtLeast(0f).pow(e),
            )
        }
        path.lineTo(w, h - reach)
        for (i in 1..steps) {
            val t = halfPi * i / steps
            path.lineTo(
                w - reach + reach * cos(t).coerceAtLeast(0f).pow(e),
                h - reach + reach * sin(t).coerceAtLeast(0f).pow(e),
            )
        }
        path.lineTo(reach, h)
        for (i in 1..steps) {
            val t = halfPi * i / steps
            path.lineTo(
                reach - reach * sin(t).coerceAtLeast(0f).pow(e),
                h - reach + reach * cos(t).coerceAtLeast(0f).pow(e),
            )
        }
        path.lineTo(0f, reach)
        for (i in 1..steps) {
            val t = halfPi * i / steps
            path.lineTo(
                reach - reach * cos(t).coerceAtLeast(0f).pow(e),
                reach - reach * sin(t).coerceAtLeast(0f).pow(e),
            )
        }
        path.close()
        return Outline.Generic(path)
    }
}

/**
 * Parameter set of one NullUI glass material. Lengths are logical pixels
 * (converted to device pixels per density before the shader runs).
 */
@Immutable
private data class NullGlass(
    val refraction: Float,
    val chromaticAberration: Float,
    val blur: Float,
    val highlight: Float,
    val edgeWidth: Float,
    val saturation: Float,
    val brightness: Float,
    val contrast: Float,
    val tone: Float,
    val smoothing: Float,
    val magnification: Float,
    val tint: Color,
    val tintAmount: Float,
    val appearanceDark: Boolean,
    val elevation: Dp,
    val fallbackFill: Color,
)

/**
 * NullUI's preset geometry and colour values (liquid_glass.rs):
 *  - regular: frosted pane (refraction 14, blur 6, edge 15, sat 1.15, tone 1)
 *  - clear:   unblurred rim-refracting pane (blur 0, tone 0, sat 1, refraction 10, edge 18, dispersion 0.12)
 *  - lens:    lifted droplet (refraction 9, edge 20, magnification 1.08, dispersion 0.14)
 *
 * Soft and Dark reuse regular/clear geometry with a quieter tint. The rim
 * highlight is deliberately below NullUI's textured-backdrop default (0.8):
 * over one flat canvas the full-strength rim reads as a drawn top line, which
 * this redesign removes. The rim light still follows the squircle SDF normal,
 * so its curved corners catch light without painting a straight top border.
 */
private fun nullGlass(material: GlassMaterial, palette: GlassPalette): NullGlass {
    val dark = palette.isDark
    return when (material) {
        GlassMaterial.Regular -> NullGlass(
            refraction = 14f,
            chromaticAberration = 0f,
            blur = 6f,
            highlight = if (dark) 0.28f else 0.2f,
            edgeWidth = 15f,
            saturation = 1.15f,
            brightness = 0f,
            contrast = 1f,
            tone = 1f,
            smoothing = 1f,
            magnification = 1f,
            tint = if (dark) Color(0xFF161A2A) else Color(0xFFFFFFFF),
            tintAmount = if (dark) 0.34f else 0.36f,
            appearanceDark = dark,
            elevation = 3.dp,
            fallbackFill = if (dark) Color(0xF0181B2A) else Color(0xE8FFFFFF),
        )
        GlassMaterial.Clear -> NullGlass(
            refraction = 10f,
            chromaticAberration = 0.12f,
            blur = 0f,
            highlight = if (dark) 0.3f else 0.22f,
            edgeWidth = 18f,
            saturation = 1f,
            brightness = 0f,
            contrast = 1f,
            tone = 0f,
            smoothing = 1f,
            magnification = 1f,
            tint = if (dark) Color(0xFF1B2032) else Color(0xFFFFFFFF),
            tintAmount = if (dark) 0.26f else 0.28f,
            appearanceDark = dark,
            elevation = 1.dp,
            fallbackFill = if (dark) Color(0xE6222638) else Color(0xCCFFFFFF),
        )
        GlassMaterial.Dark -> NullGlass(
            refraction = 14f,
            chromaticAberration = 0f,
            blur = 6f,
            highlight = 0.2f,
            edgeWidth = 15f,
            saturation = 1.1f,
            brightness = 0f,
            contrast = 1f,
            tone = 1f,
            smoothing = 1f,
            magnification = 1f,
            tint = Color(0xFF0E111D),
            tintAmount = if (dark) 0.58f else 0.14f,
            appearanceDark = dark,
            elevation = 10.dp,
            fallbackFill = if (dark) Color(0xF5111320) else Color(0xF2FFFFFF),
        )
        GlassMaterial.Soft -> NullGlass(
            refraction = 14f,
            chromaticAberration = 0f,
            blur = 6f,
            highlight = if (dark) 0.2f else 0.15f,
            edgeWidth = 15f,
            saturation = 1.1f,
            brightness = 0f,
            contrast = 1f,
            tone = 1f,
            smoothing = 1f,
            magnification = 1f,
            tint = if (dark) Color(0xFF171B2A) else Color(0xFFFFFFFF),
            tintAmount = if (dark) 0.28f else 0.3f,
            appearanceDark = dark,
            elevation = 2.dp,
            fallbackFill = if (dark) Color(0xE0151826) else Color(0xE6FFFFFF),
        )
        GlassMaterial.Lens -> NullGlass(
            refraction = 9f,
            chromaticAberration = 0.14f,
            blur = 6f,
            highlight = 0.24f,
            edgeWidth = 20f,
            saturation = 1.15f,
            brightness = 0f,
            contrast = 1f,
            tone = 1f,
            smoothing = 1f,
            magnification = 1.08f,
            tint = if (dark) Color(0xFF3A3F52) else Color(0xFFEAF2FC),
            tintAmount = if (dark) 0.32f else 0.24f,
            appearanceDark = dark,
            elevation = 3.dp,
            fallbackFill = if (dark) Color(0xF2363B4D) else Color(0xF0FFFFFF),
        )
    }
}

/** True where the AGSL port can run; older devices use the preset-value fallback. */
private val supportsGlassShader: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

@Composable
fun Modifier.liquidGlass(
    palette: GlassPalette = LocalGlassPalette.current,
    material: GlassMaterial = GlassMaterial.Regular,
    shape: Shape = SquircleShape(20.dp),
    selected: Boolean = false,
    selection: Float = if (selected) 1f else 0f,
    elevation: Dp = nullGlass(material, palette).elevation,
): Modifier {
    if (!palette.isLiquid) {
        return this
            .clip(shape)
            .background(if (selected) palette.selectedTop else palette.glassTop, shape)
            .border(0.9.dp, if (selected) palette.accent.copy(alpha = 0.55f) else palette.glassBorder, shape)
    }
    val progress = selection.coerceIn(0f, 1f)
    val glass = nullGlass(material, palette)
    // Every pane floats on NullUI's shadow layer; the face itself is drawn by
    // the AGSL port of liquid_glass.wgsl above it.
    val lift = if (elevation > 0.dp) elevation + 4.dp else 0.dp
    val shadowColor = if (palette.isDark) Color(0xFF03050D) else Color(0xFF101828)
    val shader = if (supportsGlassShader) rememberGlassRuntimeShader() else null
    return this
        .then(
            if (lift > 0.dp) Modifier.shadow(
                elevation = lift,
                shape = shape,
                clip = false,
                ambientColor = shadowColor,
                spotColor = shadowColor,
            ) else Modifier
        )
        .clip(shape)
        .then(
            if (shader != null) {
                Modifier.glassRuntimeFace(shader, glass, palette, shape, progress)
            } else {
                Modifier.glassFallbackFace(glass, palette, shape, progress)
            }
        )
}

@Composable
private fun rememberGlassRuntimeShader(): RuntimeShader? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        remember { createGlassRuntimeShader() }
    } else null

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createGlassRuntimeShader(): RuntimeShader = RuntimeShader(NULLUI_GLASS_AGSL)

/** Draws the translated NullUI liquid-glass face over the pane's backdrop colour. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Modifier.glassRuntimeFace(
    shader: RuntimeShader,
    glass: NullGlass,
    palette: GlassPalette,
    shape: Shape,
    selection: Float,
): Modifier = drawWithCache {
    val unit = 1.dp.toPx()
    val radiusPx = (shape as? SquircleShape)?.radius?.toPx() ?: 0f
    val smoothing = (shape as? SquircleShape)?.smoothing ?: 1f
    val backdrop = palette.canvas
    val tint = glass.tint
    val accent = palette.accent
    shader.setFloatUniform("uSize", size.width, size.height)
    shader.setFloatUniform("uRadius", radiusPx)
    shader.setFloatUniform("uSmoothing", smoothing)
    shader.setFloatUniform("uUnit", unit)
    shader.setFloatUniform("uRefraction", glass.refraction * unit)
    shader.setFloatUniform("uHighlight", glass.highlight)
    shader.setFloatUniform("uEdgeWidth", glass.edgeWidth * unit)
    shader.setFloatUniform("uSaturation", glass.saturation)
    shader.setFloatUniform("uBrightness", glass.brightness)
    shader.setFloatUniform("uContrast", glass.contrast)
    shader.setFloatUniform("uTone", glass.tone)
    shader.setFloatUniform("uMagnification", glass.magnification)
    shader.setFloatUniform("uAppearance", if (glass.appearanceDark) 1f else 0f)
    shader.setFloatUniform("uBackdrop", backdrop.red, backdrop.green, backdrop.blue)
    shader.setFloatUniform("uTint", tint.red, tint.green, tint.blue)
    shader.setFloatUniform("uTintAmount", glass.tintAmount)
    shader.setFloatUniform("uAccent", accent.red, accent.green, accent.blue)
    shader.setFloatUniform("uSelection", selection)
    shader.setFloatUniform("uSelectionStrength", if (palette.isDark) 0.36f else 0.14f)
    val brush = ShaderBrush(shader)
    onDrawBehind {
        drawRect(brush = brush, topLeft = Offset.Zero, size = size)
    }
}

/**
 * Pre-API-33 fallback: same preset body, tone and tint, with a continuous
 * squircle rim. No top-edge lip or divider line is drawn.
 */
private fun Modifier.glassFallbackFace(
    glass: NullGlass,
    palette: GlassPalette,
    shape: Shape,
    selection: Float,
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = outline.toClipPath()
    val fill = if (selection > 0.001f) {
        lerpColor(glass.fallbackFill, palette.accent.copy(alpha = 0.22f), 0.34f * selection)
    } else glass.fallbackFill
    val rim = if (palette.isDark) Color(0x26FFFFFF) else Color(0x33101828)
    onDrawBehind {
        drawPath(path, fill)
        drawPath(path, rim, style = Stroke(width = 1.dp.toPx()))
    }
}

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    val p = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * p,
        green = a.green + (b.green - a.green) * p,
        blue = a.blue + (b.blue - a.blue) * p,
        alpha = a.alpha + (b.alpha - a.alpha) * p,
    )
}

private fun Outline.toClipPath(): Path = when (this) {
    is Outline.Generic -> path
    is Outline.Rounded -> Path().apply { addRoundRect(roundRect) }
    is Outline.Rectangle -> Path().apply { addRect(rect) }
}

/** Screen container colour: the solid canvas in the Glass theme, the stock surface elsewhere. */
@Composable
fun appScreenContainerColor(fallback: Color = MaterialTheme.colorScheme.surface): Color =
    if (LocalGlassPalette.current.isLiquid) LocalGlassPalette.current.canvas else fallback

/** True when the Glass theme is active; shorthand for composables that branch on it. */
@Composable
fun isLiquidGlass(): Boolean = LocalGlassPalette.current.isLiquid

/** Card radius in the Glass theme (fuller iOS squircle); unchanged elsewhere. */
@Composable
fun liquidCardRadius(): Dp = if (LocalGlassPalette.current.isLiquid) 22.dp else CardCornerRadius

/**
 * The app's standard card treatment: a liquid-glass pane in the Glass theme and
 * the flat glass panel everywhere else, so callers keep one call site.
 */
@Composable
fun Modifier.appGlassPanel(
    palette: GlassPalette = LocalGlassPalette.current,
    shape: Shape = RoundedCornerShape(16.dp),
    material: GlassMaterial = GlassMaterial.Regular,
    selected: Boolean = false,
    elevation: Dp = 3.dp,
    fill: Color = palette.glassTop,
    borderColor: Color = palette.glassBorder,
    borderWidth: Dp = 0.9.dp,
): Modifier = if (palette.isLiquid) {
    liquidGlass(
        palette = palette,
        material = material,
        shape = shape,
        selected = selected,
        elevation = elevation,
    )
} else {
    glassPanel(palette, shape, fill, borderColor, borderWidth)
}

/** Squircle corners in the Glass theme, plain rounded corners in every other theme. */
@Composable
fun appCardShape(radius: Dp, smoothing: Float = 1f): Shape =
    if (LocalGlassPalette.current.isLiquid) SquircleShape(radius, smoothing)
    else RoundedCornerShape(radius)

/** Shared AlertDialog chrome: glass in the Glass theme, stock Material otherwise. */
@Composable
fun appDialogShape(): Shape =
    if (LocalGlassPalette.current.isLiquid) SquircleShape(28.dp) else androidx.compose.material3.AlertDialogDefaults.shape

@Composable
fun appDialogModifier(): Modifier {
    val palette = LocalGlassPalette.current
    return if (palette.isLiquid) {
        Modifier.liquidGlass(palette, GlassMaterial.Dark, SquircleShape(28.dp), elevation = 18.dp)
    } else Modifier
}

@Composable
fun appDialogContainerColor(): Color =
    if (LocalGlassPalette.current.isLiquid) Color.Transparent
    else MaterialTheme.colorScheme.surface

/**
 * AGSL port of NullUI's liquid_glass_shape.wgsl and liquid_glass.wgsl.
 *
 * The face works in sRGB as NullUI does: it maps backdrop luma into the
 * material's tone range, restores saturation, applies contrast/brightness and
 * tint, then adds the overhead rim light keyed to the squircle's SDF normal.
 * The refraction shift is applied to the backdrop sampler; because Glass Mode
 * paints one solid canvas behind panes, that sampler is the canvas colour.
 */
private const val NULLUI_GLASS_AGSL = """
uniform float2 uSize;
uniform float uRadius;
uniform float uSmoothing;
uniform float uUnit;
uniform float uRefraction;
uniform float uHighlight;
uniform float uEdgeWidth;
uniform float uSaturation;
uniform float uBrightness;
uniform float uContrast;
uniform float uTone;
uniform float uMagnification;
uniform float uAppearance;
uniform float3 uBackdrop;
uniform float3 uTint;
uniform float uTintAmount;
uniform float3 uAccent;
uniform float uSelection;
uniform float uSelectionStrength;

float3 glass_shape(float2 local, float2 half_size, float radius, float smoothing) {
    float limit = min(half_size.x, half_size.y);
    float r = clamp(radius, 0.0, limit);
    float reach = min(r * (1.0 + 0.28 * smoothing), limit);
    float2 sg = float2(local.x >= 0.0 ? 1.0 : -1.0, local.y >= 0.0 ? 1.0 : -1.0);
    float2 w = abs(local) - (half_size - float2(reach, reach));
    if (max(w.x, w.y) > 0.0 && min(w.x, w.y) > 0.0 && reach > 0.001) {
        float n = 0.693147 / -log(1.0 - 0.292893 * clamp(r / reach, 0.0, 1.0));
        float2 q = max(w, float2(0.00001, 0.00001));
        float len = pow(pow(q.x, n) + pow(q.y, n), 1.0 / n);
        float2 grad = float2(pow(q.x / len, n - 1.0), pow(q.y / len, n - 1.0));
        float scale = max(length(grad), 0.00001);
        return float3((len - reach) / scale, sg.x * grad.x / scale, sg.y * grad.y / scale);
    }
    float2 axis = w.x > w.y ? float2(1.0, 0.0) : float2(0.0, 1.0);
    return float3(max(w.x, w.y) - reach, sg.x * axis.x, sg.y * axis.y);
}

half4 main(float2 fragCoord) {
    float2 half_size = uSize * 0.5;
    float2 local = fragCoord - half_size;
    float radius = max(uRadius, 0.0);
    float unit = max(uUnit, 0.001);
    float3 field = glass_shape(local, half_size, radius, uSmoothing);
    float within = max(-field.x, 0.0);
    float2 normal = field.yz;

    // Refraction pull and magnification, as in liquid_glass.wgsl.
    float band = min(uEdgeWidth, min(half_size.x, half_size.y));
    float pull = 0.0;
    if (band > 0.0 && within < band) {
        float most = min(max(min(radius, min(half_size.x, half_size.y)), 1.0) * 0.33, band * 0.45);
        pull = min(uRefraction, most) * pow(1.0 - within / band, 2.5);
    }
    float zoom = max(uMagnification, 0.01);
    if (zoom > 1.0) {
        float along = half_size.x >= half_size.y
            ? abs(local.x) - (half_size.x - radius)
            : abs(local.y) - (half_size.y - radius);
        pull *= smoothstep(0.1, 1.0, along / max(radius, 1.0));
    }
    float2 shift = -normal * pull - local * (1.0 - 1.0 / zoom);

    // Backdrop sampler: Glass Mode paints a solid canvas, so the refracted
    // sample always lands on that colour. Its displacement still drives a
    // faint lens lift inside the refracting rim.
    float lift = clamp(length(shift) / max(min(half_size.x, half_size.y), 1.0), 0.0, 1.0);
    float3 rgb = uBackdrop + (float3(1.0) - uBackdrop) * 0.035 * lift;

    // Tone, saturation, contrast and tint (liquid_glass.wgsl, sRGB space).
    float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    float chroma = max(max(rgb.r, rgb.g), rgb.b) - min(min(rgb.r, rgb.g), rgb.b);
    float strength = uTone;
    float soften = 0.38 * strength * smoothstep(0.12, 0.72, chroma);
    float saturation = uSaturation * (1.0 - soften);
    float dark = uAppearance;
    float low = mix(0.502, 0.078, dark);
    float high = mix(0.992, 0.518, dark);
    float toned = mix(luma, low + (high - low) * luma, strength);
    rgb = float3(toned, toned, toned) + (rgb - float3(luma, luma, luma)) * saturation;
    rgb = (rgb - 0.5) * uContrast + 0.5 + uBrightness;
    rgb = clamp(mix(rgb, uTint, uTintAmount), float3(0.0), float3(1.0));

    // Overhead light: a hairline on the rim and a soft inward glow, keyed to
    // the SDF normal so it follows the squircle rather than a straight lip.
    float light = uHighlight;
    float facing = abs(normal.y);
    float shine = facing * facing * facing;
    float inward = 1.0 - clamp(within / (11.0 * unit), 0.0, 1.0);
    float glow = (0.25 + 0.75 * shine) * inward * inward;
    float line = (0.35 + 0.65 * shine) * (1.0 - smoothstep(0.35 * unit, 1.0 * unit, within));
    float edge = (0.35 + 0.65 * (1.0 - facing)) * (1.0 - smoothstep(0.0, 10.0 * unit, within));
    rgb *= 1.0 - 0.07 * light * edge;
    rgb += (float3(1.0) - rgb) * light * clamp(0.2 * glow + 0.55 * line, 0.0, 1.0);

    // Selected panes pick up an accent wash: stronger in dark mode so the
    // selected rail pill reads clearly against the near-black canvas, lighter
    // in light mode so dark ink stays readable on top.
    rgb = mix(rgb, uAccent, uSelection * uSelectionStrength);
    return half4(clamp(rgb, float3(0.0), float3(1.0)), 1.0);
}
"""
