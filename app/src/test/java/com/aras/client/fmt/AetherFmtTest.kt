package com.aras.client.fmt

import android.util.Log
import com.aras.client.core.aether.AetherSniMode
import com.aras.client.dto.AetherEndpoint
import com.aras.client.dto.AetherRange
import com.aras.client.enums.AetherIpVersion
import com.aras.client.enums.AetherPerf
import com.aras.client.enums.AetherPsiphonCdnSet
import com.aras.client.enums.AetherProtocol
import com.aras.client.enums.AetherScanMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.MockedStatic
import org.mockito.Mockito.mockStatic

/**
 * The Aether share format is shared with the Aether app and PattNG, so the wire
 * values are the aether core's own: protocol `wg` not `wireguard`, IP version `v6`
 * not `ipv6`, obfuscation carried under `noize`. A link that parses here has to
 * round-trip back to the same thing.
 */
class AetherFmtTest {

    /** What AngConfigManager.shareConfig prepends to what a parser returns. */
    private val SCHEME = "aether://"

    private lateinit var mockLog: MockedStatic<Log>

    @Before
    fun setUp() {
        mockLog = mockStatic(Log::class.java)
    }

    @After
    fun tearDown() {
        mockLog.close()
    }

    @Test
    fun `parses a real wg link with an ipv6 endpoint`() {
        val link = "aether://[2606:4700:d1::a29f:c0d1]:928?protocol=wg&scan=balanced" +
            "&ip=v6#%D8%AA%D8%B3%D8%AA"

        val config = AetherFmt.parse(link)

        assertNotNull(config)
        assertEquals("تست", config!!.remarks)
        // The bracketed literal is canonicalised and the brackets dropped.
        assertEquals("2606:4700:d1::a29f:c0d1", config.server)
        assertEquals("928", config.serverPort)
        assertEquals("wg", config.aetherProtocol)
        assertEquals("balanced", config.aetherScanMode)
        assertEquals("v6", config.aetherIpVersion)
        // No `noize` in the link, so the core keeps its own choice.
        assertEquals("auto", config.aetherObfuscation)
    }

    @Test
    fun `round-trips a wg link through the profile`() {
        val link = "aether://[2606:4700:d1::a29f:c0d1]:928?protocol=wg&scan=balanced" +
            "&ip=v6#%D8%AA%D8%B3%D8%AA"

        val uri = AetherFmt.toUri(AetherFmt.parse(link)!!)

        assertEquals(link.removePrefix(SCHEME), uri)
    }

    @Test
    fun `carries the masque sni and its mode`() {
        val link = "aether://198.51.100.7:443?protocol=masque&scan=verified&ip=v4" +
            "&masque_sni_mode=manual&masque_sni=chatgpt.com#warp"
        val config = AetherFmt.parse(link)
        assertNotNull(config)
        assertEquals("manual", config!!.aetherMasqueSniMode)
        assertEquals("chatgpt.com", config.aetherMasqueSni)

        val again = AetherFmt.parse(SCHEME + AetherFmt.toUri(config))
        assertNotNull(again)
        assertEquals("manual", again!!.aetherMasqueSniMode)
        assertEquals("chatgpt.com", again.aetherMasqueSni)

        // A link written before the mode existed keeps its name as a manual choice.
        val old = AetherFmt.parse("aether://198.51.100.7:443?protocol=masque&masque_sni=grok.com")
        assertEquals("manual", old!!.aetherMasqueSniMode)
        assertEquals("grok.com", old.aetherMasqueSni)

        // Default writes no name and no mode at all.
        val plain = AetherFmt.parse("aether://198.51.100.7:443?protocol=masque")
        assertEquals("default", plain!!.aetherMasqueSniMode)
        assertTrue("masque_sni" !in AetherFmt.toUri(plain))

        // A mode the app does not know is the core's own name, and a name carried
        // beside it is not one the profile sends, so neither is written back.
        val bogus = AetherFmt.parse(
            "aether://198.51.100.7:443?protocol=masque&masque_sni_mode=bogus&masque_sni=grok.com"
        )
        assertEquals("default", bogus!!.aetherMasqueSniMode)
        assertTrue("masque_sni" !in AetherFmt.toUri(bogus))
    }

    @Test
    fun `round-trips a masque link with fragmentation and ech`() {
        // The endpoint must be an IP literal: the core scans addresses, so a hostname
        // is not something this format can carry.
        val link = "aether://198.51.100.7:443?protocol=masque&scan=verified" +
            "&noize=firewall&ip=v4&dns=1.1.1.1&exit_loc=DE" +
            "&transport=h2&fragment=1&fragment_size=64-128&fragment_delay=10&ech=1#warp"

        val config = AetherFmt.parse(link)
        assertNotNull(config)
        assertEquals("masque", config!!.aetherProtocol)
        assertEquals("198.51.100.7", config.server)
        assertEquals("443", config.serverPort)
        assertEquals("firewall", config.aetherObfuscation)
        assertEquals("h2", config.aetherTransport)
        assertEquals(true, config.aetherFragment)
        assertEquals("64-128", config.aetherFragmentSize)
        assertEquals("10", config.aetherFragmentDelay)
        assertEquals(true, config.aetherEch)
        assertEquals("1.1.1.1", config.aetherDns)
        assertEquals("DE", config.aetherExitLoc)

        assertEquals(link.removePrefix(SCHEME), AetherFmt.toUri(config))
    }

    @Test
    fun `round-trips the WARP API fields on a wg link`() {
        val link = "aether://198.51.100.7:443?protocol=wg&scan=balanced&ip=v4" +
            "&api_address=162.159.137.105&api_sni=api.cloudflareclient.com" +
            "&api_host=api.devices.cloudflare.com#warp"

        val config = AetherFmt.parse(link)
        assertNotNull(config)
        assertEquals("162.159.137.105", config!!.aetherApiAddress)
        assertEquals("api.cloudflareclient.com", config.aetherApiSni)
        assertEquals("api.devices.cloudflare.com", config.aetherApiHost)

        assertEquals(link.removePrefix(SCHEME), AetherFmt.toUri(config))

        // Blank ones leave the link without the parameters, and a config without
        // any gains no api query at all.
        assertEquals(
            "198.51.100.7:443?protocol=wg&scan=balanced&ip=v4#Aether%20%3E%20wg",
            AetherFmt.toUri(
                AetherFmt.parse("aether://198.51.100.7:443?protocol=wg&scan=balanced&ip=v4")!!.apply {
                    aetherApiAddress = ""
                    aetherApiHost = null
                }
            )
        )
    }

    @Test
    fun `a hostname endpoint is rejected, as the core scans addresses only`() {
        assertNull(AetherEndpoint.of("example.org", "443"))
        assertNotNull(AetherEndpoint.of("198.51.100.7", "443"))
    }

    @Test
    fun `a two hop link keeps both gateways and the outer address`() {
        val link = "aether://?protocol=gool&scan=balanced&ip=v4" +
            "&outer=198.51.100.1:2408&inner=198.51.100.2:2408#nested"

        val config = AetherFmt.parse(link)

        assertNotNull(config)
        assertEquals("gool", config!!.aetherProtocol)
        assertEquals("198.51.100.1:2408", config.aetherWiwOuter)
        assertEquals("198.51.100.2:2408", config.aetherWiwInner)
        // The outer gateway also fills the single fields the editor shows and saves.
        assertEquals("198.51.100.1", config.server)
        assertEquals("2408", config.serverPort)
    }

    @Test
    fun `a two hop link whose hops are the same host drops the inner one`() {
        val link = "aether://?protocol=mim&scan=balanced&ip=v4" +
            "&outer=198.51.100.1:2408&inner=198.51.100.1:928#same"

        val config = AetherFmt.parse(link)

        assertEquals("198.51.100.1:2408", config!!.aetherWiwOuter)
        assertNull(config.aetherWiwInner)
    }

    @Test
    fun `an unknown protocol falls back to wg and unknown scan to balanced`() {
        val config = AetherFmt.parse("aether://1.2.3.4:2408?protocol=nope&scan=nope")

        assertEquals(AetherProtocol.WIREGUARD.type, config!!.aetherProtocol)
        assertEquals(AetherScanMode.BALANCED.type, config.aetherScanMode)
        assertEquals(AetherIpVersion.V4.type, config.aetherIpVersion)
    }

    @Test
    fun `the legacy stealth scan name still reads as verified`() {
        val config = AetherFmt.parse("aether://1.2.3.4:2408?protocol=wg&scan=stealth")

        assertEquals(AetherScanMode.VERIFIED.type, config!!.aetherScanMode)
    }

    @Test
    fun `endpoints canonicalise ipv6 and reject malformed addresses`() {
        assertEquals("[2606:4700:d1::a29f:c0d1]:928",
            AetherEndpoint.parse("[2606:4700:d1::a29f:c0d1]:928").toString())
        // Compressed back to the longest zero run.
        assertEquals("2001:db8::1", AetherEndpoint.parse("[2001:0db8:0000:0000:0000:0000:0000:0001]:1")?.host)
        assertNull(AetherEndpoint.of("999.1.1.1", "2408"))
        assertNull(AetherEndpoint.of("1.2.3.4", "70000"))
        assertNull(AetherEndpoint.parse("no-port-here"))
    }

    @Test
    fun `fragment ranges are bounded`() {
        assertEquals("64", AetherRange.parse("64", AetherRange.FRAGMENT_SIZE)?.toString())
        assertEquals("64-128", AetherRange.parse("64-128", AetherRange.FRAGMENT_SIZE)?.toString())
        // Above the 4096 bound the whole setting is dropped rather than clamped.
        assertNull(AetherRange.parse("9000", AetherRange.FRAGMENT_SIZE))
        assertNull(AetherRange.parse("0", AetherRange.FRAGMENT_SIZE))
        assertTrue(AetherRange.FRAGMENT_DELAY.contains(1000))
    }

    @Test
    fun `round-trips a psiphon and tor profile`() {
        // A comma in a query value is percent-encoded on the way out, so the link is
        // compared field by field rather than byte for byte.
        val link = "aether://198.51.100.9:2408?protocol=wg&scan=balanced&ip=v4" +
            "&listen=10825&psiphon=chain&psiphon_mode=cdn&cdn_ips=1.2.3.4" +
            "&cdn_sets=cloudflare,github&tor=reverse&tor_bridges=first" +
            "&tor_relays=only&bridges=obfs4 1.2.3.4:443#carried"

        val config = AetherFmt.parse(link)
        assertNotNull(config)
        assertEquals("chain", config!!.aetherPsiphon)
        assertEquals("cdn", config.aetherPsiphonMode)
        assertEquals("1.2.3.4", config.aetherPsiphonCdnIps)
        assertEquals("reverse", config.aetherTor)
        assertEquals("first", config.aetherTorBridges)
        assertEquals("only", config.aetherTorRelays)
        assertEquals("10825", config.aetherListenPort)
        assertEquals("obfs4 1.2.3.4:443", config.aetherTorBridgeLines)
        assertEquals("cloudflare,github", config.aetherPsiphonCdnSets)

        val again = AetherFmt.parse(SCHEME + AetherFmt.toUri(config))!!
        assertEquals(config.aetherPsiphon, again.aetherPsiphon)
        assertEquals(config.aetherPsiphonCdnSets, again.aetherPsiphonCdnSets)
        assertEquals(config.aetherTor, again.aetherTor)
        assertEquals(config.aetherTorBridgeLines, again.aetherTorBridgeLines)
    }

    @Test
    fun `psiphon and tor off are stored as absent, not as the word off`() {
        val config = AetherFmt.parse("aether://1.2.3.4:2408?protocol=wg&scan=balanced&ip=v4")!!

        assertNull(config.aetherPsiphon)
        assertNull(config.aetherTor)
    }

    @Test
    fun `normalizing refuses a reverse carrier on a wireguard profile`() {
        val config = AetherFmt.parse("aether://1.2.3.4:2408?protocol=wg&scan=balanced&ip=v4&psiphon=reverse")!!
        // Psiphon and Tor carry TCP alone; WARP WireGuard endpoints answer on UDP.
        assertEquals(AetherFmt.Problem.PSIPHON_NEEDS_MASQUE, AetherFmt.normalize(config))
    }

    @Test
    fun `normalizing allows a reverse carrier once the protocol is masque`() {
        // The MASQUE check is what lifts; reverse+chain is then the one pairing that nests.
        val config = AetherFmt.parse(
            "aether://1.2.3.4:443?protocol=masque&scan=balanced&ip=v4&psiphon=reverse&tor=chain"
        )!!
        assertNull(AetherFmt.normalize(config))
    }

    @Test
    fun `normalizing refuses two carriers on the same side of the tunnel`() {
        // Both inside the tunnel would leave the app nothing to dial them through.
        val both = AetherFmt.parse("aether://1.2.3.4:2408?protocol=wg&scan=balanced&ip=v4&psiphon=chain&tor=chain")!!
        assertEquals(AetherFmt.Problem.TOR_PSIPHON_CONFLICT, AetherFmt.normalize(both))

        // Two around it the core refuses outright.
        val bothOutside = AetherFmt.parse(
            "aether://1.2.3.4:443?protocol=masque&scan=balanced&ip=v4&psiphon=reverse&tor=reverse"
        )!!
        assertEquals(AetherFmt.Problem.TOR_PSIPHON_CONFLICT, AetherFmt.normalize(bothOutside))
    }

    @Test
    fun `normalizing accepts the one pairing that nests`() {
        val config = AetherFmt.parse(
            "aether://1.2.3.4:443?protocol=masque&scan=balanced&ip=v4&psiphon=reverse&tor=chain"
        )!!

        assertNull(AetherFmt.normalize(config))
    }

    @Test
    fun `normalizing insists on bridge lines when the profile says own`() {
        val config = AetherFmt.parse(
            "aether://1.2.3.4:2408?protocol=wg&scan=balanced&ip=v4&tor=chain&tor_bridges=own"
        )!!
        assertEquals(AetherFmt.Problem.TOR_BRIDGES_MISSING, AetherFmt.normalize(config))
    }

    @Test
    fun `normalizing reads bridge lines as a bridge file does`() {
        val config = AetherFmt.parse(
            "aether://1.2.3.4:2408?protocol=wg&scan=balanced&ip=v4&tor=chain&tor_bridges=own" +
                "&bridges=obfs4%201.2.3.4%3A443%3BBridge%20snowflake%205.6.7.8%3A443"
        )!!

        assertNull(AetherFmt.normalize(config))
        assertEquals(listOf("obfs4 1.2.3.4:443", "snowflake 5.6.7.8:443"),
            AetherFmt.bridgeLines(config.aetherTorBridgeLines))
    }

    @Test
    fun `normalizing rejects an exit rule that is not country codes`() {
        val bad = AetherFmt.parse("aether://1.2.3.4:2408?protocol=wg&scan=balanced&ip=v4&exit_loc=nowhere")!!
        assertEquals(AetherFmt.Problem.INVALID_EXIT_LOC, AetherFmt.normalize(bad))

        val good = AetherFmt.parse("aether://1.2.3.4:2408?protocol=wg&scan=balanced&ip=v4&exit_loc=de,nl")!!
        assertNull(AetherFmt.normalize(good))
        assertEquals("DE,NL", good.aetherExitLoc)
    }

    @Test
    fun `normalizing rejects a resolver that is neither an address nor an endpoint`() {
        val bad = AetherFmt.parse("aether://1.2.3.4:2408?protocol=wg&scan=balanced&ip=v4&dns=notadns")!!
        assertEquals(AetherFmt.Problem.INVALID_DNS, AetherFmt.normalize(bad))
    }

    @Test
    fun `the cdn sets are kept in their own order whatever order they arrive in`() {
        val parsed = AetherPsiphonCdnSet.parse("github, cloudflare ,stranger")
        assertEquals(listOf("cloudflare", "github"), parsed.map { it.type })
        assertEquals("cloudflare,github", AetherPsiphonCdnSet.join(parsed))
        assertNull(AetherPsiphonCdnSet.join(emptyList()))
    }

    @Test
    fun `a shared link carries the scheme exactly once`() {
        // AngConfigManager.shareConfig prepends the config type's own scheme, so the
        // parser must not add one of its own: that is what produced aether://aether://
        // on export.
        val config = AetherFmt.parse(
            "aether://[2606:4700:d1::bc72:61c5]:1070?protocol=wg&scan=balanced" +
                "&noize=balanced&ip=v6#%D9%81%D9%81"
        )!!

        val exported = "aether://" + AetherFmt.toUri(config)

        assertEquals(
            "aether://[2606:4700:d1::bc72:61c5]:1070?protocol=wg&scan=balanced" +
                "&noize=balanced&ip=v6#%D9%81%D9%81",
            exported,
        )
        assertEquals(1, exported.split("aether://").size - 1)
    }

    @Test
    fun `a profile with no remarks is given one on the way out`() {
        val config = AetherFmt.parse(
            "aether://198.51.100.9:2408?protocol=wg&scan=balanced&ip=v4"
        )!!
        config.remarks = ""

        val exported = AetherFmt.toUri(config)

        assertTrue("an empty fragment is not a name", !exported.endsWith("#"))
        assertEquals("Aether > wg", AetherFmt.defaultRemarks(config))
        assertTrue(
            "the name should be the path the traffic takes: $exported",
            exported.endsWith("#Aether%20%3E%20wg"),
        )
    }

    @Test
    fun `a nameless profile is named for every carrier in its path`() {
        fun name(link: String) = AetherFmt.defaultRemarks(AetherFmt.parse(link)!!)

        assertEquals("Aether > masq > psiphon", name("aether://198.51.100.9:2408?protocol=masque&psiphon=chain"))
        assertEquals("Aether > psiphon > masq", name("aether://198.51.100.9:2408?protocol=masque&psiphon=reverse"))
        assertEquals("Aether > masq > tor", name("aether://198.51.100.9:2408?protocol=masque&tor=chain"))
        assertEquals("Aether > psiphon", name("aether://198.51.100.9:2408?protocol=masque&psiphon=only"))
        assertEquals("Aether > gool", name("aether://198.51.100.9:2408?protocol=gool"))
    }

    @Test
    fun `a non-ascii remark survives a round trip`() {
        val link = "aether://[2606:4700:d1::bc72:61c5]:1070?protocol=wg&scan=balanced&ip=v6#%D9%81%D9%81"

        val config = AetherFmt.parse(link)!!
        val remarks = config.remarks
        assertTrue("the remark should not come back empty", remarks.isNotBlank())

        assertEquals(link, SCHEME + AetherFmt.toUri(config))
    }

    @Test
    fun `carries the Zero Trust and core settings through a round trip`() {
        val link = "aether://198.51.100.7:443?protocol=masque&scan=balanced&ip=v4&transport=h2" +
            "&team=acme&access_email=ops%40acme.test&access_id=cid&access_secret=csec" +
            "&access_token=jwt&gateway=1&route_block=ads.example&route_direct=cdn.example" +
            "&upstream=socks5%3A%2F%2F127.0.0.1%3A1080&keepalive=25&startup_secs=45" +
            "&validate_secs=12&reconnect_secs=3&mark=255&perf=high&quic_v2=0" +
            "&gool_classic=1&no_data_check=1&no_profile_retry=1&tls_verify=1#zt"

        val config = AetherFmt.parse(link)
        assertNotNull(config)
        assertEquals("acme", config!!.aetherTeam)
        assertEquals("ops@acme.test", config.aetherAccessEmail)
        assertEquals("cid", config.aetherAccessId)
        assertEquals("csec", config.aetherAccessSecret)
        assertEquals("jwt", config.aetherAccessToken)
        assertEquals(true, config.aetherGateway)
        assertEquals("ads.example", config.aetherRouteBlock)
        assertEquals("cdn.example", config.aetherRouteDirect)
        assertEquals("socks5://127.0.0.1:1080", config.aetherUpstream)
        assertEquals("25", config.aetherKeepalive)
        assertEquals("45", config.aetherStartupSecs)
        assertEquals("12", config.aetherValidateSecs)
        assertEquals("3", config.aetherReconnectSecs)
        assertEquals("255", config.aetherMark)
        assertEquals("high", config.aetherPerf)
        assertEquals(false, config.aetherQuicV2)
        assertEquals(true, config.aetherGoolClassic)
        assertEquals(true, config.aetherNoDataCheck)
        assertEquals(true, config.aetherNoProfileRetry)
        assertEquals(true, config.aetherTlsVerify)

        // and the stored form comes back as the same link, since every value was named
        assertEquals(link.removePrefix(SCHEME), AetherFmt.toUri(config))
    }

    @Test
    fun `the defaults leave the new settings out of a link`() {
        val config = AetherFmt.parse("aether://198.51.100.7:443?protocol=masque&ip=v4")!!
        val uri = AetherFmt.toUri(config)
        listOf(
            "team", "access_email", "access_id", "access_secret", "access_token",
            "gateway", "route_block", "route_direct", "upstream", "keepalive",
            "startup_secs", "validate_secs", "reconnect_secs", "mark", "perf",
            "quic_v2", "gool_classic", "no_data_check", "no_profile_retry", "tls_verify",
            "opener", "handshake_via", "nat64", "insecure",
        ).forEach { key ->
            assertTrue("$key should not be written when it is at its default: $uri", "$key=" !in uri)
        }
        // QUIC v2 is on unless the link says no; a missing field is not an off.
        assertNull(config.aetherQuicV2)
        assertEquals(AetherPerf.AUTO.type, AetherPerf.fromString(config.aetherPerf).type)
    }

    @Test
    fun `carries the aether 2_5 fields through a round trip`() {
        val link = "aether://198.51.100.7:443?protocol=masque&scan=balanced&ip=v4&transport=h3" +
            "&opener=stun&handshake_via=DE&masque_sni_mode=list" +
            "&masque_sni=grok.com%2Cchatgpt.com&insecure=1#openers"

        val config = AetherFmt.parse(link)!!
        assertEquals("stun", config.aetherOpener)
        assertEquals("DE", config.aetherHandshakeVia)
        assertEquals(true, config.aetherInsecure)
        assertEquals(AetherSniMode.LIST.type, config.aetherMasqueSniMode)
        assertEquals("grok.com,chatgpt.com", config.aetherMasqueSni)
        assertNull(AetherFmt.normalize(config))
        assertEquals(link.removePrefix(SCHEME), AetherFmt.toUri(config))

        // gool's NAT64 path is part of the gool link alone.
        val gool = AetherFmt.parse("aether://198.51.100.7:443?protocol=gool&ip=v4&nat64=NL%2CGB")!!
        assertEquals("NL,GB", gool.aetherNat64)
        assertNull(AetherFmt.normalize(gool))
        assertTrue("nat64=NL%2CGB" in AetherFmt.toUri(gool))
    }

    @Test
    fun `normalizing refuses a handshake helper the core cannot reach`() {
        // The helper moves an HTTP/3 handshake, so HTTP/2 is out; aether 2.5.2 hands over on IPv6 too.
        val onH2 = AetherFmt.parse(
            "aether://198.51.100.7:443?protocol=masque&ip=v4&transport=h2&handshake_via=DE",
        )!!
        assertEquals(AetherFmt.Problem.INVALID_HANDSHAKE_VIA, AetherFmt.normalize(onH2))

        val onV6 = AetherFmt.parse(
            "aether://198.51.100.7:443?protocol=masque&ip=v6&transport=h3&handshake_via=DE",
        )!!
        assertNull(AetherFmt.normalize(onV6))
        assertEquals("DE", onV6.aetherHandshakeVia)

        val malformed = AetherFmt.parse(
            "aether://198.51.100.7:443?protocol=masque&ip=v4&transport=h3&handshake_via=Germany",
        )!!
        assertEquals(AetherFmt.Problem.INVALID_HANDSHAKE_VIA, AetherFmt.normalize(malformed))
    }

    @Test
    fun `normalizing accepts a blank gateway and refuses one the core cannot dial`() {
        // No gateway named: the core scans for an exit when the profile runs.
        val scanning = AetherFmt.parse("aether://?protocol=wg#%D8%B3%D9%88%D8%B1%D8%AE")!!
        assertNull(AetherFmt.normalize(scanning))
        assertEquals("", AetherFmt.toUri(scanning).substringBefore('?'))

        // A gateway the core would drop at connect time (host name, IPv6 without
        // brackets, bad port) is refused instead of turning the profile into a scan.
        val ipv6 = AetherFmt.parse("aether://[2606:4700:d1::a29f:c0d1]:928?protocol=wg#v6")!!
        assertNull(AetherFmt.normalize(ipv6))
        ipv6.server = "gateway.example"
        assertEquals(AetherFmt.Problem.INVALID_PEER, AetherFmt.normalize(ipv6))
        ipv6.server = "2606:4700:d1::a29f:c0d1"
        ipv6.serverPort = "70000"
        assertEquals(AetherFmt.Problem.INVALID_PEER, AetherFmt.normalize(ipv6))
    }

    @Test
    fun `normalizing checks the two-hop gateways as a pair`() {
        val base = AetherFmt.parse("aether://?protocol=gool#%DA%AF%D9%88%D9%84")!!
        assertEquals("gool", base.aetherProtocol)

        // Scan mode: neither hop named.
        assertNull(AetherFmt.normalize(base))
        // Only one hop named cannot form a tunnel.
        base.aetherWiwOuter = "198.51.100.1:443"
        assertEquals(AetherFmt.Problem.INVALID_HOP, AetherFmt.normalize(base))
        // Both, each an IP with a port, and distinct.
        base.aetherWiwInner = "198.51.100.2:443"
        assertNull(AetherFmt.normalize(base))
        // The same gateway on both ends loops.
        base.aetherWiwInner = "198.51.100.1:443"
        assertEquals(AetherFmt.Problem.SHARED_HOP, AetherFmt.normalize(base))
        // Neither is a dialable endpoint.
        base.aetherWiwOuter = "outer.example:443"
        base.aetherWiwInner = "198.51.100.2:443"
        assertEquals(AetherFmt.Problem.INVALID_HOP, AetherFmt.normalize(base))
    }

    @Test
    fun `normalizing refuses a NAT64 the core does not know`() {
        val unknown = AetherFmt.parse("aether://198.51.100.7:443?protocol=gool&ip=v4&nat64=ZZ")!!
        assertEquals(AetherFmt.Problem.INVALID_NAT64, AetherFmt.normalize(unknown))

        // A /96 of one's own is accepted and canonicalised; "auto" and "off" are words.
        val prefix = AetherFmt.parse(
            "aether://198.51.100.7:443?protocol=gool&ip=v4&nat64=2a00%3A1098%3A2b%3A%3A1%3A0%3A0",
        )!!
        assertNull(AetherFmt.normalize(prefix))
        assertEquals("2A00:1098:2B::1:0:0/96", prefix.aetherNat64)

        val off = AetherFmt.parse("aether://198.51.100.7:443?protocol=gool&ip=v4&nat64=off")!!
        assertNull(AetherFmt.normalize(off))
        assertEquals("off", off.aetherNat64)
    }
}