package com.aras.client.core.aether

import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.AetherIpVersion
import com.aras.client.enums.EConfigType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The SNI pool and the per-profile selection rule. The core refuses anything that is
 * not a domain name (aether quic.rs, masque_sni_of, and dns.rs, valid_domain), so the
 * app has to refuse the same things before it hands the name over.
 */
class MasqueSniTest {

    private fun profile(block: ProfileItem.() -> Unit = {}) =
        ProfileItem(configType = EConfigType.AETHER).apply(block)

    @Test
    fun `the shipped pool is the manager's list, in its order`() {
        assertEquals(33, MasqueSniManager.DEFAULT_SNIS.size)
        assertEquals("chatgpt.com", MasqueSniManager.DEFAULT_SNIS.first())
        assertEquals("www.speedtest.net", MasqueSniManager.DEFAULT_SNIS.last())
        assertEquals("chatgpt.com", MasqueSniManager.DEFAULT_SNI)
        assertTrue(MasqueSniManager.DEFAULT_SNIS.contains("ws.chatgpt.com"))
    }

    @Test
    fun `a domain is kept, lowercased, without its trailing dot`() {
        assertEquals("chatgpt.com", MasqueSniManager.normalize("ChatGPT.com"))
        assertEquals("chatgpt.com", MasqueSniManager.normalize("  chatgpt.com. "))
        assertEquals("a_b.example", MasqueSniManager.normalize("a_b.example"))
        assertTrue(MasqueSniManager.isValid("speed.cloudflare.com"))
    }

    @Test
    fun `everything the core refuses is refused here`() {
        // An address, a scheme, a port, a path, a blank, a label of its own.
        assertNull(MasqueSniManager.normalize("1.2.3.4"))
        assertNull(MasqueSniManager.normalize("https://chatgpt.com"))
        assertNull(MasqueSniManager.normalize("chatgpt.com:443"))
        assertNull(MasqueSniManager.normalize("chatgpt.com/x"))
        assertNull(MasqueSniManager.normalize(""))
        assertNull(MasqueSniManager.normalize("   "))
        assertNull(MasqueSniManager.normalize("chatgpt..com"))
        assertNull(MasqueSniManager.normalize("a b.com"))
        assertNull(MasqueSniManager.normalize("münchen.de"))
        assertNull(MasqueSniManager.normalize("a".repeat(64) + ".com"))
        assertFalse(MasqueSniManager.isValid("chatgpt.com:443"))
    }

    @Test
    fun `the list drops blanks, duplicates and malformed names`() {
        val clean = MasqueSniManager.sanitize(
            listOf(" chatgpt.com ", "", "CHATGPT.com", "1.2.3.4", "grok.com", "bad name")
        )
        assertEquals(listOf("chatgpt.com", "grok.com"), clean)
    }

    @Test
    fun `a profile without a mode keeps its name as a manual choice`() {
        // A profile written before the mode existed: the name it carries is what it sends.
        assertEquals(AetherSniMode.MANUAL, MasqueSniManager.modeOf(profile { aetherMasqueSni = "grok.com" }))
        assertEquals(AetherSniMode.DEFAULT, MasqueSniManager.modeOf(profile()))
        assertEquals(AetherSniMode.CUSTOM, MasqueSniManager.modeOf(profile { aetherMasqueSniMode = "custom" }))
        assertEquals(AetherSniMode.DEFAULT, MasqueSniManager.modeOf(profile { aetherMasqueSniMode = "nonsense" }))
    }

    @Test
    fun `the active name is what the core is told`() {
        assertEquals("chatgpt.com", MasqueSniManager.activeSni(profile { aetherMasqueSniMode = "default"; aetherMasqueSni = "grok.com" }))
        assertEquals("grok.com", MasqueSniManager.activeSni(profile { aetherMasqueSniMode = "manual"; aetherMasqueSni = "grok.com" }))
        assertEquals("grok.com", MasqueSniManager.activeSni(profile { aetherMasqueSniMode = "custom"; aetherMasqueSni = "Grok.com" }))
        // A name the core would refuse is not one to send.
        assertNull(MasqueSniManager.activeSni(profile { aetherMasqueSniMode = "custom"; aetherMasqueSni = "1.2.3.4" }))
    }

    @Test
    fun `auto tries the saved winner first, then the pool`() {
        val pool = listOf("a.example", "b.example", "c.example")
        assertEquals(
            listOf("b.example", "a.example", "c.example"),
            MasqueSniManager.candidates(profile { aetherMasqueSniMode = "auto"; aetherMasqueSni = "b.example" }, pool),
        )
        assertEquals(
            pool,
            MasqueSniManager.candidates(profile { aetherMasqueSniMode = "auto" }, pool),
        )
        // A saved winner outside the pool is still tried first.
        assertEquals(
            listOf("z.example", "a.example", "b.example", "c.example"),
            MasqueSniManager.candidates(profile { aetherMasqueSniMode = "auto"; aetherMasqueSni = "z.example" }, pool),
        )
        // Manual and custom have one candidate; default has none.
        assertEquals(
            listOf("grok.com"),
            MasqueSniManager.candidates(profile { aetherMasqueSniMode = "manual"; aetherMasqueSni = "grok.com" }, pool),
        )
        assertTrue(MasqueSniManager.candidates(profile { aetherMasqueSniMode = "default" }, pool).isEmpty())
    }

    @Test
    fun `a sweep waits for the endpoint scan to give the profile a gateway`() {
        // A profile with no peer has nothing to dial: the sweep refuses rather than
        // spending a gateway sweep per name.
        assertFalse(AetherSniTester.hasGateway(profile { aetherProtocol = "masque" }))
        assertTrue(
            AetherSniTester.hasGateway(
                profile {
                    aetherProtocol = "masque"
                    server = "162.159.192.1"
                    serverPort = "443"
                },
            ),
        )

        // A two-hop tunnel needs both hops, not one.
        assertFalse(
            AetherSniTester.hasGateway(
                profile { aetherProtocol = "gool"; aetherWiwOuter = "1.2.3.4:443" },
            ),
        )
        assertTrue(
            AetherSniTester.hasGateway(
                profile {
                    aetherProtocol = "gool"
                    aetherWiwOuter = "1.2.3.4:443"
                    aetherWiwInner = "5.6.7.8:443"
                },
            ),
        )
    }

    @Test
    fun `the sweep tests the families the profile connects over`() {
        assertEquals(
            listOf(AetherIpVersion.V4, AetherIpVersion.V6),
            AetherSniTester.familiesFor(profile { aetherIpVersion = "both" }),
        )
        assertEquals(
            listOf(AetherIpVersion.V4),
            AetherSniTester.familiesFor(profile { aetherIpVersion = "v4" }),
        )
        assertEquals(
            listOf(AetherIpVersion.V6),
            AetherSniTester.familiesFor(profile { aetherIpVersion = "v6" }),
        )
    }
}
