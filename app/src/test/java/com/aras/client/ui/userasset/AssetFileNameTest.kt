package com.aras.client.ui.userasset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetFileNameTest {

    @Test
    fun `ordinary asset names are kept`() {
        assertTrue(isLocalAssetFileName("geoip.dat"))
        assertTrue(isLocalAssetFileName("my assets-v2.bin"))
        assertEquals("geoip.dat", sanitizeAssetFileName("geoip.dat"))
    }

    @Test
    fun `path separators and traversal names are rejected`() {
        assertFalse(isLocalAssetFileName("../secret"))
        assertFalse(isLocalAssetFileName("dir/file"))
        assertFalse(isLocalAssetFileName("dir\\file"))
        assertFalse(isLocalAssetFileName(".."))
        assertFalse(isLocalAssetFileName("."))
        assertFalse(isLocalAssetFileName("  "))
        assertFalse(isLocalAssetFileName("bad\u0000name"))
    }

    @Test
    fun `picked provider names are reduced to a safe final component`() {
        assertEquals("rules.dat", sanitizeAssetFileName("primary:Download/rules.dat"))
        assertEquals("rules.dat", sanitizeAssetFileName("C:\\Users\\me\\rules.dat"))
        assertEquals("rules.dat", sanitizeAssetFileName("  rules.dat  "))
        assertEquals("asset", sanitizeAssetFileName("../.."))
        assertEquals("asset", sanitizeAssetFileName(null))
        assertEquals("asset", sanitizeAssetFileName("   "))
    }
}
