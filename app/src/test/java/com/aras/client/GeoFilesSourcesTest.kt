package com.aras.client

import org.junit.Assert.assertEquals
import org.junit.Test

class GeoFilesSourcesTest {

    @Test
    fun `the default geo source is the maintained iran rules repo`() {
        assertEquals(AppConfig.IRAN_GEO_FILES_SOURCE, AppConfig.GEO_FILES_SOURCES.first())
        assertEquals(AppConfig.IRAN_GEO_FILES_SOURCE, AppConfig.resolveGeoFilesSource(null))
        assertEquals(AppConfig.IRAN_GEO_FILES_SOURCE, AppConfig.resolveGeoFilesSource(""))
    }

    @Test
    fun `a retired saved source falls back to the default`() {
        assertEquals(
            AppConfig.IRAN_GEO_FILES_SOURCE,
            AppConfig.resolveGeoFilesSource("retired/Iran-v2ray-rules")
        )
        assertEquals(
            AppConfig.IRAN_GEO_FILES_SOURCE,
            AppConfig.resolveGeoFilesSource("retired/Iran-xray-rules")
        )
    }

    @Test
    fun `a saved source that still exists is preserved`() {
        assertEquals(
            "Loyalsoldier/v2ray-rules-dat",
            AppConfig.resolveGeoFilesSource("Loyalsoldier/v2ray-rules-dat")
        )
        assertEquals(
            "runetfreedom/russia-v2ray-rules-dat",
            AppConfig.resolveGeoFilesSource("runetfreedom/russia-v2ray-rules-dat")
        )
    }

    @Test
    fun `a renamed source is carried over to its current name`() {
        assertEquals(
            "Loyalsoldier/v2ray-rules-dat",
            AppConfig.resolveGeoFilesSource("Loyalsoldier/xray-rules-dat")
        )
        assertEquals(
            "runetfreedom/russia-v2ray-rules-dat",
            AppConfig.resolveGeoFilesSource("runetfreedom/russia-xray-rules-dat")
        )
    }
}
