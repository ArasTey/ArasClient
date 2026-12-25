package com.aras.client.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Below Android 12 there is no platform Material You scheme, so Dynamic is
 * derived from the wallpaper seed colour. It must stay readable, keep the
 * requested light/dark half, and tint both Normal and Glass palettes.
 */
class LegacyDynamicThemeTest {

    private fun contrast(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    @Test
    fun darkDynamicSchemeStaysDarkAndReadable() {
        val scheme = deriveLegacyDynamicScheme(Color(0xFF3B82F6), dark = true)

        assertTrue(scheme.background.luminance() < 0.1f)
        assertTrue(contrast(scheme.onBackground, scheme.background) >= 4.5f)
        assertTrue(contrast(scheme.primary, scheme.background) >= 3f)
        assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5f)
    }

    @Test
    fun lightDynamicSchemeStaysLightAndReadable() {
        val scheme = deriveLegacyDynamicScheme(Color(0xFF3B82F6), dark = false)

        assertTrue(scheme.background.luminance() > 0.8f)
        assertTrue(contrast(scheme.onBackground, scheme.background) >= 4.5f)
        assertTrue(contrast(scheme.primary, scheme.background) >= 3f)
        assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5f)
    }

    @Test
    fun differentWallpaperSeedsProduceDifferentSchemes() {
        val blue = deriveLegacyDynamicScheme(Color(0xFF1E88E5), dark = true)
        val red = deriveLegacyDynamicScheme(Color(0xFFE53935), dark = true)

        assertNotEquals(blue.primary, red.primary)
        assertNotEquals(blue.background, red.background)
        assertTrue(red.primary.red > red.primary.blue)
    }

    @Test
    fun grayscaleWallpaperSeedsStillKeepReadableContrast() {
        listOf(Color.Black, Color(0xFF808080), Color.White).forEach { seed ->
            listOf(true, false).forEach { dark ->
                val scheme = deriveLegacyDynamicScheme(seed, dark)
                assertTrue(contrast(scheme.onBackground, scheme.background) >= 4.5f)
                assertTrue(contrast(scheme.primary, scheme.background) >= 3f)
                assertTrue(contrast(scheme.onPrimary, scheme.primary) >= 4.5f)
            }
        }
    }

    @Test
    fun legacyDynamicPaletteTintsNormalAndGlass() {
        val scheme = deriveLegacyDynamicScheme(Color(0xFF8E24AA), dark = true)
        val normal = paletteFor(scheme, dark = true, liquid = false, tinted = true)
        val glass = paletteFor(scheme, dark = true, liquid = true, tinted = true)

        assertEquals(scheme.primary, normal.accent)
        assertEquals(scheme.primary, glass.accent)
        assertEquals(scheme.background, glass.canvas)
    }
}
