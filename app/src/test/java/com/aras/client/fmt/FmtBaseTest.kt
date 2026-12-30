package com.aras.client.fmt

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FmtBaseTest {

    @Test
    fun `query parser keeps equals signs in values and accepts bare flags`() {
        val uri = URI("vless://id@example.com:443?security=tls&extra=abc%3D%3D&flag&trailing=")
        val params = FmtBase().getQueryParam(uri)

        assertEquals("tls", params["security"])
        assertEquals("abc==", params["extra"])
        assertEquals("", params["flag"])
        assertEquals("", params["trailing"])
    }

    @Test
    fun `query parser tolerates empty segments and an absent query`() {
        val base = FmtBase()
        assertTrue(base.getQueryParam(URI("vless://id@example.com:443")).isEmpty())
        assertEquals(
            mapOf("a" to "1"),
            base.getQueryParam(URI("vless://id@example.com:443?a=1&&")),
        )
    }

    @Test
    fun `hysteria2 ech value with base64 padding survives import`() {
        val profile = Hysteria2Fmt.parse(
            "hysteria2://pw@example.com:443?insecure=1&ech=YWJjZA==#node"
        )

        assertEquals("YWJjZA==", profile.echConfigList)
        assertEquals(true, profile.insecure)
    }

    @Test
    fun `anytls and mieru decode percent-escaped credentials exactly once`() {
        val anytls = AnytlsFmt.parse("anytls://p%2520w@example.com:443")!!
        assertEquals("p%20w", anytls.password)

        val mieru = MieruFmt.parse("mieru://user:p%2520w@example.com:443")!!
        assertEquals("user", mieru.username)
        assertEquals("p%20w", mieru.password)
    }
}
