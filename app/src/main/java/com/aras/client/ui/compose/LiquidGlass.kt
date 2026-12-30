package com.aras.client.ui.compose

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aras.client.R
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Liquid Glass materials ported from NullUI (github.com/amir-krc/NullUI,
 * Apache-2.0 / MIT):
 *
 *  - crates/nullui-effects/src/shaders/effects/liquid_glass_shape.wgsl
 *  - crates/nullui-effects/src/shaders/effects/liquid_glass.wgsl
 *  - crates/nullui-effects/src/shaders/effects/liquid_glass_shadow.wgsl
 *  - crates/nullui-effects/src/liquid_glass.rs (preset parameters)
 *
 * Unlike NullUI (WGPU), Android Compose has no backdrop-filter pipeline. Glass
 * Mode therefore paints a full-screen flowing wallpaper and every pane samples
 * that same bitmap behind itself inside an AGSL RuntimeShader (API 33+): the
 * rim really refracts and magnifies the wallpaper, RGB channels disperse at the
 * refracting edge, and the frost is a pre-blurred quarter-resolution copy just
 * like NullUI's downsample-then-Gaussian pass. Older devices get the same
 * blurred backdrop, tint and rim without the per-pixel shader.
 */
enum class GlassMaterial {
    Regular,
    Clear,
    Dark,
    Soft,
    Lens,
}

/**
 * Root-window geometry shared with every pane so the backdrop sampled in a
 * shader is the exact wallpaper painted behind it. Width/height are device
 * pixels of the app root; zero until the first layout pass.
 */
@Immutable
data class LiquidBackdropSpec(
    val dark: Boolean = true,
    val rootWidth: Int = 0,
    val rootHeight: Int = 0,
    /** Custom background that replaces the stock wallpaper; Unspecified keeps it. */
    val tint: Color = Color.Unspecified,
)

val LocalLiquidBackdrop = compositionLocalOf { LiquidBackdropSpec() }

/**
 * Decoded wallpaper (sharp and quarter-resolution frost) with cached AGSL inputs.
 *
 * Without a tint the stock painted wallpapers are decoded as they always were. With a
 * tint (the user's custom background colour) a matching ambient wallpaper is built from
 * that colour, so the colour choice actually reaches the screen and the glass panes
 * refract it instead of an unrelated image.
 */
class LiquidWallpaperBitmaps internal constructor(
    resources: android.content.res.Resources,
    dark: Boolean,
    tint: Color = Color.Unspecified,
) {
    private val sharpId = if (dark) R.drawable.liquid_wallpaper_dark else R.drawable.liquid_wallpaper_light
    private val frostId = if (dark) R.drawable.liquid_wallpaper_dark_frost else R.drawable.liquid_wallpaper_light_frost
    val sharp: Bitmap = if (tint.isSpecified) tintedWallpaper(dark, tint, SHARP_WIDTH, SHARP_HEIGHT) else decode(resources, sharpId)
    val frost: Bitmap = if (tint.isSpecified) tintedWallpaper(dark, tint, FROST_WIDTH, FROST_HEIGHT) else decode(resources, frostId)
    val sharpImage: ImageBitmap = sharp.asImageBitmap()
    val frostImage: ImageBitmap = frost.asImageBitmap()
    val sharpShader: BitmapShader by lazy { makeShader(sharp) }
    val frostShader: BitmapShader by lazy { makeShader(frost) }

    private fun makeShader(bitmap: Bitmap): BitmapShader =
        BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                filterMode = BitmapShader.FILTER_MODE_LINEAR
            }
        }

    private companion object {
        const val SHARP_WIDTH = 360
        const val SHARP_HEIGHT = 800
        const val FROST_WIDTH = 90
        const val FROST_HEIGHT = 200

        fun decode(resources: android.content.res.Resources, @DrawableRes id: Int): Bitmap {
            val options = BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeResource(resources, id, options)
                ?: error("Missing liquid wallpaper resource")
        }

        /**
         * Ambient wallpaper built from a custom background colour: the chosen colour as
         * the field, with broad soft pools of lighter, darker and neighbouring tones —
         * the same calm, low-frequency structure the stock wallpapers have, so glass
         * refraction and frost still have something to bend. Deterministic for a given
         * colour, and cheap enough to regenerate while the colour picker is dragged.
         */
        fun tintedWallpaper(dark: Boolean, tint: Color, width: Int, height: Int): Bitmap {
            val base = tint.copy(alpha = 1f)
            // Light wallpapers keep a tighter ceiling on how far each pool lifts toward
            // white: overlapping pools otherwise wash a saturated custom colour out to
            // near-white by the middle of the screen.
            val light = lerpColor(base, Color.White, if (dark) 0.20f else 0.32f)
            val glow = lerpColor(base, Color.White, if (dark) 0.38f else 0.58f)
            val deep = lerpColor(base, Color.Black, if (dark) 0.48f else 0.26f)
            val companion = rotateHue(base, if (dark) 26f else -22f, if (dark) 0.22f else 0.20f)
            val opposite = rotateHue(base, 180f, if (dark) 0.26f else 0.16f)
            val poolScale = if (dark) 1f else 0.72f

            // x/y in 0..1, radius in width-normalised units, colour, strength.
            val blobs = arrayOf(
                floatArrayOf(0.14f, 0.10f, 0.72f, 0.42f),
                floatArrayOf(0.88f, 0.22f, 0.66f, 0.36f),
                floatArrayOf(0.24f, 0.46f, 0.60f, 0.30f),
                floatArrayOf(0.86f, 0.62f, 0.74f, 0.40f),
                floatArrayOf(0.46f, 0.88f, 0.82f, 0.34f),
                floatArrayOf(0.08f, 0.84f, 0.64f, 0.32f),
                floatArrayOf(0.58f, 0.34f, 0.48f, 0.24f),
            )
            val blobColors = arrayOf(glow, light, companion, deep, light, opposite, deep)

            val br = base.red
            val bg = base.green
            val bb = base.blue
            val aspect = height.toFloat() / width.toFloat()
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val ny = ((y + 0.5f) / height) * aspect
                for (x in 0 until width) {
                    val nx = (x + 0.5f) / width
                    var r = br
                    var g = bg
                    var b = bb
                    for (i in blobs.indices) {
                        val blob = blobs[i]
                        val dx = (nx - blob[0]) / blob[2]
                        val dy = (ny - blob[1] * aspect) / blob[2]
                        val q = 1f - (dx * dx + dy * dy)
                        if (q <= 0f) continue
                        // Smoothstep falloff: broad soft pool, no hard ring.
                        val t = q * q * (3f - 2f * q)
                        val k = t * blob[3] * poolScale
                        val c = blobColors[i]
                        r += (c.red - r) * k
                        g += (c.green - g) * k
                        b += (c.blue - b) * k
                    }
                    pixels[y * width + x] = android.graphics.Color.argb(
                        255,
                        (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt(),
                        (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt(),
                        (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt(),
                    )
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }

        /** Shifts the hue and saturation of [color], keeping its lightness in the family. */
        fun rotateHue(color: Color, degrees: Float, mix: Float): Color {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(color.toArgb(), hsv)
            hsv[0] = (hsv[0] + degrees + 360f) % 360f
            if (hsv[1] > 0.02f) hsv[1] = (hsv[1] * 1.08f).coerceAtMost(1f)
            return Color(android.graphics.Color.HSVToColor(hsv)).let { lerpColor(color, it, mix) }
        }
    }
}

private val Color.isSpecified: Boolean get() = alpha > 0f && this != Color.Unspecified

internal object LiquidWallpaperStore {
    // Bounded LRU: stock dark/light plus a handful of recent custom colours, so
    // dragging the colour picker never keeps an unbounded pile of wallpapers.
    private const val MAX_ENTRIES = 6
    private val cache = object : LinkedHashMap<String, LiquidWallpaperBitmaps>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LiquidWallpaperBitmaps>?) =
            size > MAX_ENTRIES
    }

    fun get(
        resources: android.content.res.Resources,
        dark: Boolean,
        tint: Color = Color.Unspecified,
    ): LiquidWallpaperBitmaps {
        // Quantised key: a 5-bit channel step is imperceptible in a soft wallpaper and
        // keeps the cache warm while a colour slider moves.
        val quantized = if (tint.isSpecified) {
            Color(
                red = (tint.red * 31f + 0.5f).toInt() / 31f,
                green = (tint.green * 31f + 0.5f).toInt() / 31f,
                blue = (tint.blue * 31f + 0.5f).toInt() / 31f,
                alpha = 1f,
            )
        } else Color.Unspecified
        val key = "$dark:${quantized.toArgb()}"
        return synchronized(cache) {
            cache.getOrPut(key) { LiquidWallpaperBitmaps(resources, dark, quantized) }
        }
    }
}

/**
 * The Glass theme's backdrop: the same wallpaper every glass shader samples.
 * Drawn once beneath all content; no gradients or glows are layered on top of
 * it except the glass panes themselves.
 */
@Composable
fun LiquidWallpaper(modifier: Modifier = Modifier) {
    val backdrop = LocalLiquidBackdrop.current
    val dark = backdrop.dark
    val tint = backdrop.tint
    val resources = LocalContext.current.resources
    val bitmaps = remember(resources, dark, tint) { LiquidWallpaperStore.get(resources, dark, tint) }
    Canvas(modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val scale = max(size.width / bitmaps.sharp.width, size.height / bitmaps.sharp.height)
        val dstW = (bitmaps.sharp.width * scale).roundToInt()
        val dstH = (bitmaps.sharp.height * scale).roundToInt()
        val dstX = ((size.width - dstW) * 0.5f).roundToInt()
        val dstY = ((size.height - dstH) * 0.5f).roundToInt()
        drawImage(
            image = bitmaps.sharpImage,
            dstOffset = IntOffset(dstX, dstY),
            dstSize = IntSize(dstW, dstH),
            filterQuality = FilterQuality.Low,
        )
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
    /** Broad diagonal specular sheen across the face. */
    val sheen: Float = 1f,
    /** Iridescent prismatic fringe along the refracting rim. */
    val prism: Float = 0.35f,
)

/**
 * Native iOS 26 material recipes (Glass-HQ measured Apple values, adapted to
 * the NullUI shader): dark = saturation 1.35 + white veil 0.125, light =
 * saturation 1.25 + white veil 0.20, restrained chromatic dispersion and a
 * thin rim light instead of the earlier prismatic rainbow.
 *
 *  - regular: frosted navigation glass (bar, tab rail, toolbar, dock)
 *  - clear:   crisp small control glass (circular buttons, search field)
 *  - dark:    elevated popup / sheet / dialog glass (higher veil)
 *  - soft:    lighter translucent panel
 *  - lens:    magnifying crystal droplet for the rare promoted lens
 */
private fun nullGlass(material: GlassMaterial, palette: GlassPalette): NullGlass {
    val dark = palette.isDark
    return when (material) {
        GlassMaterial.Regular -> NullGlass(
            refraction = 14f,
            chromaticAberration = 0.04f,
            blur = 6f,
            highlight = if (dark) 0.72f else 0.70f,
            edgeWidth = 16f,
            saturation = if (dark) 1.35f else 1.25f,
            brightness = 0f,
            contrast = 1.02f,
            tone = 1f,
            smoothing = 1f,
            magnification = 1f,
            tint = Color(0xFFFFFFFF),
            tintAmount = if (dark) 0.125f else 0.20f,
            appearanceDark = dark,
            elevation = 3.dp,
            fallbackFill = if (dark) Color(0x24FFFFFF) else Color(0x99FFFFFF),
            sheen = 1f,
            prism = 0.14f,
        )
        GlassMaterial.Clear -> NullGlass(
            refraction = 11f,
            chromaticAberration = 0.06f,
            blur = 0f,
            highlight = if (dark) 0.82f else 0.74f,
            edgeWidth = 16f,
            saturation = if (dark) 1.30f else 1.20f,
            brightness = 0f,
            contrast = 1.02f,
            tone = 0f,
            smoothing = 1f,
            magnification = 1f,
            tint = Color(0xFFFFFFFF),
            tintAmount = if (dark) 0.075f else 0.16f,
            appearanceDark = dark,
            elevation = 2.dp,
            fallbackFill = if (dark) Color(0x2EFFFFFF) else Color(0xA6FFFFFF),
            sheen = 1.1f,
            prism = 0.10f,
        )
        GlassMaterial.Dark -> NullGlass(
            refraction = 14f,
            chromaticAberration = 0.035f,
            blur = 6f,
            highlight = if (dark) 0.56f else 0.50f,
            edgeWidth = 16f,
            saturation = if (dark) 1.35f else 1.25f,
            brightness = 0f,
            contrast = 1.02f,
            tone = 1f,
            smoothing = 1f,
            magnification = 1f,
            tint = if (dark) Color(0xFF141A29) else Color(0xFFFCFDFF),
            tintAmount = if (dark) 0.82f else 0.86f,
            appearanceDark = dark,
            elevation = 14.dp,
            fallbackFill = if (dark) Color(0xD1141A29) else Color(0xDBFCFDFF),
            sheen = 0.85f,
            prism = 0.10f,
        )
        GlassMaterial.Soft -> NullGlass(
            refraction = 13f,
            chromaticAberration = 0.04f,
            blur = 6f,
            highlight = if (dark) 0.66f else 0.62f,
            edgeWidth = 15f,
            saturation = if (dark) 1.35f else 1.25f,
            brightness = 0f,
            contrast = 1.02f,
            tone = 1f,
            smoothing = 1f,
            magnification = 1f,
            tint = Color(0xFFFFFFFF),
            tintAmount = if (dark) 0.09f else 0.16f,
            appearanceDark = dark,
            elevation = 2.dp,
            fallbackFill = if (dark) Color(0x1FFFFFFF) else Color(0x8CFFFFFF),
            sheen = 0.9f,
            prism = 0.12f,
        )
        GlassMaterial.Lens -> NullGlass(
            refraction = 10f,
            chromaticAberration = 0.05f,
            blur = 0f,
            highlight = if (dark) 0.80f else 0.74f,
            edgeWidth = 18f,
            saturation = if (dark) 1.32f else 1.22f,
            brightness = 0f,
            contrast = 1.02f,
            tone = 0f,
            smoothing = 1f,
            magnification = 1.08f,
            tint = Color(0xFFFFFFFF),
            tintAmount = if (dark) 0.16f else 0.34f,
            appearanceDark = dark,
            elevation = 3.dp,
            fallbackFill = if (dark) Color(0x2EFFFFFF) else Color(0x99FFFFFF),
            sheen = 1.15f,
            prism = 0.12f,
        )
    }
}

/** True where the AGSL port can run; older devices use the blurred-backdrop fallback. */
private val supportsGlassShader: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

@Composable
fun Modifier.liquidGlass(
    palette: GlassPalette = LocalGlassPalette.current,
    material: GlassMaterial = GlassMaterial.Regular,
    shape: Shape = RoundedCornerShape(20.dp),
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
    val lift = if (elevation > 0.dp) elevation + 4.dp else 0.dp
    val shadowColor = if (palette.isDark) Color(0xFF03050D) else Color(0xFF101828)
    val shader = rememberGlassRuntimeShader()
    val context = LocalContext.current
    val backdrop = LocalLiquidBackdrop.current
    val bitmaps = remember(context, palette.isDark, backdrop.tint) {
        LiquidWallpaperStore.get(context.applicationContext.resources, palette.isDark, backdrop.tint)
    }
    // Layout position is kept in a state that is only read in the draw phase,
    // so scrolling panes update their sampled backdrop without recomposing.
    val originState = remember { mutableStateOf(Offset.Zero) }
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
        .onGloballyPositioned { originState.value = it.positionInRoot() }
        .then(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
                Modifier.glassRuntimeFace(
                    shader, glass, palette, shape, progress, bitmaps, backdrop, originState
                )
            } else {
                Modifier.glassFallbackFace(glass, palette, shape, progress, bitmaps, backdrop, originState)
            }
        )
}

@Composable
private fun rememberGlassRuntimeShader(): RuntimeShader? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        remember { RuntimeShader(NULLUI_GLASS_AGSL) }
    } else null

/**
 * Draws the AGSL port of liquid_glass.wgsl. The shader samples the real
 * wallpaper bitmap behind this pane: refraction pulls the rim inward, lens
 * materials magnify, clear materials split RGB at the refracting rim, and
 * regular materials read the pre-blurred quarter-res frost. Tone, tint and
 * overhead rim lighting follow the NullUI face shader.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Modifier.glassRuntimeFace(
    shader: RuntimeShader,
    glass: NullGlass,
    palette: GlassPalette,
    shape: Shape,
    selection: Float,
    bitmaps: LiquidWallpaperBitmaps,
    backdrop: LiquidBackdropSpec,
    originState: State<Offset>,
): Modifier = drawWithCache {
    val unit = 1.dp.toPx()
    val outlineRadius = when (val outline = shape.createOutline(size, layoutDirection, this)) {
        is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
        else -> 0f
    }
    val radiusPx = outlineRadius
    val tint = glass.tint
    val accent = palette.accent
    val brush = ShaderBrush(shader)
    shader.setInputShader("uBackdrop", bitmaps.sharpShader)
    shader.setInputShader("uFrost", bitmaps.frostShader)
    onDrawBehind {
        val rootW = backdrop.rootWidth.takeIf { it > 0 } ?: bitmaps.sharp.width
        val rootH = backdrop.rootHeight.takeIf { it > 0 } ?: bitmaps.sharp.height
        val scale = max(rootW.toFloat() / bitmaps.sharp.width, rootH.toFloat() / bitmaps.sharp.height)
        val cropX = (rootW - bitmaps.sharp.width * scale) * 0.5f
        val cropY = (rootH - bitmaps.sharp.height * scale) * 0.5f
        val origin = originState.value
        shader.setFloatUniform("uSize", size.width, size.height)
        shader.setFloatUniform("uOrigin", origin.x, origin.y)
        shader.setFloatUniform("uCropOffset", cropX, cropY)
        shader.setFloatUniform("uInvScale", 1f / scale)
        shader.setFloatUniform("uFrostScale", bitmaps.sharp.width.toFloat() / bitmaps.frost.width)
        shader.setFloatUniform("uRadius", radiusPx)
        shader.setFloatUniform("uSmoothing", 0f)
        shader.setFloatUniform("uUnit", unit)
        shader.setFloatUniform("uRefraction", glass.refraction * unit)
        shader.setFloatUniform("uChromatic", glass.chromaticAberration)
        shader.setFloatUniform("uBlur", glass.blur)
        shader.setFloatUniform("uHighlight", glass.highlight)
        shader.setFloatUniform("uEdgeWidth", glass.edgeWidth * unit)
        shader.setFloatUniform("uSaturation", glass.saturation)
        shader.setFloatUniform("uBrightness", glass.brightness)
        shader.setFloatUniform("uContrast", glass.contrast)
        shader.setFloatUniform("uTone", glass.tone)
        shader.setFloatUniform("uMagnification", glass.magnification)
        shader.setFloatUniform("uAppearance", if (glass.appearanceDark) 1f else 0f)
        shader.setFloatUniform("uTint", tint.red, tint.green, tint.blue)
        shader.setFloatUniform("uTintAmount", glass.tintAmount)
        shader.setFloatUniform("uAccent", accent.red, accent.green, accent.blue)
        shader.setFloatUniform("uSelection", selection)
        shader.setFloatUniform("uSelectionStrength", if (palette.isDark) 0.20f else 0.10f)
        shader.setFloatUniform("uSheen", glass.sheen)
        shader.setFloatUniform("uPrism", glass.prism)
        drawRect(brush = brush, topLeft = Offset.Zero, size = size)
    }
}

/**
 * Pre-API-33 fallback: the wallpaper's pre-blurred quarter-resolution copy
 * cropped to this pane's position, tinted with the material's body colour and
 * finished with a rounded rim and a soft top sheen.
 */
private fun Modifier.glassFallbackFace(
    glass: NullGlass,
    palette: GlassPalette,
    shape: Shape,
    selection: Float,
    bitmaps: LiquidWallpaperBitmaps,
    backdrop: LiquidBackdropSpec,
    originState: State<Offset>,
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = outline.toClipPath()
    val stroke = Stroke(width = 1.dp.toPx())
    val rim = if (palette.isDark) Color(0x40FFFFFF) else Color(0x44FFFFFF)
    val sheen = Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = if (palette.isDark) 0.10f else 0.28f),
            Color.Transparent,
            Color.Black.copy(alpha = if (palette.isDark) 0.14f else 0.04f),
        )
    )
    val fill = if (selection > 0.001f) {
        lerpColor(glass.fallbackFill, palette.accent.copy(alpha = 0.22f), 0.34f * selection)
    } else glass.fallbackFill
    onDrawBehind {
        val rootW = backdrop.rootWidth.takeIf { it > 0 } ?: bitmaps.sharp.width
        val rootH = backdrop.rootHeight.takeIf { it > 0 } ?: bitmaps.sharp.height
        val scale = max(rootW.toFloat() / bitmaps.sharp.width, rootH.toFloat() / bitmaps.sharp.height)
        val cropX = (rootW - bitmaps.sharp.width * scale) * 0.5f
        val cropY = (rootH - bitmaps.sharp.height * scale) * 0.5f
        val origin = originState.value
        val dstW = (bitmaps.sharp.width * scale).roundToInt().coerceAtLeast(1)
        val dstH = (bitmaps.sharp.height * scale).roundToInt().coerceAtLeast(1)
        val dstX = (cropX - origin.x).roundToInt()
        val dstY = (cropY - origin.y).roundToInt()
        clipPath(path) {
            drawImage(
                image = bitmaps.frostImage,
                dstOffset = IntOffset(dstX, dstY),
                dstSize = IntSize(dstW, dstH),
                filterQuality = FilterQuality.Low,
            )
            drawRect(color = fill)
            drawRect(brush = sheen)
        }
        drawPath(path, rim, style = stroke)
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

/** Screen container colour: transparent in Glass mode so the wallpaper shows through, the stock surface elsewhere. */
@Composable
fun appScreenContainerColor(fallback: Color = MaterialTheme.colorScheme.surface): Color =
    if (LocalGlassPalette.current.isLiquid) Color.Transparent else fallback

/** True when the Glass theme is active; shorthand for composables that branch on it. */
@Composable
fun isLiquidGlass(): Boolean = LocalGlassPalette.current.isLiquid

/** Card radius shared by every theme, so Glass and Normal keep the same corner profile. */
@Composable
fun liquidCardRadius(): Dp = CardCornerRadius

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

/** The app card shape: plain rounded corners in every theme, Glass included. */
@Composable
fun appCardShape(radius: Dp): Shape = RoundedCornerShape(radius)

/**
 * Matte content surface of the native glass system: a plain tinted vertical
 * fill, a hairline ring and a soft navy-tinted shadow. Content never sits on a
 * second blur layer, so only the navigation chrome carries real refraction.
 */
@Composable
fun Modifier.matteSurface(
    palette: GlassPalette = LocalGlassPalette.current,
    shape: Shape = RoundedCornerShape(CardCornerRadius),
    selected: Boolean = false,
    elevation: Dp = 10.dp,
): Modifier {
    if (!palette.isLiquid) {
        return this
            .clip(shape)
            .background(if (selected) palette.selectedTop else palette.glassTop, shape)
            .border(
                0.9.dp,
                if (selected) palette.accent.copy(alpha = 0.55f) else palette.glassBorder,
                shape,
            )
    }
    val dark = palette.isDark
    // Opaque bases on purpose: a translucent fill lets the layer shadow show
    // through the card interior on Android's generic-path shadow renderer.
    val fill = if (selected) {
        if (dark) {
            Brush.verticalGradient(
                listOf(
                    lerp(Color(0xFF181D28), palette.accent, 0.22f),
                    lerp(Color(0xFF11151E), palette.accent, 0.11f),
                )
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    lerp(Color(0xFFFFFFFF), palette.accent, 0.13f),
                    lerp(Color(0xFFF1F5FB), palette.accent, 0.07f),
                )
            )
        }
    } else {
        Brush.verticalGradient(
            if (dark) listOf(Color(0xFF181C26), Color(0xFF11151D))
            else listOf(Color(0xFFFFFFFF), Color(0xFFF2F5FA))
        )
    }
    val ring = if (selected) {
        Brush.verticalGradient(
            listOf(
                palette.accent.copy(alpha = 0.75f),
                palette.accent.copy(alpha = 0.35f),
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                if (dark) Color(0x1CFFFFFF) else Color(0xFFFFFFFF),
                if (dark) Color(0x0DFFFFFF) else Color(0x80FFFFFF),
            )
        )
    }
    val shadowColor = if (dark) Color(0xFF02040B) else Color(0xFF172B4D)
    return this
        .then(
            if (elevation > 0.dp) Modifier.shadow(
                elevation = elevation,
                shape = shape,
                clip = false,
                ambientColor = shadowColor,
                spotColor = shadowColor,
            ) else Modifier
        )
        .clip(shape)
        .background(fill, shape)
        .border(1.dp, ring, shape)
}

/**
 * Selected tab thumb: an elevated white glass lens that lifts off the rail
 * instead of a saturated accent pill. Dark = white 23.5% -> 12.5% with a white
 * rim; light = near-white with a soft shadow and ink label.
 */
@Composable
fun Modifier.tabLens(
    palette: GlassPalette = LocalGlassPalette.current,
    shape: Shape = RoundedCornerShape(999.dp),
): Modifier {
    if (!palette.isLiquid) {
        return this.clip(shape).background(palette.railSelectedTop, shape)
    }
    val dark = palette.isDark
    val fill = Brush.verticalGradient(
        if (dark) listOf(Color(0x3CFFFFFF), Color(0x20FFFFFF))
        else listOf(Color(0xFFFFFFFF), Color(0xFFFAFBFF))
    )
    val shadowColor = if (dark) Color(0xFF02040B) else Color(0xFF0F192D)
    val rim = if (dark) Color(0x59FFFFFF) else Color(0xFFFFFFFF)
    return this
        .shadow(
            elevation = if (dark) 6.dp else 4.dp,
            shape = shape,
            clip = false,
            ambientColor = shadowColor,
            spotColor = shadowColor,
        )
        .clip(shape)
        .background(fill, shape)
        .border(1.dp, rim, shape)
}

/**
 * Prominent blue action lens (play button, primary CTAs): vertical azure
 * gradient, top-edge specular highlight, white ring and a blue-tinted shadow.
 */
@Composable
fun Modifier.primaryLens(
    palette: GlassPalette = LocalGlassPalette.current,
    shape: Shape = CircleShape,
    elevation: Dp = 8.dp,
    ringAlpha: Float = 0.42f,
): Modifier {
    if (!palette.isLiquid) {
        return this.clip(shape).background(palette.accent, shape)
    }
    val dark = palette.isDark
    val gradient = Brush.verticalGradient(
        if (dark) listOf(Color(0xFF55ABFF), Color(0xFF0C6EE8))
        else listOf(Color(0xFF3C9CFF), Color(0xFF0068EC))
    )
    val shadow = if (dark) Color(0xFF0A4CB8) else Color(0xFF0A64D8)
    return this
        .then(
            if (elevation > 0.dp) Modifier.shadow(
                elevation = elevation,
                shape = shape,
                clip = false,
                ambientColor = shadow,
                spotColor = shadow,
            ) else Modifier
        )
        .clip(shape)
        .background(gradient, shape)
        .drawWithCache {
            val top = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.32f),
                    Color.White.copy(alpha = 0.06f),
                    Color.Transparent,
                ),
                startY = 0f,
                endY = size.height * 0.58f,
            )
            onDrawBehind { drawRect(top) }
        }
        .border(0.9.dp, Color.White.copy(alpha = ringAlpha), shape)
}

/** Shared AlertDialog chrome: glass in the Glass theme, stock Material otherwise. */
@Composable
fun appDialogShape(): Shape = RoundedCornerShape(28.dp)

@Composable
fun appDialogModifier(): Modifier {
    val palette = LocalGlassPalette.current
    return if (palette.isLiquid) {
        Modifier.liquidGlass(palette, GlassMaterial.Dark, RoundedCornerShape(28.dp), elevation = 18.dp)
    } else Modifier
}

@Composable
fun appDialogContainerColor(): Color =
    if (LocalGlassPalette.current.isLiquid) Color.Transparent
    else MaterialTheme.colorScheme.surface

/**
 * AGSL port of NullUI's liquid_glass_shape.wgsl and liquid_glass.wgsl.
 *
 * The shader evaluates the squircle SDF, displaces the sample coordinate
 * inward along the rim normal (refraction) and radially outward for lens
 * magnification, then reads the wallpaper bitmap at that displaced coordinate.
 * Regular glass reads the pre-blurred frost copy; clear/lens read the sharp
 * copy and split R/B along the displacement for chromatic dispersion. Colour
 * work (tone range, saturation, contrast, tint, overhead light) is done in
 * sRGB exactly like NullUI's face shader.
 */
private const val NULLUI_GLASS_AGSL = """
uniform shader uBackdrop;
uniform shader uFrost;

uniform float2 uSize;
uniform float2 uOrigin;
uniform float2 uCropOffset;
uniform float uInvScale;
uniform float uFrostScale;
uniform float uRadius;
uniform float uSmoothing;
uniform float uUnit;
uniform float uRefraction;
uniform float uChromatic;
uniform float uBlur;
uniform float uHighlight;
uniform float uEdgeWidth;
uniform float uSaturation;
uniform float uBrightness;
uniform float uContrast;
uniform float uTone;
uniform float uMagnification;
uniform float uAppearance;
uniform float3 uTint;
uniform float uTintAmount;
uniform float3 uAccent;
uniform float uSelection;
uniform float uSelectionStrength;
uniform float uSheen;
uniform float uPrism;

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

    // Refraction pull and lens magnification, as in liquid_glass.wgsl.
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

    // Map this pane's fragment + refraction shift into wallpaper bitmap pixels.
    float2 globalPx = uOrigin + fragCoord + shift;
    float2 bmp = (globalPx - uCropOffset) * uInvScale;
    float spread = uChromatic * 0.65;
    float2 dispBmp = (shift + normal * (5.0 * unit)) * uInvScale;

    float rimMix = band > 0.0 ? 1.0 - smoothstep(0.0, band * 1.35, within) : 0.0;
    float3 rgb;
    if (uBlur > 0.5) {
        // Frosted body: the pre-blurred quarter-res copy, slightly dispersed
        // at the outer rim.
        float2 fcoord = bmp / max(uFrostScale, 1.0);
        float2 fdisp = dispBmp / max(uFrostScale, 1.0);
        if (spread > 0.001 && pull > 0.0) {
            rgb.r = uFrost.eval(fcoord - fdisp * spread).r;
            rgb.g = uFrost.eval(fcoord).g;
            rgb.b = uFrost.eval(fcoord + fdisp * spread).b;
        } else {
            rgb = uFrost.eval(fcoord).rgb;
        }
        // Crystal refracting rim: the edge bends the sharp backdrop while the
        // centre stays softly frosted.
        if (rimMix > 0.001) {
            float3 sharp;
            if (spread > 0.001) {
                sharp.r = uBackdrop.eval(bmp - dispBmp * spread).r;
                sharp.g = uBackdrop.eval(bmp).g;
                sharp.b = uBackdrop.eval(bmp + dispBmp * spread).b;
            } else {
                sharp = uBackdrop.eval(bmp).rgb;
            }
            rgb = mix(rgb, sharp, clamp(rimMix * 0.55, 0.0, 1.0));
        }
    } else {
        if (spread > 0.001 && pull > 0.0) {
            rgb.r = uBackdrop.eval(bmp - dispBmp * spread).r;
            rgb.g = uBackdrop.eval(bmp).g;
            rgb.b = uBackdrop.eval(bmp + dispBmp * spread).b;
        } else {
            rgb = uBackdrop.eval(bmp).rgb;
        }
    }

    // Tone, saturation, contrast and tint (liquid_glass.wgsl, sRGB space).
    // The highlight ceiling stays open enough for a colourful wallpaper to
    // read through the pane instead of collapsing into a flat dark face.
    float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    float chroma = max(max(rgb.r, rgb.g), rgb.b) - min(min(rgb.r, rgb.g), rgb.b);
    float strength = uTone;
    float soften = 0.26 * strength * smoothstep(0.12, 0.72, chroma);
    float saturation = uSaturation * (1.0 - soften);
    float dark = uAppearance;
    float low = mix(0.36, 0.10, dark);
    float high = mix(0.99, 0.82, dark);
    float toned = mix(luma, low + (high - low) * luma, strength);
    rgb = float3(toned, toned, toned) + (rgb - float3(luma, luma, luma)) * saturation;
    rgb = (rgb - 0.5) * uContrast + 0.5 + uBrightness;
    rgb = clamp(mix(rgb, uTint, uTintAmount), float3(0.0), float3(1.0));

    // Overhead lighting: crisp top-left specular hairline, soft caustic bloom
    // inside the rim, a bounced bottom-right rim, and a faint inner shadow
    // where the glass is thickest.
    float light = uHighlight;
    float2 lightDir = normalize(float2(-0.52, -0.85));
    float facing = dot(normal, lightDir);
    float topFace = clamp(facing, 0.0, 1.0);
    float lowFace = clamp(-facing, 0.0, 1.0);
    float rimT = 1.0 - smoothstep(0.0, 1.5 * unit, within);
    float innerT = 1.0 - clamp(within / max(band, 1.0), 0.0, 1.0);

    float rimLight = pow(topFace, 1.4) * rimT + 0.30 * pow(lowFace, 2.0) * rimT;
    float bloom = pow(topFace, 2.2) * pow(innerT, 2.4) * 0.34
                + pow(lowFace, 2.0) * pow(innerT, 3.0) * 0.10;
    rgb += (float3(1.0) - rgb) * light * clamp(rimLight * 0.80 + bloom * 0.72, 0.0, 1.0);

    float farEdge = (1.0 - smoothstep(0.0, 8.0 * unit, within)) * (0.35 + 0.65 * lowFace);
    rgb *= 1.0 - clamp(farEdge * 0.16 * (1.0 - light * 0.45), 0.0, 0.45);

    // Prismatic iridescence on the refracting rim: hue rotates with the rim
    // normal, so the edge catches a thin spectral fringe like real dispersion.
    float hue = normal.x * 2.2 + normal.y * 1.15;
    float3 fringe = float3(
        0.5 + 0.5 * sin(hue),
        0.5 + 0.5 * sin(hue + 2.094),
        0.5 + 0.5 * sin(hue + 4.188)
    );
    float prismBand = (1.0 - smoothstep(0.0, band * 0.95, within)) * uPrism;
    rgb += (fringe - 0.5) * prismBand * (0.45 + 0.55 * (0.5 + 0.5 * facing)) * 0.22;

    // Soft diagonal glass sheen across the face.
    float2 q = local / max(half_size, float2(1.0, 1.0));
    float streak = exp(-pow((dot(q, float2(0.62, 0.78)) - 0.10) / 0.28, 2.0));
    float falloff = clamp(1.0 - length(q) * 0.5, 0.0, 1.0);
    rgb += (float3(1.0) - rgb) * uSheen * 0.05 * streak * falloff;

    // Selected panes pick up an accent wash and a faint accent rim glow.
    rgb = mix(rgb, uAccent, uSelection * uSelectionStrength);
    rgb += uAccent * (uSelection * 0.10 * (rimT + 0.4 * bloom));
    return half4(clamp(rgb, float3(0.0), float3(1.0)), 1.0);
}
"""
