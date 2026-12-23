package com.aras.client.fmt

import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.EConfigType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Hysteria2FmtTest {

    @Test
    fun `gecko obfs fills default packet sizes and round trips`() {
        val config = Hysteria2Fmt.parse("hysteria2://secret@example.com:443?obfs=gecko&obfs-password=pw#node")

        assertTrue(config.isGeckoObfs())
        assertEquals("gecko", config.obfs)
        assertEquals("pw", config.obfsPassword)
        assertEquals("512", config.minPacketSize)
        assertEquals("1200", config.maxPacketSize)

        val uri = "hysteria2://" + Hysteria2Fmt.toUri(config)
        assertTrue(uri.contains("obfs=gecko"))
        assertTrue(uri.contains("minPacketSize=512"))
        assertTrue(uri.contains("maxPacketSize=1200"))

        val again = Hysteria2Fmt.parse(uri)
        assertEquals("gecko", again.obfs)
        assertEquals("512", again.minPacketSize)
        assertEquals("1200", again.maxPacketSize)
    }

    @Test
    fun `packet sizes alone make the profile gecko`() {
        val config = ProfileItem.create(EConfigType.HYSTERIA2).apply {
            password = "secret"
            server = "example.com"
            serverPort = "443"
            obfsPassword = "pw"
            minPacketSize = "600"
            maxPacketSize = "1300"
        }
        assertTrue(config.isGeckoObfs())
        val uri = Hysteria2Fmt.toUri(config)
        assertTrue(uri.contains("obfs=gecko"))
        assertTrue(uri.contains("minPacketSize=600"))
        assertTrue(uri.contains("maxPacketSize=1300"))
    }

    @Test
    fun `salamander links stay salamander and none drops obfs`() {
        val salamander = Hysteria2Fmt.parse("hysteria2://secret@example.com:443?obfs=salamander&obfs-password=pw#node")
        assertFalse(salamander.isGeckoObfs())
        assertEquals("salamander", salamander.obfs)
        assertNull(salamander.minPacketSize)
        assertNull(salamander.maxPacketSize)

        val none = Hysteria2Fmt.parse("hysteria2://secret@example.com:443?obfs=none&obfs-password=pw#node")
        assertNull(none.obfs)
    }

    @Test
    fun `custom gecko packet sizes survive a uri round trip`() {
        val profile = Hysteria2Fmt.parse(
            "hy2://test@example.com/?obfs=gecko&obfs-password=secret&minPacketSize=600&maxPacketSize=1300"
        )
        val exported = "hysteria2://" + Hysteria2Fmt.toUri(profile)
        val reparsed = Hysteria2Fmt.parse(exported)

        assertEquals("gecko", reparsed.obfs)
        assertEquals("secret", reparsed.obfsPassword)
        assertEquals("600", reparsed.minPacketSize)
        assertEquals("1300", reparsed.maxPacketSize)
    }

    @Test
    fun `missing port defaults to 443 for both schemes`() {
        for (scheme in listOf("hysteria2", "hy2")) {
            val profile = Hysteria2Fmt.parse("$scheme://test@example.com/")
            assertEquals("example.com", profile.server)
            assertEquals("443", profile.serverPort)
        }
    }
}
