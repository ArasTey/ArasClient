package com.aras.client.core.aether

import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.EConfigType
import org.junit.Assert.assertTrue
import org.junit.Test

    /**
     * The core refuses a command line it does not understand, and it refuses the whole
     * one rather than the flag it did not know: one unknown option and the process exits
     * with its help text instead of running.
     *
     * These are the flags the bundled aether accepts, taken from its source (aether cli.rs
     * of v2.5.0) once instead of probes at every version: an `--api-*` flag is on the list
     * only where the core of this release takes it.
     */
    class AetherFlagTest {

    /**
     * Verified against the real binaries, not taken from anyone's documentation:
     * the 2.1.0 set the app used to ship, and the two fingerprint flags below
     * re-probed against the bundled 2.3.0 (both accepted; the run reached tor
     * bootstrap rather than a flag error). The TLS extension flags took their
     * place as aether grew them — --tls13-ciphers, --tls-key-shares and
     * --enable-grease-sigalgs from 2.3.8 on, the rest from 2.3.10 on — and the
     * bundled 2.4.0 accepts every one of them, per its release notes.
     */
    private val accepted = setOf(
        "--bind", "--http-proxy", "--upstream", "--mark", "--exit-loc", "--exit-loc-secs",
        "--stats", "--stats-secs", "--quick-reconnect", "--no-quick-reconnect",
        "-4", "-6", "--dual", "--ip", "--peer", "--wg-peer", "--h2-peer",
        "--masque", "--wg", "--gool", "--mim", "--protocol",
        "--wiw-outer", "--wiw-inner", "--wiw-peers", "--wiw-scan",
        "--mim-outer", "--mim-inner", "--mim-peers", "--mim-scan",
        "--scan", "--turbo", "--balanced", "--thorough", "--verified", "--ironclad",
        "--noize", "--h2", "--h3", "--no-quic-v2", "--opener", "--handshake-via",
        "--nat64", "--insecure", "--native-lib-dir", "--ech", "--no-data-check",
        "--ech-dns", "--ech-domain", "--masque-sni", "--api-address", "--api-sni",
        "--api-host", "--tls-verify", "--gool-classic",
        "--validate-secs", "--startup-secs", "--reconnect-secs", "--dns",
        "--fragment", "--fragment-size", "--fragment-delay",
        "--keepalive", "--no-profile-retry",
        "--tor", "--tor-reverse", "--tor-only", "--tor-bind", "--tor-http",
        "--tor-bridge-file", "--tor-relays", "--tor-relay-ports",
        "--tor-bridges", "--no-tor-bridges", "--tor-bridge",
        "--tor-pt", "--tor-pt-dir", "--tor-dir",
        "--psiphon", "--psiphon-reverse", "--psiphon-only", "--psiphon-mode",
        "--psiphon-config", "--psiphon-cdn-ips", "--psiphon-cdn-sni", "--psiphon-bind",
        "--psiphon-http", "--psiphon-region", "--psiphon-dir", "--psiphon-bin",
        "--psiphon-cdn-sets", "--psiphon-server-entries",
        "--team", "--access-id", "--access-secret", "--access-email", "--access-token",
        "--gateway", "--route-block", "--route-direct", "--routes",
        "--config", "--wg-config", "--masque-config",
        "--tls-groups", "--tls-ciphers", "--disable-grease",
        "--tls13-ciphers", "--tls-key-shares", "--tls-sigalgs",
        "--enable-grease-sigalgs", "--tls-cert-compression", "--tls-alps",
        "--tls-trust-anchors", "--tls-server-padding", "--enable-ech-grease",
        "--disable-ocsp-stapling", "--disable-sct", "--disable-session-ticket",
        "--disable-extension-permutation",
        "--perf", "--log-level", "--verbose",
    )

    private fun profile(block: ProfileItem.() -> Unit = {}) =
        ProfileItem(configType = EConfigType.AETHER).apply(block)

    private fun assertOnlyAcceptedFlags(arguments: List<String>) {
        val flags = arguments.filter { it.startsWith("-") }
        flags.forEach { flag ->
            assertTrue(
                "the bundled aether rejects '$flag' and refuses the whole command line with it",
                flag in accepted,
            )
        }
    }

    @Test
    fun `a plain wireguard session emits only flags the core accepts`() {
        assertOnlyAcceptedFlags(
            AetherCoreManager.buildArguments(
                profile {
                    server = "198.51.100.9"
                    serverPort = "2408"
                    aetherProtocol = "wg"
                    aetherScanMode = "balanced"
                    aetherIpVersion = "v4"
                },
                port = 10819,
            )
        )
    }

    @Test
    fun `a masque session with fragmentation emits only accepted flags`() {
        assertOnlyAcceptedFlags(
            AetherCoreManager.buildArguments(
                profile {
                    server = "198.51.100.7"
                    serverPort = "443"
                    aetherProtocol = "masque"
                    aetherTransport = "h2"
                    aetherFragment = true
                    aetherFragmentSize = "64-128"
                    aetherFragmentDelay = "10"
                    aetherEch = true
                    aetherObfuscation = "firewall"
                },
                port = 10819,
            )
        )
    }

    @Test
    fun `a psiphon profile emits only accepted flags`() {
        // The server list was once a flag and is one again; the CDN edge sets went away
        // with the old core and came back with it.
        val arguments = AetherCoreManager.buildArguments(
            profile {
                server = "198.51.100.9"
                serverPort = "2408"
                aetherProtocol = "wg"
                aetherPsiphon = "chain"
                aetherPsiphonMode = "cdn"
                aetherPsiphonCdnIps = "1.2.3.4"
                aetherPsiphonCdnSni = "example.org"
                aetherPsiphonCdnSets = "cloudflare,github"
                aetherPsiphonRegion = "DE"
            },
            port = 10819,
        )
        assertOnlyAcceptedFlags(arguments)
        assertTrue("--psiphon" in arguments)
        assertTrue("1.2.3.4" in arguments)
        assertTrue("--psiphon-cdn-sets" in arguments)
        assertTrue("cloudflare,github" in arguments)
    }

    @Test
    fun `a tor profile emits only accepted flags`() {
        assertOnlyAcceptedFlags(
            AetherCoreManager.buildArguments(
                profile {
                    server = "198.51.100.9"
                    serverPort = "2408"
                    aetherProtocol = "masque"
                    aetherTor = "chain"
                    aetherTorBridges = "own"
                    aetherTorBridgeLines = "obfs4 1.2.3.4:443"
                    aetherTorRelays = "only"
                },
                port = 10819,
            )
        )
    }

    @Test
    fun `a two hop tunnel emits only accepted flags`() {
        listOf("gool", "mim").forEach { protocol ->
            assertOnlyAcceptedFlags(
                AetherCoreManager.buildArguments(
                    profile {
                        aetherProtocol = protocol
                        aetherWiwOuter = "198.51.100.1:2408"
                        aetherWiwInner = "198.51.100.2:2408"
                    },
                    port = 10819,
                )
            )
        }
    }

    @Test
    fun `a scan emits only accepted flags`() {
        assertOnlyAcceptedFlags(
            AetherCoreManager.buildArguments(
                profile {
                    server = "198.51.100.9"
                    serverPort = "2408"
                    aetherProtocol = "wg"
                    aetherExitLoc = "DE"
                    aetherDns = "1.1.1.1"
                },
                port = 10819,
                scan = true,
            )
        )
    }

    @Test
    fun `the Zero Trust and core settings emit only accepted flags`() {
        assertOnlyAcceptedFlags(
            AetherCoreManager.buildArguments(
                profile {
                    server = "198.51.100.7"
                    serverPort = "443"
                    aetherProtocol = "masque"
                    aetherTransport = "h2"
                    aetherTeam = "acme"
                    aetherAccessEmail = "ops@acme.test"
                    aetherGateway = true
                    aetherRouteBlock = "ads.example"
                    aetherRouteDirect = "cdn.example"
                    aetherUpstream = "socks5://127.0.0.1:1080"
                    aetherKeepalive = "25"
                    aetherStartupSecs = "45"
                    aetherValidateSecs = "12"
                    aetherReconnectSecs = "3"
                    aetherNoDataCheck = true
                    aetherQuicV2 = false
                    aetherTlsVerify = true
                    aetherPerf = "high"
                    aetherMark = "255"
                    aetherMasqueSni = "chatgpt.com"
                    aetherMasqueSniMode = "manual"
                },
                port = 10819,
            )
        )
    }

    @Test
    fun `a WireGuard session with a service token emits only accepted flags`() {
        assertOnlyAcceptedFlags(
            AetherCoreManager.buildArguments(
                profile {
                    server = "198.51.100.9"
                    serverPort = "2408"
                    aetherProtocol = "wg"
                    aetherTeam = "acme"
                    aetherAccessId = "cid"
                    aetherAccessSecret = "csec"
                    aetherNoProfileRetry = true
                },
                port = 10819,
            )
        )
    }

    @Test
    fun `a classic gool emits only accepted flags`() {
        assertOnlyAcceptedFlags(
            AetherCoreManager.buildArguments(
                profile {
                    server = "198.51.100.9"
                    serverPort = "2408"
                    aetherProtocol = "gool"
                    aetherGoolClassic = true
                },
                port = 10819,
            )
        )
    }
}
