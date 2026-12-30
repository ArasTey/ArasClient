package com.aras.client.core

import android.util.Log
import com.aras.client.AppConfig
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.EConfigType
import com.aras.client.enums.NetworkType
import com.aras.client.util.JsonUtil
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
 * Config-generation tests for the protocols that depend on patches carried by the
 * bundled core rather than on stock Xray-core.
 *
 * The core is a prebuilt native AAR that CI rebuilds from source, so nothing in the
 * unit-test suite can catch a patch silently dropping out of that build. These tests
 * pin the *Kotlin* half of the contract — the JSON handed to the core — so a
 * regression there is caught by `testDebugUnitTest` rather than on a user's device.
 */
class CoreOutboundBuilderTest {

    private lateinit var mockLog: MockedStatic<Log>

    @Before
    fun setUp() {
        mockLog = mockStatic(Log::class.java)
        TestSettings.install()
    }

    @After
    fun tearDown() {
        mockLog.close()
    }

    // An IP address keeps getServerAddress() off HttpUtil's resolver, so these stay
    // pure JVM tests with no Android or network dependency.
    private fun profile(type: EConfigType) = ProfileItem(
        configType = type,
        remarks = "test",
        server = "1.2.3.4",
        serverPort = "443",
    )

    @Test
    fun `hysteria2 insecure links keep allowInsecure in the generated outbound`() {
        val profile = com.aras.client.fmt.Hysteria2Fmt.parse(
            "hysteria2://secret@1.2.3.4:443?insecure=1&sni=example.com#node"
        )

        val outbound = CoreOutboundBuilder.convert(profile)

        assertNotNull(outbound)
        assertEquals("hysteria", outbound!!.protocol)
        assertEquals(NetworkType.HYSTERIA.type, outbound.streamSettings?.network)
        assertEquals(AppConfig.TLS, outbound.streamSettings?.security)
        assertEquals(true, outbound.streamSettings?.tlsSettings?.allowInsecure)
        assertEquals("example.com", outbound.streamSettings?.tlsSettings?.serverName)
        assertTrue(JsonUtil.toJson(outbound).contains("\"allowInsecure\":true"))
    }

    @Test
    fun `clash hysteria2 skip-cert-verify becomes allowInsecure`() {
        val link = com.aras.client.fmt.ClashYamlFmt.toLinks(
            "proxies: [{name: hy, type: hysteria2, server: 1.2.3.4, port: 443, password: pw, skip-cert-verify: true}]"
        ).links.single()
        val profile = com.aras.client.fmt.Hysteria2Fmt.parse(link)

        assertEquals(true, profile.insecure)
        val outbound = CoreOutboundBuilder.convert(profile)
        assertEquals(true, outbound?.streamSettings?.tlsSettings?.allowInsecure)
    }

    @Test
    fun `hysteria2 outbound is TLS even when the profile has no security set`() {
        val item = profile(EConfigType.HYSTERIA2).apply {
            password = "pw"
            security = null
        }

        val outbound = CoreOutboundBuilder.convert(item)

        assertEquals("hysteria", outbound?.protocol)
        assertEquals(AppConfig.TLS, outbound?.streamSettings?.security)
        assertNotNull(outbound?.streamSettings?.tlsSettings)
        assertEquals("pw", outbound?.streamSettings?.hysteriaSettings?.auth)
    }

    @Test
    fun `anytls outbound carries its password on both settings and transport`() {
        val item = profile(EConfigType.ANYTLS).apply { password = "s3cret" }

        val outbound = CoreOutboundBuilder.convert(item)

        assertNotNull(outbound)
        assertEquals("anytls", outbound!!.protocol)
        assertEquals("s3cret", outbound.settings?.password)
        assertEquals(NetworkType.ANYTLS.type, outbound.streamSettings?.network)
        // The anytls transport authenticates with the password carried in anytlsSettings.
        assertEquals("s3cret", outbound.streamSettings?.anytlsSettings?.password)
        // AnyTLS is always TLS-wrapped; the builder defaults it when unset.
        assertEquals(AppConfig.TLS, outbound.streamSettings?.security)
    }

    @Test
    fun `anytls forces multiplex off because the transport multiplexes internally`() {
        val outbound = CoreOutboundBuilder.convert(
            profile(EConfigType.ANYTLS).apply { password = "s3cret" }
        )

        assertEquals(false, outbound?.mux?.enabled)
    }

    @Test
    fun `amneziawg reuses the wireguard protocol with the userspace tunnel`() {
        val item = profile(EConfigType.AMNEZIAWG).apply {
            publicKey = "pubkey"
            secretKey = "secretkey"
            localAddress = "10.0.0.2/32"
        }

        val outbound = CoreOutboundBuilder.convert(item)

        assertNotNull(outbound)
        // AmneziaWG shares the plain WireGuard outbound; only the peer differs.
        assertEquals("wireguard", outbound!!.protocol)
        // Kernel TUN cannot apply junk packets, so the userspace device is mandatory.
        assertEquals(true, outbound.settings?.noKernelTun)
        // Cloudflare WARP endpoints drop IPv6 handshakes; AWG binds v4 only, and
        // the IPv6 route goes with the IPv6 address it would have covered.
        assertEquals(listOf("0.0.0.0/0"), outbound.settings?.peers?.firstOrNull()?.allowedIPs)
    }

    @Test
    fun `amneziawg applies obfuscation defaults to profiles saved before the params existed`() {
        val item = profile(EConfigType.AMNEZIAWG).apply {
            publicKey = "pubkey"
            secretKey = "secretkey"
        }

        val peer = CoreOutboundBuilder.convert(item)?.settings?.peers?.firstOrNull()

        assertNotNull(peer)
        assertEquals(4, peer!!.junkPacketCount)
        assertEquals(40, peer.junkPacketMinSize)
        assertEquals(70, peer.junkPacketMaxSize)
        assertEquals(15, peer.initPacketJunkSize)
        assertEquals(20, peer.responsePacketJunkSize)
        assertEquals(listOf(1), peer.initPacketJunkHeader)
        assertEquals(listOf(2), peer.responsePacketJunkHeader)
        assertEquals(listOf(3), peer.cookiePacketJunkHeader)
        assertEquals(listOf(4), peer.transportPacketJunkHeader)
    }

    @Test
    fun `amneziawg keeps explicitly configured obfuscation params`() {
        val item = profile(EConfigType.AMNEZIAWG).apply {
            publicKey = "pubkey"
            secretKey = "secretkey"
            junkPacketCount = "9"
            junkPacketMinSize = "11"
            initPacketJunkHeader = "7,8,9"
        }

        val peer = CoreOutboundBuilder.convert(item)?.settings?.peers?.firstOrNull()

        assertEquals(9, peer?.junkPacketCount)
        assertEquals(11, peer?.junkPacketMinSize)
        assertEquals(listOf(7, 8, 9), peer?.initPacketJunkHeader)
    }

    @Test
    fun `amneziawg puts mimic packets on the peer under the core's json names`() {
        val item = profile(EConfigType.AMNEZIAWG).apply {
            publicKey = "pubkey"
            secretKey = "secretkey"
            mimicPackets = "<b 4f5054>\n<t>"
        }

        val peer = CoreOutboundBuilder.convert(item)?.settings?.peers?.firstOrNull()

        assertEquals("<b 4f5054>", peer?.mimicPacket1)
        assertEquals("<t>", peer?.mimicPacket2)
        assertNull(peer?.mimicPacket3)

        // The core reads proto3 json names, where mimic_packet_1 is mimicPacket1.
        val json = JsonUtil.toJson(peer)
        assertTrue(json.contains("\"mimicPacket1\""))
        assertTrue(json.contains("\"mimicPacket2\""))
    }

    @Test
    fun `amneziawg drops a malformed mimic spec before it reaches the core`() {
        val item = profile(EConfigType.AMNEZIAWG).apply {
            publicKey = "pubkey"
            secretKey = "secretkey"
            mimicPackets = "<b 4f5054>\n<nope>\n<t>"
        }

        val peer = CoreOutboundBuilder.convert(item)?.settings?.peers?.firstOrNull()

        // The bad spec is dropped, so the next one fills its slot rather than
        // leaving a hole the core would read as an absent packet.
        assertEquals("<b 4f5054>", peer?.mimicPacket1)
        assertEquals("<t>", peer?.mimicPacket2)
        assertNull(peer?.mimicPacket3)
    }

    @Test
    fun `a plain wireguard profile emits no mimic keys at all`() {
        val item = profile(EConfigType.WIREGUARD).apply {
            publicKey = "pubkey"
            secretKey = "secretkey"
        }

        val peer = CoreOutboundBuilder.convert(item)?.settings?.peers?.firstOrNull()

        assertNull(peer?.mimicPacket1)
        assertNull(peer?.mimicPacket2)
    }

    @Test
    fun `amneziawg drops ipv6 local addresses so the tunnel binds v4 only`() {
        val item = profile(EConfigType.AMNEZIAWG).apply {
            publicKey = "pubkey"
            secretKey = "secretkey"
            localAddress = "10.0.0.2/32,fd00::2/128"
        }

        val address = CoreOutboundBuilder.convert(item)?.settings?.address as? List<*>

        assertNotNull("expected a list of local addresses", address)
        assertTrue("expected only IPv4 addresses, got $address",
            requireNotNull(address).all { entry -> (entry as? String).orEmpty().none { it == ':' } })
    }

    @Test
    fun `vless blank encryption defaults to none for the core`() {
        for (encryption in listOf(null, "", "   ")) {
            val item = profile(EConfigType.VLESS).apply {
                password = "11111111-1111-1111-1111-111111111111"
                method = encryption
                network = NetworkType.TCP.type
            }

            val outbound = CoreOutboundBuilder.convert(item)

            assertEquals("none", outbound?.settings?.encryption)
        }
    }

    @Test
    fun `reality populates realitySettings and leaves tlsSettings unset`() {
        val item = profile(EConfigType.VLESS).apply {
            security = AppConfig.REALITY
            publicKey = "pbk"
            shortId = "abcd"
            spiderX = "/"
            network = NetworkType.TCP.type
        }

        val stream = CoreOutboundBuilder.convert(item)?.streamSettings

        assertEquals(AppConfig.REALITY, stream?.security)
        assertNotNull("realitySettings must be set", stream?.realitySettings)
        assertNull("tlsSettings must be unset for reality", stream?.tlsSettings)
    }

    @Test
    fun `tls populates tlsSettings and leaves realitySettings unset`() {
        val item = profile(EConfigType.TROJAN).apply {
            password = "pw"
            security = AppConfig.TLS
            network = NetworkType.TCP.type
        }

        val stream = CoreOutboundBuilder.convert(item)?.streamSettings

        assertEquals(AppConfig.TLS, stream?.security)
        assertNotNull(stream?.tlsSettings)
        assertNull(stream?.realitySettings)
    }

    @Test
    fun `masque outbound uses the masque transport over tls`() {
        val item = profile(EConfigType.MASQUE).apply {
            host = "example.org"
            path = "/connect/{target}"
        }

        val outbound = CoreOutboundBuilder.convert(item)

        assertNotNull(outbound)
        assertEquals("masque", outbound!!.protocol)
        assertEquals(NetworkType.MASQUE.type, outbound.streamSettings?.network)
        // MASQUE is CONNECT-IP inside an HTTP/3 request — there is no plaintext mode.
        assertEquals(AppConfig.TLS, outbound.streamSettings?.security)
        assertNotNull(outbound.streamSettings?.tlsSettings)
        assertEquals("example.org", outbound.streamSettings?.masqueSettings?.host)
        assertEquals("/connect/{target}", outbound.streamSettings?.masqueSettings?.path)
    }

    @Test
    fun `masque forces multiplex off`() {
        val outbound = CoreOutboundBuilder.convert(profile(EConfigType.MASQUE))

        assertEquals(false, outbound?.mux?.enabled)
    }

    @Test
    fun `masque carries the resolver list from the profile`() {
        val item = profile(EConfigType.MASQUE).apply { remoteDNS = "1.1.1.1, 8.8.8.8" }

        val remoteDNS = CoreOutboundBuilder.convert(item)?.settings?.remoteDNS

        assertEquals(listOf("1.1.1.1", "8.8.8.8"), remoteDNS)
    }

    @Test
    fun `xdrive transport carries its service and folder onto any protocol`() {
        val item = profile(EConfigType.VLESS).apply {
            network = NetworkType.XDRIVE.type
            security = AppConfig.TLS
            xdriveService = "Google Drive"
            xdriveRemoteFolder = "tunnels"
            xdriveSecrets = "secret-a,secret-b"
        }

        val xdrive = CoreOutboundBuilder.convert(item)?.streamSettings?.xdriveSettings

        assertNotNull(xdrive)
        assertEquals("Google Drive", xdrive!!.service)
        assertEquals("tunnels", xdrive.remoteFolder)
        assertEquals(listOf("secret-a", "secret-b"), xdrive.secrets)
    }

    @Test
    fun `an aether profile dials the aether core's loopback listener`() {
        val item = ProfileItem(
            configType = EConfigType.AETHER,
            server = "2606:4700:d1::a29f:c0d1",
            serverPort = "928",
            aetherProtocol = "wg",
        )

        val outbound = CoreOutboundBuilder.convert(item)

        // The core holds the WARP identity, so the app's outbound is a SOCKS hop to it.
        assertEquals("socks", outbound?.protocol)
        assertEquals(AppConfig.LOOPBACK, outbound?.settings?.address)
        assertEquals(AppConfig.PORT_AETHER_SOCKS.toInt(), outbound?.settings?.port)
    }

    @Test
    fun `an aether profile honours its own listen port`() {
        val item = ProfileItem(
            configType = EConfigType.AETHER,
            aetherListenPort = "10820",
        )

        assertEquals(10820, CoreOutboundBuilder.convert(item)?.settings?.port)
    }

    @Test
    fun `a malformed aether listen port falls back to the default`() {
        // Falling back beats dropping the profile: the core is still reachable on the
        // default, and the editor is where a bad port is actually reported.
        val item = ProfileItem(
            configType = EConfigType.AETHER,
            aetherListenPort = "70000",
        )

        assertEquals(
            AppConfig.PORT_AETHER_SOCKS.toInt(),
            CoreOutboundBuilder.convert(item)?.settings?.port,
        )
    }

    @Test
    fun `a socks profile can target a local aether gateway`() {
        // Aether (patterniha/Aether) is a standalone app that exposes a local SOCKS5
        // listener. Pointing a SOCKS profile at it — optionally as the first hop of a
        // proxy chain, which CoreConfigManager links with sockopt.dialerProxy — routes
        // ArasClient's traffic out through Aether's WARP tunnel.
        val item = ProfileItem(
            configType = EConfigType.SOCKS,
            remarks = "aether",
            server = "127.0.0.1",
            serverPort = "1819",
        )

        val outbound = CoreOutboundBuilder.convert(item)

        assertNotNull(outbound)
        assertEquals("socks", outbound!!.protocol)
        assertEquals("127.0.0.1", outbound.settings?.address)
        assertEquals(1819, outbound.settings?.port)
    }

    @Test
    fun `a profile with a non-numeric port is skipped instead of throwing`() {
        // convertProfile2Outbound only guards a null return, so a thrown
        // NumberFormatException here would abort the whole config build.
        val item = profile(EConfigType.VLESS).apply {
            serverPort = "not-a-port"
            security = AppConfig.TLS
            network = NetworkType.TCP.type
        }

        assertNull(CoreOutboundBuilder.convert(item))
    }

    @Test
    fun `a profile with an out of range port is skipped`() {
        val item = profile(EConfigType.TROJAN).apply {
            serverPort = "70000"
            password = "pw"
            security = AppConfig.TLS
        }

        assertNull(CoreOutboundBuilder.convert(item))
    }

    @Test
    fun `a protocol with no builder yields no outbound instead of a broken one`() {
        // Policies and proxy chains are resolved elsewhere; the builder must decline
        // them rather than emit a half-populated outbound the core would reject.
        assertNull(CoreOutboundBuilder.convert(profile(EConfigType.POLICYGROUP)))
    }

    @Test
    fun `a wireguard peer covers the whole tunnel`() {
        val peer = CoreOutboundBuilder.convert(wireguardProfile())?.settings?.peers?.firstOrNull()

        // The device routes packets into the tunnel by the peer's allowed IPs.
        // Without them it has no route and drops everything it is handed, which
        // reads as a tunnel that comes up and carries nothing.
        assertEquals(listOf("0.0.0.0/0"), peer?.allowedIPs)
    }

    @Test
    fun `a wireguard peer keeps its mapping alive`() {
        // Without a keep-alive the peer's NAT mapping expires after a few minutes
        // and the tunnel goes quiet.
        assertEquals(25, CoreOutboundBuilder.convert(wireguardProfile())?.settings?.peers?.firstOrNull()?.keepAlive)

        val own = wireguardProfile().apply { keepAlive = "45" }
        assertEquals(45, CoreOutboundBuilder.convert(own)?.settings?.peers?.firstOrNull()?.keepAlive)

        // Zero turns it off, and is not mistaken for "not set".
        val off = wireguardProfile().apply { keepAlive = "0" }
        assertEquals(0, CoreOutboundBuilder.convert(off)?.settings?.peers?.firstOrNull()?.keepAlive)
    }

    @Test
    fun `wireguard uses the userspace tunnel`() {
        // The kernel TUN needs CAP_NET_ADMIN, which an unprivileged app has not,
        // and in root mode it would create a second TUN device fighting the app's.
        assertEquals(true, CoreOutboundBuilder.convert(wireguardProfile())?.settings?.noKernelTun)
    }

    @Test
    fun `the peer fields carry the names the core reads`() {
        val peer = CoreOutboundBuilder.convert(wireguardProfile())?.settings?.peers?.firstOrNull()

        val json = JsonUtil.toJson(peer)

        assertTrue(json.contains("\"allowedIPs\""))
        assertTrue(json.contains("\"keepAlive\""))
        assertTrue(json.contains("\"publicKey\""))
        assertTrue(json.contains("\"endpoint\""))
    }

    @Test
    fun `reserved bytes are only sent as three of them`() {
        // The core accepts the reserved bytes as an empty list or as exactly three,
        // and rejects the whole config otherwise.
        val three = wireguardProfile().apply { reserved = "1,2,3" }
        assertEquals(listOf(1, 2, 3), CoreOutboundBuilder.convert(three)?.settings?.reserved)

        val two = wireguardProfile().apply { reserved = "1,2" }
        assertNull(CoreOutboundBuilder.convert(two)?.settings?.reserved)

        val broken = wireguardProfile().apply { reserved = "a,b,c" }
        assertNull(CoreOutboundBuilder.convert(broken)?.settings?.reserved)
    }

    @Test
    fun `an ipv6 endpoint is bracketed`() {
        val item = wireguardProfile().apply { server = "2001:db8::1" }

        val peer = CoreOutboundBuilder.convert(item)?.settings?.peers?.firstOrNull()

        assertEquals("[2001:db8::1]:443", peer?.endpoint)
    }

    @Test
    fun `a wireguard profile without an endpoint yields no outbound`() {
        assertNull(CoreOutboundBuilder.convert(wireguardProfile().apply { serverPort = "0" }))
        assertNull(CoreOutboundBuilder.convert(wireguardProfile().apply { server = "" }))
    }

    private fun wireguardProfile() = profile(EConfigType.WIREGUARD).apply {
        publicKey = "pubkey"
        secretKey = "secretkey"
        localAddress = "10.0.0.2/32"
    }

    @Test
    fun `a dialMode lands in the sockopt of an ordinary outbound`() {
        val item = profile(EConfigType.VLESS).apply {
            password = "id"
            dialMode = "Decoy222.auto.chatgpt.com"
        }

        val outbound = CoreOutboundBuilder.convert(item)

        assertEquals("Decoy222.auto.chatgpt.com", outbound?.streamSettings?.sockopt?.dialMode)
    }

    @Test
    fun `a dialMode gives a wireguard outbound the sockopt it lacks`() {
        val item = wireguardProfile().apply { dialMode = "oob.0" }

        val outbound = CoreOutboundBuilder.convert(item)

        // WireGuard outbounds carry no streamSettings, but Xray still dials the
        // peer with sockopt, so one that holds only the dialMode is added.
        assertEquals("oob.0", outbound?.streamSettings?.sockopt?.dialMode)
        assertNull(outbound?.streamSettings?.network)
    }

    @Test
    fun `an aether profile leaves its dialMode to the exit node`() {
        val item = profile(EConfigType.AETHER).apply {
            aetherProtocol = "wg"
            dialMode = "Decoy222.auto.chatgpt.com"
        }

        val outbound = CoreOutboundBuilder.convert(item)

        // The outbound only reaches the loopback listener; the exit node is built
        // separately and takes the profile's dialMode there.
        assertNull(outbound?.streamSettings?.sockopt?.dialMode)
    }

    @Test
    fun `a blank dialMode writes no sockopt field`() {
        val item = profile(EConfigType.VLESS).apply {
            password = "id"
            dialMode = "  "
        }

        val outbound = CoreOutboundBuilder.convert(item)

        assertNull(outbound?.streamSettings?.sockopt?.dialMode)
    }

    @Test
    fun `the amneziawg outbound can be dumped for the end to end check`() {
        // The host check runs the app's own outbound through the real core, so
        // the JSON it runs has to be the JSON the app builds. The dump is written
        // only when a path is asked for, so the ordinary test run leaves nothing
        // behind.
        val path: String = System.getenv("ARAS_DUMP_OUTBOUND")
            ?: System.getProperty("aras.dump.outbound")
            ?: return
        val item = profile(EConfigType.AMNEZIAWG).apply {
            publicKey = "pubkey"
            secretKey = "secretkey"
            localAddress = "172.16.0.2/32"
        }

        val outbound = CoreOutboundBuilder.buildAmneziawgOutbound(item, ipv6Enabled = false)

        java.io.File(path).writeText(JsonUtil.toJsonPretty(outbound) ?: return)
    }

    @Test
    fun `the wireguard outbound can be dumped for the end to end check`() {
        val path: String = System.getenv("ARAS_DUMP_WIREGUARD_OUTBOUND")
            ?: System.getProperty("aras.dump.wireguard.outbound")
            ?: return
        val item = profile(EConfigType.WIREGUARD).apply {
            publicKey = "pubkey"
            secretKey = "secretkey"
            localAddress = "172.16.0.2/32"
        }

        val outbound = CoreOutboundBuilder.buildWireguardOutbound(item, ipv6Enabled = false)

        java.io.File(path).writeText(JsonUtil.toJsonPretty(outbound) ?: return)
    }
}
