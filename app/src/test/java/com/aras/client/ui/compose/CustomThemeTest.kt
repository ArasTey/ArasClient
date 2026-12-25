package com.aras.client.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Custom colors are shared by the Normal and Glass renderers, so the palette
 * derived for Normal mode must follow the chosen accent/background, keep the
 * primary's hue, and hold readable contrast even for awkward mid-tone picks.
 */
class CustomThemeTest {

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    @Test
    fun darkCustomPaletteUsesChosenAccentInNormalMode() {
        val primary = Color(0xFFE53935)
        val background = Color(0xFF0B0C1A)
        val scheme = deriveCustomScheme(primary, background)
        val palette = paletteFor(scheme, dark = true, liquid = false, tinted = true)

        assertFalse(palette.isLiquid)
        assertTrue(palette.isDark)
        assertEquals(scheme.primary, palette.accent)
        assertEquals(background, palette.canvas)
        assertTrue(contrast(palette.chipText, background) >= 4.5f)
        assertTrue(contrast(palette.faint, background) >= 3.5f)
        assertTrue(contrast(palette.railSelectedText, palette.railSelectedTop) >= 3f)
    }

    @Test
    fun secondaryStaysInThePrimaryHueInsteadOfTurningOrangeOnRed() {
        val scheme = deriveCustomScheme(Color(0xFFE53935), Color(0xFF0B0C1A))
        assertTrue(scheme.secondary.red > scheme.secondary.green)
        assertTrue(scheme.secondary.red > scheme.secondary.blue)
        assertTrue(scheme.tertiary.red > scheme.tertiary.green)
        assertTrue(contrast(scheme.secondary, scheme.background) >= 3f)
    }

    @Test
    fun midToneBackgroundUsesDarkInkWithReadableContrast() {
        val background = Color(0xFF808080)
        val scheme = deriveCustomScheme(Color(0xFF2BA9F5), background)

        // The old fixed cutoff treated this mid gray as dark but picked light
        // ink, leaving only ~3.9:1 text. It should be a light scheme with dark ink.
        assertTrue(contrast(scheme.onBackground, background) >= 4.5f)
        assertTrue(scheme.onBackground.luminance() < background.luminance())
        assertTrue(scheme.surface.luminance() > background.luminance())
        assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5f)
        assertTrue(contrast(scheme.onSurfaceVariant, background) >= 4.5f)
    }

    @Test
    fun lowContrastPrimaryIsLiftedOffTheBackground() {
        val scheme = deriveCustomScheme(Color.White, Color.White)
        assertTrue(contrast(scheme.primary, scheme.background) >= 3f)
        assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5f)
        assertTrue(contrast(scheme.onBackground, scheme.background) >= 4.5f)
    }

    @Test
    fun lightNormalPaletteStaysFlatAndTinted() {
        val primary = Color(0xFFE53935)
        val background = Color(0xFFFFFFFF)
        val scheme = deriveCustomScheme(primary, background)
        val palette = paletteFor(scheme, dark = false, liquid = false, tinted = true)

        assertFalse(palette.isLiquid)
        assertFalse(palette.isDark)
        assertEquals(scheme.primary, palette.accent)
        assertEquals(background, palette.canvas)
        assertTrue(contrast(palette.chipText, background) >= 4.5f)
    }
}
