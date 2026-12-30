package com.aras.client.fmt

import com.aras.client.AppConfig
import com.aras.client.core.aether.AetherSniMode
import com.aras.client.core.aether.MasqueSniManager
import com.aras.client.dto.AetherEndpoint
import com.aras.client.dto.AetherRange
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.AetherFingerprint
import com.aras.client.enums.AetherIpVersion
import com.aras.client.enums.AetherObfuscation
import com.aras.client.enums.AetherOpener
import com.aras.client.enums.AetherPerf
import com.aras.client.enums.AetherPsiphon
import com.aras.client.enums.AetherPsiphonCdnSet
import com.aras.client.enums.AetherPsiphonMode
import com.aras.client.enums.AetherTor
import com.aras.client.enums.AetherTorBridges
import com.aras.client.enums.AetherTorRelays
import com.aras.client.enums.AetherProtocol
import com.aras.client.enums.AetherScanMode
import com.aras.client.enums.AetherTransport
import com.aras.client.enums.EConfigType
import com.aras.client.extension.idnHost
import com.aras.client.util.Utils
import java.net.URI

/**
 * Share-link format for an Aether profile.
 *
 * The wire values are the aether core's own — protocol `wg` rather than `wireguard`,
 * IP version `v6` rather than `ipv6`, obfuscation carried under `noize` — so links
 * produced by the Aether app or by PattNG import here unchanged, and links produced
 * here import there.
 *
 * The credential is the endpoint: a single `host:port` for masque and wg, and an
 * `outer`/`inner` pair for the two-hop gool and mim tunnels.
 */
object AetherFmt : FmtBase() {

    fun parse(str: String): ProfileItem? {
        val config = ProfileItem.create(EConfigType.AETHER)

        val uri = URI(Utils.fixIllegalUrl(str))
        val queryParam = if (uri.rawQuery.isNullOrEmpty()) emptyMap() else getQueryParam(uri)
        val protocol = AetherProtocol.fromString(queryParam["protocol"])

        config.remarks = Utils.decodeURIComponent(uri.fragment.orEmpty())
        config.aetherProtocol = protocol.type
        config.aetherTransport = AetherTransport.fromString(queryParam["transport"]).type
        config.aetherFingerprint = queryParam["fingerprint"]
            ?.let { AetherFingerprint.fromString(it).type }
        config.aetherScanMode = AetherScanMode.fromString(queryParam["scan"]).type
        config.aetherObfuscation = AetherObfuscation.fromString(queryParam["noize"]).type
        config.aetherIpVersion = AetherIpVersion.fromString(queryParam["ip"]).type
        config.aetherFragment = queryParam["fragment"] == "1"
        config.aetherFragmentSize =
            AetherRange.parse(queryParam["fragment_size"], AetherRange.FRAGMENT_SIZE)?.toString()
        config.aetherFragmentDelay =
            AetherRange.parse(queryParam["fragment_delay"], AetherRange.FRAGMENT_DELAY)?.toString()
        config.aetherEch = queryParam["ech"] == "1"
        config.aetherEchDns = queryParam["ech_dns"]
        config.aetherEchDomain = queryParam["ech_domain"]
        config.aetherApiAddress = queryParam["api_address"]
        config.aetherApiSni = queryParam["api_sni"]
        config.aetherApiHost = queryParam["api_host"]
        // aether 2.5 reads a single name, a comma list or "auto". The app keeps
        // "auto" as its Default (the core's own list) and a list as LIST, so an
        // imported link round-trips without an empty entry.
        val sniValue = queryParam["masque_sni"]?.takeUnless { it.equals("auto", ignoreCase = true) }
        config.aetherMasqueSni = sniValue
        config.aetherMasqueSniMode = queryParam["masque_sni_mode"]
            ?.let { AetherSniMode.fromString(it).type }
            ?: sniValue?.takeIf { it.contains(',') }?.let { AetherSniMode.LIST.type }
            ?: sniValue?.takeIf { it.isNotBlank() }?.let { AetherSniMode.MANUAL.type }
            ?: AetherSniMode.DEFAULT.type
        config.aetherDns = queryParam["dns"]
        config.aetherExitLoc = queryParam["exit_loc"]
        config.aetherListenPort = listenPortOf(queryParam["listen"])?.let(::storedListenPort)
        config.aetherPsiphon =
            AetherPsiphon.fromString(queryParam["psiphon"]).type.takeUnless { it == AetherPsiphon.OFF.type }
        config.aetherPsiphonMode = queryParam["psiphon_mode"]?.let { AetherPsiphonMode.fromString(it).type }
        config.aetherPsiphonCdnIps = queryParam["cdn_ips"]
        config.aetherPsiphonCdnSni = queryParam["cdn_sni"]
        config.aetherPsiphonCdnSets = queryParam["cdn_sets"]
        config.aetherPsiphonRegion = queryParam["region"]
        // Stored only when it says no; yes is the default and needs no word.
        config.aetherPsiphonBundledList = if (queryParam["psiphon_bundled"] == "0") false else null
        config.aetherTor =
            AetherTor.fromString(queryParam["tor"]).type.takeUnless { it == AetherTor.OFF.type }
        config.aetherTorBridges = queryParam["tor_bridges"]?.let { AetherTorBridges.fromString(it).type }
        config.aetherTorBridgeLines = queryParam["bridges"]?.split(';')?.joinToString("\n")
        config.aetherTorRelays = queryParam["tor_relays"]?.let { AetherTorRelays.fromString(it).type }
        config.dialMode = queryParam["dialMode"]

        // Zero Trust: the team and the way in. A link carries the credentials a phone
        // can carry; a one-time code sign-in still asks for the code on first run.
        config.aetherTeam = queryParam["team"]
        config.aetherAccessEmail = queryParam["access_email"]
        config.aetherAccessId = queryParam["access_id"]
        config.aetherAccessSecret = queryParam["access_secret"]
        config.aetherAccessToken = queryParam["access_token"]
        config.aetherGateway = if (queryParam["gateway"] == "1") true else null
        // Core-level routing, the upstream proxy and the timers and validation the
        // core offers; each blank leaves the core's own default.
        config.aetherRouteBlock = queryParam["route_block"]
        config.aetherRouteDirect = queryParam["route_direct"]
        config.aetherUpstream = queryParam["upstream"]
        config.aetherKeepalive = queryParam["keepalive"]
        config.aetherStartupSecs = queryParam["startup_secs"]
        config.aetherValidateSecs = queryParam["validate_secs"]
        config.aetherReconnectSecs = queryParam["reconnect_secs"]
        config.aetherMark = queryParam["mark"]
        config.aetherPerf = AetherPerf.stored(queryParam["perf"])
        config.aetherQuicV2 = if (queryParam["quic_v2"] == "0") false else null
        config.aetherOpener = AetherOpener.stored(queryParam["opener"])
        config.aetherHandshakeVia = queryParam["handshake_via"]
        config.aetherNat64 = queryParam["nat64"]?.takeUnless { it.equals("auto", ignoreCase = true) }
        config.aetherInsecure = if (queryParam["insecure"] == "1") true else null
        config.aetherGoolClassic = if (queryParam["gool_classic"] == "1") true else null
        config.aetherNoDataCheck = if (queryParam["no_data_check"] == "1") true else null
        config.aetherNoProfileRetry = if (queryParam["no_profile_retry"] == "1") true else null
        config.aetherTlsVerify = if (queryParam["tls_verify"] == "1") true else null

        if (protocol.twoHops) {
            val outer = AetherEndpoint.parse(queryParam["outer"])
            val inner = AetherEndpoint.parse(queryParam["inner"])?.takeUnless { it.host == outer?.host }
            config.aetherWiwOuter = outer?.toString()
            config.aetherWiwInner = inner?.toString()
            // The outer gateway also fills the single fields the editor shows and
            // saves; a gool or mim profile without an address cannot be saved there.
            config.server = outer?.host
            config.serverPort = outer?.port?.toString()
        } else {
            val endpoint = AetherEndpoint.of(uri.idnHost, uri.port.takeIf { it > 0 }?.toString())
            config.server = endpoint?.host
            config.serverPort = endpoint?.port?.toString()
        }

        // A link that names nothing is named for the path its traffic takes, which
        // is only known once every setting above is in place.
        if (config.remarks.isBlank()) config.remarks = defaultRemarks(config)

        return config
    }

    fun toUri(config: ProfileItem): String {
        val protocol = AetherProtocol.fromString(config.aetherProtocol)
        val masqueCarrier = protocol.usesMasqueCarrier(config.aetherGoolClassic)
        val query = linkedMapOf(
            "protocol" to protocol.type,
            "scan" to AetherScanMode.fromString(config.aetherScanMode).type,
        )
        // Automatic obfuscation is the core's own choice; a link says nothing about it.
        AetherObfuscation.fromString(config.aetherObfuscation)
            .takeUnless { it == AetherObfuscation.AUTO }?.let { query["noize"] = it.type }
        query["ip"] = AetherIpVersion.fromString(config.aetherIpVersion).type
        config.aetherDns?.takeIf { it.isNotBlank() }?.let { query["dns"] = it }
        config.aetherExitLoc?.takeIf { it.isNotBlank() }?.let { query["exit_loc"] = it }
        if (masqueCarrier) {
            query["transport"] = AetherTransport.fromString(config.aetherTransport).type
            // The default (Chrome) needs no word, as PattNG writes it.
            AetherFingerprint.fromString(config.aetherFingerprint)
                .takeUnless { it == AetherFingerprint.CHROME }
                ?.let { query["fingerprint"] = it.type }
            if (config.aetherFragment == true) {
                query["fragment"] = "1"
                AetherRange.parse(config.aetherFragmentSize, AetherRange.FRAGMENT_SIZE)
                    ?.let { query["fragment_size"] = it.toString() }
                AetherRange.parse(config.aetherFragmentDelay, AetherRange.FRAGMENT_DELAY)
                    ?.let { query["fragment_delay"] = it.toString() }
            }
            // aether 2.5: the flow opener and the handshake route. AUTO is the
            // core's own choice and needs no word.
            AetherOpener.stored(config.aetherOpener)?.let { query["opener"] = it }
            config.aetherHandshakeVia?.takeIf { it.isNotBlank() }
                ?.let { query["handshake_via"] = it }
            if (config.aetherEch == true) {
                query["ech"] = "1"
                config.aetherEchDns?.takeIf { it.isNotBlank() }?.let { query["ech_dns"] = it }
                config.aetherEchDomain?.takeIf { it.isNotBlank() }
                    ?.let { query["ech_domain"] = it }
            }
            val sniMode = MasqueSniManager.modeOf(config)
            if (sniMode != AetherSniMode.DEFAULT) {
                query["masque_sni_mode"] = sniMode.type
                MasqueSniManager.activeSni(config)?.let { query["masque_sni"] = it }
            }
        }
        // aether 2.5: how gool reaches its WireGuard hop.
        if (protocol == AetherProtocol.GOOL) {
            config.aetherNat64?.takeIf { it.isNotBlank() && !it.equals("auto", ignoreCase = true) }
                ?.let { query["nat64"] = it }
        }
        // The calls that register and renew the key go to the WARP API on every carrier.
        config.aetherApiAddress?.takeIf { it.isNotBlank() }
            ?.let { query["api_address"] = it }
        config.aetherApiSni?.takeIf { it.isNotBlank() }
            ?.let { query["api_sni"] = it }
        config.aetherApiHost?.takeIf { it.isNotBlank() }
            ?.let { query["api_host"] = it }
        if (protocol.twoHops) {
            AetherEndpoint.parse(config.aetherWiwOuter)?.let { query["outer"] = it.toString() }
            AetherEndpoint.parse(config.aetherWiwInner)?.let { query["inner"] = it.toString() }
        }
        listenPortOf(config.aetherListenPort)?.let(::storedListenPort)?.let { query["listen"] = it }
        val psiphon = AetherPsiphon.fromString(config.aetherPsiphon)
        if (psiphon != AetherPsiphon.OFF) {
            query["psiphon"] = psiphon.type
            query["psiphon_mode"] = AetherPsiphonMode.fromString(config.aetherPsiphonMode).type
            config.aetherPsiphonCdnIps?.takeIf { it.isNotBlank() }?.let { query["cdn_ips"] = it }
            config.aetherPsiphonCdnSni?.takeIf { it.isNotBlank() }?.let { query["cdn_sni"] = it }
            config.aetherPsiphonCdnSets?.takeIf { it.isNotBlank() }?.let { query["cdn_sets"] = it }
            config.aetherPsiphonRegion?.takeIf { it.isNotBlank() }?.let { query["region"] = it }
            if (config.aetherPsiphonBundledList == false) query["psiphon_bundled"] = "0"
        }
        val tor = AetherTor.fromString(config.aetherTor)
        if (tor != AetherTor.OFF) {
            query["tor"] = tor.type
            query["tor_bridges"] = AetherTorBridges.fromString(config.aetherTorBridges).type
            query["tor_relays"] = AetherTorRelays.fromString(config.aetherTorRelays).type
            // A bridge line never holds a semicolon: the core separates them with one.
            bridgeLines(config.aetherTorBridgeLines).takeIf { it.isNotEmpty() }
                ?.let { query["bridges"] = it.joinToString(";") }
        }

        // Zero Trust, then the core-level settings beside the app's own routing.
        config.aetherTeam?.takeIf { it.isNotBlank() }?.let { query["team"] = it }
        config.aetherAccessEmail?.takeIf { it.isNotBlank() }?.let { query["access_email"] = it }
        config.aetherAccessId?.takeIf { it.isNotBlank() }?.let { query["access_id"] = it }
        config.aetherAccessSecret?.takeIf { it.isNotBlank() }?.let { query["access_secret"] = it }
        config.aetherAccessToken?.takeIf { it.isNotBlank() }?.let { query["access_token"] = it }
        if (config.aetherGateway == true) query["gateway"] = "1"
        config.aetherRouteBlock?.takeIf { it.isNotBlank() }?.let { query["route_block"] = it }
        config.aetherRouteDirect?.takeIf { it.isNotBlank() }?.let { query["route_direct"] = it }
        config.aetherUpstream?.takeIf { it.isNotBlank() }?.let { query["upstream"] = it }
        config.aetherKeepalive?.takeIf { it.isNotBlank() }?.let { query["keepalive"] = it }
        config.dialMode?.takeIf { it.isNotBlank() }?.let { query["dialMode"] = it }
        config.aetherStartupSecs?.takeIf { it.isNotBlank() }?.let { query["startup_secs"] = it }
        config.aetherValidateSecs?.takeIf { it.isNotBlank() }?.let { query["validate_secs"] = it }
        config.aetherReconnectSecs?.takeIf { it.isNotBlank() }?.let { query["reconnect_secs"] = it }
        config.aetherMark?.takeIf { it.isNotBlank() }?.let { query["mark"] = it }
        AetherPerf.stored(config.aetherPerf)?.let { query["perf"] = it }
        // Both default to on; only saying no is written, as a profile stores it.
        if (config.aetherQuicV2 == false) query["quic_v2"] = "0"
        if (config.aetherGoolClassic == true) query["gool_classic"] = "1"
        if (config.aetherNoDataCheck == true) query["no_data_check"] = "1"
        if (config.aetherNoProfileRetry == true) query["no_profile_retry"] = "1"
        if (config.aetherTlsVerify == true) query["tls_verify"] = "1"
        if (config.aetherInsecure == true) query["insecure"] = "1"

        val endpoint = AetherEndpoint.of(config.server, config.serverPort).takeUnless { protocol.twoHops }
        val queryText = query.entries.joinToString("&") { "${it.key}=${Utils.encodeURIComponent(it.value)}" }
        // No scheme here: AngConfigManager.shareConfig prepends the config type's own
        // scheme, and adding it here too is what produced aether://aether:// on export.
        // A profile with no remarks gets one, since an empty fragment is not a name
        // anyone can pick out of a list.
        val remarks = config.remarks.takeIf { it.isNotBlank() } ?: defaultRemarks(config)
        return "${endpoint ?: ""}?$queryText#${Utils.encodeURIComponent(remarks)}"
    }


    /** Why a profile cannot be used as it stands. */
    enum class Problem {
        INVALID_PEER,
        INVALID_HOP,
        SHARED_HOP,
        INVALID_DNS,
        INVALID_EXIT_LOC,
        INVALID_LISTEN_PORT,
        INVALID_REGION,
        INVALID_HANDSHAKE_VIA,
        INVALID_NAT64,
        INVALID_SNI,
        PSIPHON_NEEDS_MASQUE,
        TOR_NEEDS_MASQUE,
        TOR_PSIPHON_CONFLICT,
        TOR_BRIDGES_MISSING,
    }

    /**
     * Brings a profile into the shape the core accepts, or says why it cannot be.
     *
     * The two pairings the core refuses are the point of this: Psiphon and Tor carry
     * TCP alone while WARP's WireGuard endpoints answer on UDP, so either one in
     * *reverse* needs MASQUE; and the two of them go together only nested, one inside
     * the tunnel and the other around it.
     */
    fun normalize(config: ProfileItem): Problem? =
        normalizeGateway(config)
            ?: normalizeCarrierOnly(config)
            ?: normalizeListenPort(config)
            ?: normalizeDns(config)
            ?: normalizeExitLoc(config)
            ?: normalizePsiphon(config)
            ?: normalizeTor(config)
            ?: normalizeMasqueSni(config)
            ?: normalizeOpener(config)
            ?: normalizeHandshakeVia(config)
            ?: normalizeNat64(config)

    /**
     * The gateway, when one is named, has to be an address the core can dial: it is
     * passed to the core only when it parses as an IPv4/IPv6 pair, and a value that
     * does not would otherwise be dropped and turn the profile into a scan. The same
     * goes for a two-hop tunnel's outer and inner gateways: both or neither (neither
     * scans), each an IP with a port, and never the same host on both ends.
     */
    private fun normalizeGateway(config: ProfileItem): Problem? {
        val address = config.server.orEmpty().trim()
        if (address.isNotEmpty() && AetherEndpoint.of(address, config.serverPort) == null) {
            return Problem.INVALID_PEER
        }
        if (AetherProtocol.fromString(config.aetherProtocol).twoHops) {
            val outer = config.aetherWiwOuter.orEmpty().trim()
            val inner = config.aetherWiwInner.orEmpty().trim()
            if (outer.isEmpty() != inner.isEmpty()) return Problem.INVALID_HOP
            if (outer.isNotEmpty()) {
                val outerHop = AetherEndpoint.parse(outer)
                val innerHop = AetherEndpoint.parse(inner)
                if (outerHop == null || innerHop == null) return Problem.INVALID_HOP
                if (outerHop == innerHop) return Problem.SHARED_HOP
            }
        }
        return null
    }

    /**
     * A Psiphon or Tor profile is the carrier alone: the core starts no tunnel, so the
     * profile keeps its own carrier in only mode and carries nothing of the other.
     */
    private fun normalizeCarrierOnly(config: ProfileItem): Problem? {
        when (config.configType) {
            EConfigType.PSIPHON -> {
                config.aetherPsiphon = AetherPsiphon.ONLY.type
                config.aetherTor = null
                config.aetherTorBridges = null
                config.aetherTorBridgeLines = null
                config.aetherTorRelays = null
            }
            EConfigType.TOR -> {
                config.aetherTor = AetherTor.ONLY.type
                config.aetherPsiphon = null
                config.aetherPsiphonMode = null
                config.aetherPsiphonCdnIps = null
                config.aetherPsiphonCdnSni = null
                config.aetherPsiphonCdnSets = null
                config.aetherPsiphonRegion = null
                config.aetherPsiphonBundledList = null
            }
            else -> Unit
        }
        return null
    }

    /** The listen port, when the profile names one, has to name a port. */
    private fun normalizeListenPort(config: ProfileItem): Problem? {
        val text = config.aetherListenPort?.trim().orEmpty()
        if (text.isEmpty()) {
            config.aetherListenPort = null
            return null
        }
        if (listenPortOf(text) == null) return Problem.INVALID_LISTEN_PORT
        config.aetherListenPort = text
        return null
    }

    /** The resolvers, each an address with or without a port; written back comma-separated. */
    private fun normalizeDns(config: ProfileItem): Problem? {
        val resolvers = config.aetherDns.orEmpty().split(Regex("[,\\s]+")).filter { it.isNotEmpty() }
        if (resolvers.any { AetherEndpoint.parse(it) == null && AetherEndpoint.of(it, "53") == null }) {
            return Problem.INVALID_DNS
        }
        config.aetherDns = resolvers.joinToString(",").ifEmpty { null }
        return null
    }

    private val exitRule = Regex("!?[A-Z]{2}(,[A-Z]{2})*")

    /** The Psiphon region as the core takes it: an ISO country code, or a comma-separated list of them. */
    private val regionRule = Regex("[A-Z]{2}(,[A-Z]{2})*")

    /** The exit rule as the core reads it: country codes to allow, or a leading ! to refuse. */
    private fun normalizeExitLoc(config: ProfileItem): Problem? {
        val rule = config.aetherExitLoc.orEmpty().filterNot { it.isWhitespace() }.uppercase()
        if (rule.isEmpty()) {
            config.aetherExitLoc = null
            return null
        }
        if (!exitRule.matches(rule)) return Problem.INVALID_EXIT_LOC
        config.aetherExitLoc = rule
        return null
    }

    private fun normalizePsiphon(config: ProfileItem): Problem? {
        val psiphon = AetherPsiphon.fromString(config.aetherPsiphon)
        if (psiphon == AetherPsiphon.OFF) {
            config.aetherPsiphon = null
            config.aetherPsiphonMode = null
            config.aetherPsiphonCdnIps = null
            config.aetherPsiphonCdnSni = null
            config.aetherPsiphonCdnSets = null
            config.aetherPsiphonRegion = null
            config.aetherPsiphonBundledList = null
            return null
        }
        // Psiphon carries TCP alone and WARP's WireGuard endpoints answer on UDP.
        if (psiphon == AetherPsiphon.REVERSE && !AetherProtocol.fromString(config.aetherProtocol).overMasque) {
            return Problem.PSIPHON_NEEDS_MASQUE
        }
        config.aetherPsiphon = psiphon.type
        config.aetherPsiphonMode = AetherPsiphonMode.fromString(config.aetherPsiphonMode).type
        config.aetherPsiphonCdnIps = commaList(config.aetherPsiphonCdnIps)
        config.aetherPsiphonCdnSni = commaList(config.aetherPsiphonCdnSni)
        config.aetherPsiphonCdnSets =
            AetherPsiphonCdnSet.join(AetherPsiphonCdnSet.parse(config.aetherPsiphonCdnSets))
        val region = config.aetherPsiphonRegion?.trim()?.uppercase()?.ifEmpty { null }
        if (region != null && !regionRule.matches(region)) return Problem.INVALID_REGION
        config.aetherPsiphonRegion = region
        // Stored only when it says no; yes is the default and needs no word.
        config.aetherPsiphonBundledList = config.aetherPsiphonBundledList?.takeUnless { it }
        return null
    }

    private fun normalizeTor(config: ProfileItem): Problem? {
        val tor = AetherTor.fromString(config.aetherTor)
        if (tor == AetherTor.OFF) {
            config.aetherTor = null
            config.aetherTorBridges = null
            config.aetherTorBridgeLines = null
            config.aetherTorRelays = null
            return null
        }
        if (tor == AetherTor.REVERSE && !AetherProtocol.fromString(config.aetherProtocol).overMasque) {
            return Problem.TOR_NEEDS_MASQUE
        }
        // Tor and Psiphon go together only nested, one inside the tunnel and the other
        // around it: two around it the core refuses, two inside it or one alone leaves
        // the app nothing to dial the other on.
        val psiphon = AetherPsiphon.fromString(config.aetherPsiphon)
        val nested = psiphon == AetherPsiphon.OFF ||
            (tor == AetherTor.CHAIN && psiphon == AetherPsiphon.REVERSE) ||
            (tor == AetherTor.REVERSE && psiphon == AetherPsiphon.CHAIN)
        if (!nested) return Problem.TOR_PSIPHON_CONFLICT
        val bridges = AetherTorBridges.fromString(config.aetherTorBridges)
        val lines = bridgeLines(config.aetherTorBridgeLines)
        if (bridges == AetherTorBridges.OWN && lines.isEmpty()) return Problem.TOR_BRIDGES_MISSING
        config.aetherTor = tor.type
        config.aetherTorBridges = bridges.type
        config.aetherTorBridgeLines =
            lines.takeIf { bridges == AetherTorBridges.OWN }?.joinToString("\n")
        config.aetherTorRelays = AetherTorRelays.fromString(config.aetherTorRelays).type
        return null
    }

    /**
     * The MASQUE server name, as aether 2.5 takes it: one name, a comma list, or the
     * core's own list when the profile sends none. The app's AUTO mode stores the one
     * name its own sweep proved; LIST sends the list the user wrote.
     */
    private fun normalizeMasqueSni(config: ProfileItem): Problem? {
        if (!AetherProtocol.fromString(config.aetherProtocol).usesMasqueCarrier(config.aetherGoolClassic)) {
            config.aetherMasqueSni = null
            config.aetherMasqueSniMode = null
            return null
        }
        val mode = MasqueSniManager.modeOf(config)
        config.aetherMasqueSniMode = mode.type
        when (mode) {
            AetherSniMode.DEFAULT -> {
                config.aetherMasqueSni = null
                return null
            }

            AetherSniMode.LIST -> {
                val list = MasqueSniManager.normalizeList(config.aetherMasqueSni)
                    ?: return Problem.INVALID_SNI
                config.aetherMasqueSni = list
            }

            else -> {
                val text = config.aetherMasqueSni?.trim().orEmpty()
                if (text.isEmpty()) {
                    config.aetherMasqueSni = null
                    return null
                }
                val name = MasqueSniManager.normalize(text) ?: return Problem.INVALID_SNI
                config.aetherMasqueSni = name
            }
        }
        return null
    }

    /** The HTTP/3 flow opener; only a MASQUE carrier has one, and AUTO is stored as nothing. */
    private fun normalizeOpener(config: ProfileItem): Problem? {
        val protocol = AetherProtocol.fromString(config.aetherProtocol)
        config.aetherOpener =
            if (protocol.usesMasqueCarrier(config.aetherGoolClassic)) AetherOpener.stored(config.aetherOpener) else null
        return null
    }

    private val handshakeRegion = Regex("[A-Za-z]{2}")

    /**
     * The helper the HTTP/3 handshake goes through: a two-letter region, where
     * aether starts psiphon, or a socks5:// or http:// proxy URL. It needs HTTP/3,
     * as the core refuses --h2 beside it; aether 2.5.2 hands over on IPv6 too.
     */
    private fun normalizeHandshakeVia(config: ProfileItem): Problem? {
        val protocol = AetherProtocol.fromString(config.aetherProtocol)
        val text = config.aetherHandshakeVia?.trim().orEmpty()
        if (text.isEmpty() || !protocol.usesMasqueCarrier(config.aetherGoolClassic)) {
            config.aetherHandshakeVia = null
            return null
        }
        if (AetherTransport.fromString(config.aetherTransport) == AetherTransport.HTTP2) {
            return Problem.INVALID_HANDSHAKE_VIA
        }
        val region = text.uppercase()
        val proxy = text.startsWith("socks5://", ignoreCase = true) ||
            text.startsWith("http://", ignoreCase = true)
        if (!proxy && !handshakeRegion.matches(text)) return Problem.INVALID_HANDSHAKE_VIA
        // The core refuses a proxy helper beside an upstream proxy, since both name
        // the way out. A region does not conflict.
        if (proxy && !config.aetherUpstream.isNullOrBlank()) {
            return Problem.INVALID_HANDSHAKE_VIA
        }
        config.aetherHandshakeVia = if (proxy) text else region
        return null
    }

    /** The NAT64 countries the bundled core knows (/96 prefixes are free form). */
    private val nat64Countries = setOf("NL", "GB", "FI", "US")

    /** An IPv6 prefix, optionally with brackets and the /96 the core requires. */
    private val nat64Prefix = Regex("\\[?[0-9A-Fa-f:]{2,39}]?(/96)?")

    /**
     * How gool reaches its WireGuard hop (aether 2.5): auto, off, a list of
     * two-letter countries, /96 prefixes of one's own, or both. Only the new gool
     * uses it; the classic one nests WireGuard in WireGuard.
     */
    private fun normalizeNat64(config: ProfileItem): Problem? {
        val protocol = AetherProtocol.fromString(config.aetherProtocol)
        val text = config.aetherNat64?.trim().orEmpty()
        if (text.isEmpty() || protocol != AetherProtocol.GOOL || config.aetherGoolClassic == true) {
            config.aetherNat64 = null
            return null
        }
        if (text.equals("auto", ignoreCase = true)) {
            config.aetherNat64 = null
            return null
        }
        if (text.equals("off", ignoreCase = true)) {
            config.aetherNat64 = "off"
            return null
        }
        val parts = text.split(Regex("[,\\s]+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) {
            config.aetherNat64 = null
            return null
        }
        val canonical = parts.map { part ->
            val upper = part.uppercase()
            when {
                upper.length == 2 && upper.all { it in 'A'..'Z' } ->
                    if (upper in nat64Countries) upper else return Problem.INVALID_NAT64
                nat64Prefix.matches(part) && part.contains(':') ->
                    upper.replace("[", "").replace("]", "").let {
                        if (it.endsWith("/96")) it else "$it/96"
                    }
                else -> return Problem.INVALID_NAT64
            }
        }.distinct()
        config.aetherNat64 = canonical.joinToString(",")
        return null
    }

    /**
     * The bridge lines in [text], one per line the way torrc writes them, read as the
     * core reads a bridge file: blank lines and comments dropped, a leading Bridge
     * keyword taken off.
     */
    fun bridgeLines(text: String?): List<String> =
        text.orEmpty().lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { it.removePrefix("Bridge ").removePrefix("bridge ").trim() }
            .filter { it.isNotEmpty() }

    /** A list as the core reads it, comma or space separated, written back with commas alone. */
    private fun commaList(text: String?): String? =
        text?.split(Regex("[,\\s]+"))?.filter { it.isNotEmpty() }?.joinToString(",")?.ifEmpty { null }

    /**
     * The name a profile is given when it has none of its own: the path its traffic
     * takes, hop by hop, in the order it takes them. Two settings that differ are
     * named differently, which is what a made-up word never did.
     */
    fun defaultRemarks(config: ProfileItem): String {
        val protocol = AetherProtocol.fromString(config.aetherProtocol)
        val psiphon = AetherPsiphon.fromString(config.aetherPsiphon)
        val tor = AetherTor.fromString(config.aetherTor)
        val hops = buildList {
            add("Aether")
            if (tor == AetherTor.REVERSE) add("tor")
            if (psiphon == AetherPsiphon.REVERSE) add("psiphon")
            if (psiphon == AetherPsiphon.ONLY) add("psiphon")
            if (tor == AetherTor.ONLY) add("tor")
            if (psiphon != AetherPsiphon.ONLY && tor != AetherTor.ONLY) add(protocol.shortName)
            if (psiphon == AetherPsiphon.CHAIN) add("psiphon")
            if (tor == AetherTor.CHAIN) add("tor")
        }
        return hops.joinToString(" > ")
    }

    /** The loopback port [text] names for the core to listen on, null when it names none. */
    fun listenPortOf(text: String?): Int? = text?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }

    /**
     * The listen port as a profile stores it: nothing for the default, so a profile saved
     * before the port could be chosen and one saved with the default stay the same profile.
     */
    fun storedListenPort(port: Int): String? =
        port.toString().takeUnless { it == AppConfig.PORT_AETHER_SOCKS }
}
