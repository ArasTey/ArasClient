package com.aras.client.ui.server

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.aras.client.AppConfig.DEFAULT_PORT
import com.aras.client.AppConfig.REALITY
import com.aras.client.AppConfig.WIREGUARD_LOCAL_ADDRESS_V4
import com.aras.client.AppConfig.WIREGUARD_LOCAL_MTU
import com.aras.client.dto.AetherEndpoint
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.core.aether.AetherSniMode
import com.aras.client.core.aether.MasqueSniManager
import com.aras.client.enums.AetherAccessMethod
import com.aras.client.enums.AetherProtocol
import com.aras.client.enums.AetherIpVersion
import com.aras.client.enums.AetherOpener
import com.aras.client.enums.AetherPerf
import com.aras.client.enums.AetherPsiphon
import com.aras.client.enums.AetherPsiphonCdnSet
import com.aras.client.enums.AetherTor
import com.aras.client.enums.EConfigType
import com.aras.client.enums.NetworkType
import com.aras.client.extension.nullIfBlank
import com.aras.client.util.JsonUtil

class ServerUiState(
    configType: EConfigType,
    remarks: String = "",
    address: String = "",
    port: String = DEFAULT_PORT.toString(),
    password: String = "",
    method: String = "",
    flow: String = "",
    encryption: String = "",
    username: String = "",
    secretKey: String = "",
    publicKey: String = "",
    preSharedKey: String = "",
    reserved: String = "0,0,0",
    localAddress: String = WIREGUARD_LOCAL_ADDRESS_V4,
    mtu: String = WIREGUARD_LOCAL_MTU,
    keepAlive: String = "",
    junkPacketCount: String = "",
    junkPacketMinSize: String = "",
    junkPacketMaxSize: String = "",
    initPacketJunkSize: String = "",
    responsePacketJunkSize: String = "",
    initPacketJunkHeader: String = "",
    responsePacketJunkHeader: String = "",
    cookiePacketJunkHeader: String = "",
    transportPacketJunkHeader: String = "",
    mimicPackets: String = "",
    obfs: String = "",
    obfsPassword: String = "",
    minPacketSize: String = "",
    maxPacketSize: String = "",
    portHopping: String = "",
    portHoppingInterval: String = "",
    bandwidthDown: String = "",
    bandwidthUp: String = "",
    network: String = NetworkType.TCP.type,
    headerType: String = "none",
    mode: String = "",
    xhttpMode: String = "",
    serviceName: String = "",
    authority: String = "",
    host: String = "",
    path: String = "",
    xhttpExtra: String = "",
    xdriveService: String = "",
    xdriveRemoteFolder: String = "",
    xdriveSecrets: String = "",
    xdriveExtra: String = "",
    aetherProtocol: String = "wg",
    aetherTransport: String = "h2",
    aetherFingerprint: String = "",
    aetherScanMode: String = "balanced",
    aetherObfuscation: String = "auto",
    aetherIpVersion: String = AetherIpVersion.DUAL.type,
    aetherWiwOuter: String = "",
    aetherWiwInner: String = "",
    aetherFragment: Boolean = false,
    aetherFragmentSize: String = "",
    aetherFragmentDelay: String = "",
    aetherEch: Boolean = false,
    aetherExitNode: String = "",
    aetherEchDns: String = "",
    aetherEchDomain: String = "",
    aetherApiAddress: String = "",
    aetherApiSni: String = "",
    aetherApiHost: String = "",
    aetherMasqueSni: String = "",
    aetherMasqueSniMode: String = AetherSniMode.DEFAULT.type,
    aetherDns: String = "",
    aetherExitLoc: String = "",
    aetherListenPort: String = "",
    aetherCommand: String = "",
    mieruListenPort: String = "",
    ikev2LocalId: String = "",
    ikev2RemoteId: String = "",
    ikev2CaCert: String = "",
    aetherPsiphon: String = "off",
    aetherPsiphonMode: String = "auto",
    aetherPsiphonCdnIps: String = "",
    aetherPsiphonCdnSni: String = "",
    aetherPsiphonCdnSets: String = "",
    aetherPsiphonRegion: String = "",
    aetherPsiphonBundledList: Boolean = true,
    aetherTor: String = "off",
    aetherTorBridges: String = "auto",
    aetherTorBridgeLines: String = "",
    aetherTorRelays: String = "auto",
    // Zero Trust: a team and the way in. The token fields are the three sign-in
    // methods the core takes, only one of them used at a time.
    aetherTeam: String = "",
    aetherAccessMethod: String = AetherAccessMethod.NONE.type,
    aetherAccessEmail: String = "",
    aetherAccessId: String = "",
    aetherAccessSecret: String = "",
    aetherAccessToken: String = "",
    aetherGateway: Boolean = false,
    // Core-level settings that sit beside the app's own routing.
    aetherQuicV2: Boolean = true,
    // aether 2.5: the HTTP/3 opener, the handshake helper abroad, gool's NAT64
    // and the switch that skips the system-root checks.
    aetherOpener: String = AetherOpener.AUTO.type,
    aetherHandshakeVia: String = "",
    aetherNat64: String = "",
    aetherInsecure: Boolean = false,
    aetherGoolClassic: Boolean = false,
    aetherRouteBlock: String = "",
    aetherRouteDirect: String = "",
    aetherUpstream: String = "",
    aetherKeepalive: String = "",
    aetherStartupSecs: String = "",
    aetherValidateSecs: String = "",
    aetherReconnectSecs: String = "",
    aetherNoDataCheck: Boolean = false,
    aetherNoProfileRetry: Boolean = false,
    aetherTlsVerify: Boolean = false,
    aetherPerf: String = "",
    aetherMark: String = "",
    finalMask: String = "",
    dialMode: String = "",
    seed: String = "",
    kcpMtu: String = "",
    kcpTti: String = "",
    browserDialerMode: String = "",
    streamSecurity: String = "",
    sni: String = "",
    allowInsecure: Boolean = false,
    fingerPrint: String = "",
    alpn: String = "",
    cipherSuites: String = "",
    publicKeyReality: String = "",
    shortId: String = "",
    spiderX: String = "",
    mldsa65Verify: String = "",
    echConfigList: String = "",
    echOutbound: String = "",
    verifyPeerCertByName: String = "",
    pinnedCA256: String = "",
    isFetchingCert: Boolean = false
) {
    var configType by mutableStateOf(configType)
    var remarks by mutableStateOf(remarks)
    var address by mutableStateOf(address)
    var port by mutableStateOf(port)
    var password by mutableStateOf(password)
    var method by mutableStateOf(method)
    var flow by mutableStateOf(flow)
    var encryption by mutableStateOf(encryption)
    var username by mutableStateOf(username)
    var secretKey by mutableStateOf(secretKey)
    var publicKey by mutableStateOf(publicKey)
    var preSharedKey by mutableStateOf(preSharedKey)
    var reserved by mutableStateOf(reserved)
    var localAddress by mutableStateOf(localAddress)
    var mtu by mutableStateOf(mtu)
    var keepAlive by mutableStateOf(keepAlive)
    var junkPacketCount by mutableStateOf(junkPacketCount)
    var junkPacketMinSize by mutableStateOf(junkPacketMinSize)
    var junkPacketMaxSize by mutableStateOf(junkPacketMaxSize)
    var initPacketJunkSize by mutableStateOf(initPacketJunkSize)
    var responsePacketJunkSize by mutableStateOf(responsePacketJunkSize)
    var initPacketJunkHeader by mutableStateOf(initPacketJunkHeader)
    var responsePacketJunkHeader by mutableStateOf(responsePacketJunkHeader)
    var cookiePacketJunkHeader by mutableStateOf(cookiePacketJunkHeader)
    var transportPacketJunkHeader by mutableStateOf(transportPacketJunkHeader)
    var mimicPackets by mutableStateOf(mimicPackets)
    var obfs by mutableStateOf(obfs)
    var obfsPassword by mutableStateOf(obfsPassword)
    var minPacketSize by mutableStateOf(minPacketSize)
    var maxPacketSize by mutableStateOf(maxPacketSize)
    var portHopping by mutableStateOf(portHopping)
    var portHoppingInterval by mutableStateOf(portHoppingInterval)
    var bandwidthDown by mutableStateOf(bandwidthDown)
    var bandwidthUp by mutableStateOf(bandwidthUp)
    var network by mutableStateOf(network)
    var headerType by mutableStateOf(headerType)
    var mode by mutableStateOf(mode)
    var xhttpMode by mutableStateOf(xhttpMode)
    var serviceName by mutableStateOf(serviceName)
    var authority by mutableStateOf(authority)
    var host by mutableStateOf(host)
    var path by mutableStateOf(path)
    var xhttpExtra by mutableStateOf(xhttpExtra)
    var xdriveService by mutableStateOf(xdriveService)
    var xdriveRemoteFolder by mutableStateOf(xdriveRemoteFolder)
    var xdriveSecrets by mutableStateOf(xdriveSecrets)
    var xdriveExtra by mutableStateOf(xdriveExtra)
    var aetherProtocol by mutableStateOf(aetherProtocol)
    var aetherTransport by mutableStateOf(aetherTransport)
    var aetherFingerprint by mutableStateOf(aetherFingerprint)
    var aetherScanMode by mutableStateOf(aetherScanMode)
    var aetherObfuscation by mutableStateOf(aetherObfuscation)
    var aetherIpVersion by mutableStateOf(aetherIpVersion)
    var aetherWiwOuter by mutableStateOf(aetherWiwOuter)
    var aetherWiwInner by mutableStateOf(aetherWiwInner)
    var aetherFragment by mutableStateOf(aetherFragment)
    var aetherFragmentSize by mutableStateOf(aetherFragmentSize)
    var aetherFragmentDelay by mutableStateOf(aetherFragmentDelay)
    var aetherEch by mutableStateOf(aetherEch)
    var aetherExitNode by mutableStateOf(aetherExitNode)
    var aetherEchDns by mutableStateOf(aetherEchDns)
    var aetherEchDomain by mutableStateOf(aetherEchDomain)
    var aetherApiAddress by mutableStateOf(aetherApiAddress)
    var aetherApiSni by mutableStateOf(aetherApiSni)
    var aetherApiHost by mutableStateOf(aetherApiHost)
    var aetherMasqueSni by mutableStateOf(aetherMasqueSni)
    var aetherMasqueSniMode by mutableStateOf(aetherMasqueSniMode)
    var aetherDns by mutableStateOf(aetherDns)
    var aetherExitLoc by mutableStateOf(aetherExitLoc)
    var aetherListenPort by mutableStateOf(aetherListenPort)
    var aetherCommand by mutableStateOf(aetherCommand)
    var mieruListenPort by mutableStateOf(mieruListenPort)
    var ikev2LocalId by mutableStateOf(ikev2LocalId)
    var ikev2RemoteId by mutableStateOf(ikev2RemoteId)
    var ikev2CaCert by mutableStateOf(ikev2CaCert)
    var aetherPsiphon by mutableStateOf(aetherPsiphon)
    var aetherPsiphonMode by mutableStateOf(aetherPsiphonMode)
    var aetherPsiphonCdnIps by mutableStateOf(aetherPsiphonCdnIps)
    var aetherPsiphonCdnSni by mutableStateOf(aetherPsiphonCdnSni)
    var aetherPsiphonCdnSets by mutableStateOf(aetherPsiphonCdnSets)

    /** The CDN edge lists the Psiphon fronting scan tries, as chosen; none chosen means all of them. */
    val aetherPsiphonCdnSetChoice: Set<AetherPsiphonCdnSet>
        get() = AetherPsiphonCdnSet.parse(aetherPsiphonCdnSets).toSet()

    /** Chooses or drops one CDN edge list; the choice is kept in the order the core tries them. */
    fun setPsiphonCdnSet(set: AetherPsiphonCdnSet, chosen: Boolean) {
        val choice = aetherPsiphonCdnSetChoice.let { if (chosen) it + set else it - set }
        aetherPsiphonCdnSets = AetherPsiphonCdnSet.join(choice).orEmpty()
    }

    var aetherPsiphonRegion by mutableStateOf(aetherPsiphonRegion)
    var aetherPsiphonBundledList by mutableStateOf(aetherPsiphonBundledList)
    var aetherTor by mutableStateOf(aetherTor)
    var aetherTorBridges by mutableStateOf(aetherTorBridges)
    var aetherTorBridgeLines by mutableStateOf(aetherTorBridgeLines)
    var aetherTorRelays by mutableStateOf(aetherTorRelays)
    var aetherTeam by mutableStateOf(aetherTeam)
    var aetherAccessMethod by mutableStateOf(aetherAccessMethod)
    var aetherAccessEmail by mutableStateOf(aetherAccessEmail)
    var aetherAccessId by mutableStateOf(aetherAccessId)
    var aetherAccessSecret by mutableStateOf(aetherAccessSecret)
    var aetherAccessToken by mutableStateOf(aetherAccessToken)
    var aetherGateway by mutableStateOf(aetherGateway)
    var aetherQuicV2 by mutableStateOf(aetherQuicV2)
    var aetherOpener by mutableStateOf(aetherOpener)
    var aetherHandshakeVia by mutableStateOf(aetherHandshakeVia)
    var aetherNat64 by mutableStateOf(aetherNat64)
    var aetherInsecure by mutableStateOf(aetherInsecure)
    var aetherGoolClassic by mutableStateOf(aetherGoolClassic)
    var aetherRouteBlock by mutableStateOf(aetherRouteBlock)
    var aetherRouteDirect by mutableStateOf(aetherRouteDirect)
    var aetherUpstream by mutableStateOf(aetherUpstream)
    var aetherKeepalive by mutableStateOf(aetherKeepalive)
    var aetherStartupSecs by mutableStateOf(aetherStartupSecs)
    var aetherValidateSecs by mutableStateOf(aetherValidateSecs)
    var aetherReconnectSecs by mutableStateOf(aetherReconnectSecs)
    var aetherNoDataCheck by mutableStateOf(aetherNoDataCheck)
    var aetherNoProfileRetry by mutableStateOf(aetherNoProfileRetry)
    var aetherTlsVerify by mutableStateOf(aetherTlsVerify)
    var aetherPerf by mutableStateOf(aetherPerf)
    var aetherMark by mutableStateOf(aetherMark)
    var finalMask by mutableStateOf(finalMask)
    var dialMode by mutableStateOf(dialMode)
    var seed by mutableStateOf(seed)
    var kcpMtu by mutableStateOf(kcpMtu)
    var kcpTti by mutableStateOf(kcpTti)
    var browserDialerMode by mutableStateOf(browserDialerMode)
    var streamSecurity by mutableStateOf(streamSecurity)
    var sni by mutableStateOf(sni)
    var allowInsecure by mutableStateOf(allowInsecure)
    var fingerPrint by mutableStateOf(fingerPrint)
    var alpn by mutableStateOf(alpn)
    var cipherSuites by mutableStateOf(cipherSuites)
    var publicKeyReality by mutableStateOf(publicKeyReality)
    var shortId by mutableStateOf(shortId)
    var spiderX by mutableStateOf(spiderX)
    var mldsa65Verify by mutableStateOf(mldsa65Verify)
    var echConfigList by mutableStateOf(echConfigList)
    var echOutbound by mutableStateOf(echOutbound)
    var verifyPeerCertByName by mutableStateOf(verifyPeerCertByName)
    var pinnedCA256 by mutableStateOf(pinnedCA256)
    var isFetchingCert by mutableStateOf(isFetchingCert)

    fun toProfileItem(initialConfig: ProfileItem): ProfileItem {
        val isVmess = configType == EConfigType.VMESS
        val isVless = configType == EConfigType.VLESS
        val isShadowsocks = configType == EConfigType.SHADOWSOCKS
        val isSocksOrHttp = configType == EConfigType.SOCKS || configType == EConfigType.HTTP
        val isWireguard = configType == EConfigType.WIREGUARD
        val isAmneziawg = configType == EConfigType.AMNEZIAWG
        val isHysteria2 = configType == EConfigType.HYSTERIA2
        // An IKEv2 profile authenticates with its username/password pair and keeps
        // its identities in their own fields.
        val isIkev2 = configType == EConfigType.IKEV2
        // A Psiphon or Tor profile is the carrier alone: it names no server of its
        // own, and its carrier runs in only mode whatever the other fields say.
        val isCarrierOnly = configType.isCarrierOnly
        // A gool or mim tunnel also keeps its two hops in their own fields; the
        // address and port carry the outer gateway the editor shows and saves.
        val isTwoHopAether = configType == EConfigType.AETHER &&
            AetherProtocol.fromString(aetherProtocol).twoHops

        return initialConfig.copy(
            configType = configType,
            remarks = remarks,
            server = if (isCarrierOnly) null else address,
            serverPort = if (isCarrierOnly) null else port,
            password = password,
            method = when {
                isVmess || isShadowsocks -> method
                // VLESS requires an explicit value; the editor's blank default means "none".
                isVless -> encryption.trim().ifEmpty { "none" }
                else -> null
            },
            flow = if (isVless) flow else null,
            username = if (isSocksOrHttp || isIkev2) username else null,
            secretKey = if (isWireguard || isAmneziawg) secretKey else null,
            publicKey = when {
                isWireguard || isAmneziawg -> publicKey
                streamSecurity == REALITY -> publicKeyReality
                else -> null
            },
            preSharedKey = if (isWireguard || isAmneziawg) preSharedKey else null,
            reserved = if (isWireguard || isAmneziawg) reserved else null,
            localAddress = if (isWireguard || isAmneziawg) localAddress else null,
            mtu = if (isWireguard || isAmneziawg) mtu.toIntOrNull() else null,
            keepAlive = if (isWireguard || isAmneziawg) keepAlive.trim().takeIf { it.isNotEmpty() } else null,
            junkPacketCount = if (isAmneziawg) junkPacketCount.nullIfBlank() else null,
            junkPacketMinSize = if (isAmneziawg) junkPacketMinSize.nullIfBlank() else null,
            junkPacketMaxSize = if (isAmneziawg) junkPacketMaxSize.nullIfBlank() else null,
            initPacketJunkSize = if (isAmneziawg) initPacketJunkSize.nullIfBlank() else null,
            responsePacketJunkSize = if (isAmneziawg) responsePacketJunkSize.nullIfBlank() else null,
            initPacketJunkHeader = if (isAmneziawg) initPacketJunkHeader.nullIfBlank() else null,
            responsePacketJunkHeader = if (isAmneziawg) responsePacketJunkHeader.nullIfBlank() else null,
            cookiePacketJunkHeader = if (isAmneziawg) cookiePacketJunkHeader.nullIfBlank() else null,
            transportPacketJunkHeader = if (isAmneziawg) transportPacketJunkHeader.nullIfBlank() else null,
        mimicPackets = if (isAmneziawg) mimicPackets.nullIfBlank() else null,
            obfs = if (isHysteria2) obfs.nullIfBlank() else null,
            obfsPassword = if (isHysteria2) obfsPassword else null,
            minPacketSize = if (isHysteria2) minPacketSize.nullIfBlank() else null,
            maxPacketSize = if (isHysteria2) maxPacketSize.nullIfBlank() else null,
            portHopping = if (isHysteria2) portHopping else null,
            portHoppingInterval = if (isHysteria2) portHoppingInterval else null,
            bandwidthDown = if (isHysteria2) bandwidthDown else null,
            bandwidthUp = if (isHysteria2) bandwidthUp else null,
            network = network,
            headerType = headerType,
            mode = mode.nullIfBlank(),
            xhttpMode = xhttpMode.nullIfBlank(),
            serviceName = serviceName.nullIfBlank(),
            authority = authority.nullIfBlank(),
            host = host,
            path = path,
            xhttpExtra = xhttpExtra.nullIfBlank(),
            xdriveService = xdriveService.nullIfBlank(),
            xdriveRemoteFolder = xdriveRemoteFolder.nullIfBlank(),
            xdriveSecrets = xdriveSecrets.nullIfBlank(),
            xdriveExtra = xdriveExtra.nullIfBlank(),
            aetherProtocol = aetherProtocol,
            aetherTransport = aetherTransport,
            aetherFingerprint = aetherFingerprint.nullIfBlank(),
            aetherScanMode = aetherScanMode,
            aetherObfuscation = aetherObfuscation,
            aetherIpVersion = aetherIpVersion,
            aetherWiwOuter = if (isTwoHopAether) aetherWiwOuter.nullIfBlank() else null,
            aetherWiwInner = if (isTwoHopAether) aetherWiwInner.nullIfBlank() else null,
            aetherFragment = aetherFragment,
            aetherFragmentSize = aetherFragmentSize.nullIfBlank(),
            aetherFragmentDelay = aetherFragmentDelay.nullIfBlank(),
            aetherEch = aetherEch,
            aetherExitNode = aetherExitNode.nullIfBlank(),
            aetherEchDns = aetherEchDns.nullIfBlank(),
            aetherEchDomain = aetherEchDomain.nullIfBlank(),
            aetherApiAddress = aetherApiAddress.nullIfBlank(),
            aetherApiSni = aetherApiSni.nullIfBlank(),
            aetherApiHost = aetherApiHost.nullIfBlank(),
            aetherMasqueSni = aetherMasqueSni.nullIfBlank(),
            aetherMasqueSniMode = if (
                AetherProtocol.fromString(aetherProtocol).usesMasqueCarrier(aetherGoolClassic)
            ) {
                aetherMasqueSniMode
            } else {
                null
            },
            aetherDns = aetherDns.nullIfBlank(),
            aetherExitLoc = aetherExitLoc.nullIfBlank(),
            aetherListenPort = aetherListenPort.nullIfBlank(),
            aetherCommand = aetherCommand.nullIfBlank(),
            mieruListenPort = mieruListenPort.nullIfBlank(),
            ikev2LocalId = if (isIkev2) ikev2LocalId.nullIfBlank() else null,
            ikev2RemoteId = if (isIkev2) ikev2RemoteId.nullIfBlank() else null,
            ikev2CaCert = if (isIkev2) ikev2CaCert.nullIfBlank() else null,
            aetherPsiphon = when {
                configType == EConfigType.PSIPHON -> AetherPsiphon.ONLY.type
                configType == EConfigType.TOR -> null
                else -> aetherPsiphon.takeUnless { it == "off" }
            },
            aetherPsiphonMode = when {
                configType == EConfigType.PSIPHON -> aetherPsiphonMode
                configType == EConfigType.TOR -> null
                else -> aetherPsiphonMode.takeUnless { aetherPsiphon == "off" }
            },
            aetherPsiphonCdnIps = if (configType == EConfigType.TOR) null else aetherPsiphonCdnIps.nullIfBlank(),
            aetherPsiphonCdnSni = if (configType == EConfigType.TOR) null else aetherPsiphonCdnSni.nullIfBlank(),
            aetherPsiphonCdnSets = if (configType == EConfigType.TOR) null else aetherPsiphonCdnSets.nullIfBlank(),
            aetherPsiphonRegion = if (configType == EConfigType.TOR) null else aetherPsiphonRegion.nullIfBlank(),
            // Stored only when it says no; yes is the default and needs no word.
            aetherPsiphonBundledList = if (configType == EConfigType.TOR) null
                else aetherPsiphonBundledList.takeUnless { it },
            aetherTor = when {
                configType == EConfigType.TOR -> AetherTor.ONLY.type
                configType == EConfigType.PSIPHON -> null
                else -> aetherTor.takeUnless { it == "off" }
            },
            aetherTorBridges = when {
                configType == EConfigType.TOR -> aetherTorBridges
                configType == EConfigType.PSIPHON -> null
                else -> aetherTorBridges.takeUnless { aetherTor == "off" }
            },
            aetherTorBridgeLines = if (configType == EConfigType.PSIPHON) null else aetherTorBridgeLines.nullIfBlank(),
            aetherTorRelays = when {
                configType == EConfigType.TOR -> aetherTorRelays.takeUnless { it == "auto" }
                configType == EConfigType.PSIPHON -> null
                else -> aetherTorRelays.takeUnless { it == "auto" || aetherTor == "off" }
            },
            aetherTeam = aetherTeam.nullIfBlank(),
            // One way in at a time: the others are dropped, so a profile cannot
            // carry a token beside the service pair it no longer uses.
            aetherAccessEmail = if (aetherAccessMethod == AetherAccessMethod.EMAIL.type) {
                aetherAccessEmail.nullIfBlank()
            } else {
                null
            },
            aetherAccessId = if (aetherAccessMethod == AetherAccessMethod.SERVICE_TOKEN.type) {
                aetherAccessId.nullIfBlank()
            } else {
                null
            },
            aetherAccessSecret = if (aetherAccessMethod == AetherAccessMethod.SERVICE_TOKEN.type) {
                aetherAccessSecret.nullIfBlank()
            } else {
                null
            },
            aetherAccessToken = if (aetherAccessMethod == AetherAccessMethod.TOKEN.type) {
                aetherAccessToken.nullIfBlank()
            } else {
                null
            },
            aetherGateway = aetherGateway.takeIf { it },
            // QUIC v2 is on unless the profile says no; the rest are off by default.
            aetherQuicV2 = aetherQuicV2.takeUnless { it },
            aetherOpener = if (
                AetherProtocol.fromString(aetherProtocol).usesMasqueCarrier(aetherGoolClassic)
            ) {
                AetherOpener.stored(aetherOpener)
            } else {
                null
            },
            aetherHandshakeVia = if (
                AetherProtocol.fromString(aetherProtocol).usesMasqueCarrier(aetherGoolClassic)
            ) {
                aetherHandshakeVia.nullIfBlank()
            } else {
                null
            },
            aetherNat64 = if (AetherProtocol.fromString(aetherProtocol) == AetherProtocol.GOOL &&
                !aetherGoolClassic
            ) {
                aetherNat64.nullIfBlank()
            } else {
                null
            },
            aetherInsecure = aetherInsecure.takeIf { it },
            aetherGoolClassic = aetherGoolClassic.takeIf { it },
            aetherRouteBlock = aetherRouteBlock.nullIfBlank(),
            aetherRouteDirect = aetherRouteDirect.nullIfBlank(),
            aetherUpstream = aetherUpstream.nullIfBlank(),
            aetherKeepalive = aetherKeepalive.nullIfBlank(),
            aetherStartupSecs = aetherStartupSecs.nullIfBlank(),
            aetherValidateSecs = aetherValidateSecs.nullIfBlank(),
            aetherReconnectSecs = aetherReconnectSecs.nullIfBlank(),
            aetherNoDataCheck = aetherNoDataCheck.takeIf { it },
            aetherNoProfileRetry = aetherNoProfileRetry.takeIf { it },
            aetherTlsVerify = aetherTlsVerify.takeIf { it },
            aetherPerf = AetherPerf.stored(aetherPerf),
            aetherMark = aetherMark.nullIfBlank(),
            finalMask = finalMask.nullIfBlank(),
            dialMode = dialMode.nullIfBlank(),
            seed = seed.nullIfBlank(),
            kcpMtu = kcpMtu.toIntOrNull(),
            kcpTti = kcpTti.toIntOrNull(),
            browserDialerMode = if (network in listOf(NetworkType.WS.type, NetworkType.XHTTP.type)) {
                browserDialerMode.nullIfBlank()
            } else {
                null
            },
            security = streamSecurity,
            sni = sni,
            insecure = allowInsecure,
            fingerPrint = fingerPrint,
            alpn = alpn,
            cipherSuites = cipherSuites,
            shortId = shortId,
            spiderX = spiderX,
            mldsa65Verify = mldsa65Verify,
            echConfigList = echConfigList,
            echOutbound = echOutbound.nullIfBlank(),
            verifyPeerCertByName = verifyPeerCertByName,
            pinnedCA256 = pinnedCA256
        )
    }

    // Preserve temporarily hidden fields without changing what a permanent save writes.
    private fun draftSnapshot() = toProfileItem(ProfileItem.create(configType)).also { draft ->
        if (draft.publicKey == null) draft.publicKey = publicKeyReality
        draft.xhttpExtra = xhttpExtra
        draft.xdriveService = xdriveService
        draft.xdriveSecrets = xdriveSecrets
        draft.xdriveExtra = xdriveExtra
        draft.browserDialerMode = browserDialerMode
        // Psiphon's and Tor's options, which a profile stores only while it uses them.
        draft.aetherPsiphonMode = aetherPsiphonMode
        draft.aetherPsiphonCdnIps = aetherPsiphonCdnIps
        draft.aetherPsiphonCdnSni = aetherPsiphonCdnSni
        draft.aetherPsiphonCdnSets = aetherPsiphonCdnSets
        draft.aetherPsiphonRegion = aetherPsiphonRegion
        draft.aetherPsiphonBundledList = aetherPsiphonBundledList
        draft.aetherTorBridges = aetherTorBridges
        draft.aetherTorBridgeLines = aetherTorBridgeLines
        draft.aetherTorRelays = aetherTorRelays
    }

    companion object {
        fun fromProfileItem(
            initialConfig: ProfileItem
        ): ServerUiState {
            // A two hop profile keeps its outer gateway in the wiw field; when it has
            // no single address, the editor shows that one and a save can pass.
            val outerHop = AetherEndpoint.parse(initialConfig.aetherWiwOuter)
            return ServerUiState(
                configType = initialConfig.configType,
                remarks = initialConfig.remarks,
                address = initialConfig.server ?: outerHop?.host ?: "",
                port = initialConfig.serverPort ?: outerHop?.port?.toString() ?: DEFAULT_PORT.toString(),
                password = initialConfig.password ?: "",
                method = initialConfig.method ?: "",
                flow = initialConfig.flow ?: "",
                encryption = initialConfig.method?.trim()?.takeIf { it.isNotEmpty() }
                    ?: if (initialConfig.configType == EConfigType.VLESS) "none" else "",
                username = initialConfig.username ?: "",
                secretKey = initialConfig.secretKey ?: "",
                publicKey = initialConfig.publicKey ?: "",
                preSharedKey = initialConfig.preSharedKey ?: "",
                reserved = initialConfig.reserved ?: "0,0,0",
                localAddress = initialConfig.localAddress ?: WIREGUARD_LOCAL_ADDRESS_V4,
                mtu = initialConfig.mtu?.toString() ?: WIREGUARD_LOCAL_MTU,
                keepAlive = initialConfig.keepAlive ?: "",
                junkPacketCount = initialConfig.junkPacketCount ?: "",
                junkPacketMinSize = initialConfig.junkPacketMinSize ?: "",
                junkPacketMaxSize = initialConfig.junkPacketMaxSize ?: "",
                initPacketJunkSize = initialConfig.initPacketJunkSize ?: "",
                responsePacketJunkSize = initialConfig.responsePacketJunkSize ?: "",
                initPacketJunkHeader = initialConfig.initPacketJunkHeader ?: "",
                responsePacketJunkHeader = initialConfig.responsePacketJunkHeader ?: "",
                cookiePacketJunkHeader = initialConfig.cookiePacketJunkHeader ?: "",
                transportPacketJunkHeader = initialConfig.transportPacketJunkHeader ?: "",
        mimicPackets = initialConfig.mimicPackets ?: "",
                obfs = initialConfig.obfs ?: "",
                obfsPassword = initialConfig.obfsPassword ?: "",
                minPacketSize = initialConfig.minPacketSize ?: "",
                maxPacketSize = initialConfig.maxPacketSize ?: "",
                portHopping = initialConfig.portHopping ?: "",
                portHoppingInterval = initialConfig.portHoppingInterval ?: "",
                bandwidthDown = initialConfig.bandwidthDown ?: "",
                bandwidthUp = initialConfig.bandwidthUp ?: "",
                network = initialConfig.network ?: NetworkType.TCP.type,
                headerType = initialConfig.headerType ?: "none",
                mode = initialConfig.mode ?: "",
                xhttpMode = initialConfig.xhttpMode ?: "",
                serviceName = initialConfig.serviceName ?: "",
                authority = initialConfig.authority ?: "",
                host = initialConfig.host ?: "",
                path = initialConfig.path ?: "",
                xhttpExtra = initialConfig.xhttpExtra ?: "",
                xdriveService = initialConfig.xdriveService ?: "",
                xdriveRemoteFolder = initialConfig.xdriveRemoteFolder ?: "",
                xdriveSecrets = initialConfig.xdriveSecrets ?: "",
                xdriveExtra = initialConfig.xdriveExtra ?: "",
                aetherProtocol = initialConfig.aetherProtocol ?: "wg",
                aetherTransport = initialConfig.aetherTransport ?: "h2",
                aetherFingerprint = initialConfig.aetherFingerprint ?: "",
                aetherScanMode = initialConfig.aetherScanMode ?: "balanced",
                aetherObfuscation = initialConfig.aetherObfuscation ?: "auto",
                aetherIpVersion = initialConfig.aetherIpVersion ?: AetherIpVersion.DUAL.type,
                aetherWiwOuter = initialConfig.aetherWiwOuter ?: "",
                aetherWiwInner = initialConfig.aetherWiwInner ?: "",
                aetherFragment = initialConfig.aetherFragment == true,
                aetherFragmentSize = initialConfig.aetherFragmentSize ?: "",
                aetherFragmentDelay = initialConfig.aetherFragmentDelay ?: "",
                aetherEch = initialConfig.aetherEch == true,
                aetherExitNode = initialConfig.aetherExitNode ?: "",
                aetherEchDns = initialConfig.aetherEchDns ?: "",
                aetherEchDomain = initialConfig.aetherEchDomain ?: "",
                aetherApiAddress = initialConfig.aetherApiAddress ?: "",
                aetherApiSni = initialConfig.aetherApiSni ?: "",
                aetherApiHost = initialConfig.aetherApiHost ?: "",
                aetherMasqueSni = initialConfig.aetherMasqueSni ?: "",
                aetherMasqueSniMode = MasqueSniManager.modeOf(initialConfig).type,
                aetherDns = initialConfig.aetherDns ?: "",
                aetherExitLoc = initialConfig.aetherExitLoc ?: "",
                aetherListenPort = initialConfig.aetherListenPort ?: "",
                aetherCommand = initialConfig.aetherCommand ?: "",
                mieruListenPort = initialConfig.mieruListenPort ?: "",
                ikev2LocalId = initialConfig.ikev2LocalId ?: "",
                ikev2RemoteId = initialConfig.ikev2RemoteId ?: "",
                ikev2CaCert = initialConfig.ikev2CaCert ?: "",
                aetherPsiphon = initialConfig.aetherPsiphon ?: "off",
                aetherPsiphonMode = initialConfig.aetherPsiphonMode ?: "auto",
                aetherPsiphonCdnIps = initialConfig.aetherPsiphonCdnIps ?: "",
                aetherPsiphonCdnSni = initialConfig.aetherPsiphonCdnSni ?: "",
                aetherPsiphonCdnSets = initialConfig.aetherPsiphonCdnSets ?: "",
                aetherPsiphonRegion = initialConfig.aetherPsiphonRegion ?: "",
                aetherPsiphonBundledList = initialConfig.aetherPsiphonBundledList != false,
                aetherTor = initialConfig.aetherTor ?: "off",
                aetherTorBridges = initialConfig.aetherTorBridges ?: "auto",
                aetherTorBridgeLines = initialConfig.aetherTorBridgeLines ?: "",
                aetherTorRelays = initialConfig.aetherTorRelays ?: "auto",
                aetherTeam = initialConfig.aetherTeam ?: "",
                aetherAccessMethod = when {
                    !initialConfig.aetherAccessToken.isNullOrBlank() -> AetherAccessMethod.TOKEN.type
                    !initialConfig.aetherAccessId.isNullOrBlank() &&
                        !initialConfig.aetherAccessSecret.isNullOrBlank() -> AetherAccessMethod.SERVICE_TOKEN.type
                    !initialConfig.aetherAccessEmail.isNullOrBlank() -> AetherAccessMethod.EMAIL.type
                    else -> AetherAccessMethod.NONE.type
                },
                aetherAccessEmail = initialConfig.aetherAccessEmail ?: "",
                aetherAccessId = initialConfig.aetherAccessId ?: "",
                aetherAccessSecret = initialConfig.aetherAccessSecret ?: "",
                aetherAccessToken = initialConfig.aetherAccessToken ?: "",
                aetherGateway = initialConfig.aetherGateway == true,
                aetherQuicV2 = initialConfig.aetherQuicV2 != false,
                aetherOpener = AetherOpener.fromString(initialConfig.aetherOpener).type,
                aetherHandshakeVia = initialConfig.aetherHandshakeVia ?: "",
                aetherNat64 = initialConfig.aetherNat64 ?: "",
                aetherInsecure = initialConfig.aetherInsecure == true,
                aetherGoolClassic = initialConfig.aetherGoolClassic == true,
                aetherRouteBlock = initialConfig.aetherRouteBlock ?: "",
                aetherRouteDirect = initialConfig.aetherRouteDirect ?: "",
                aetherUpstream = initialConfig.aetherUpstream ?: "",
                aetherKeepalive = initialConfig.aetherKeepalive ?: "",
                aetherStartupSecs = initialConfig.aetherStartupSecs ?: "",
                aetherValidateSecs = initialConfig.aetherValidateSecs ?: "",
                aetherReconnectSecs = initialConfig.aetherReconnectSecs ?: "",
                aetherNoDataCheck = initialConfig.aetherNoDataCheck == true,
                aetherNoProfileRetry = initialConfig.aetherNoProfileRetry == true,
                aetherTlsVerify = initialConfig.aetherTlsVerify == true,
                aetherPerf = AetherPerf.fromString(initialConfig.aetherPerf).type,
                aetherMark = initialConfig.aetherMark ?: "",
                finalMask = initialConfig.finalMask ?: "",
                dialMode = initialConfig.dialMode ?: "",
                seed = initialConfig.seed ?: "",
                kcpMtu = initialConfig.kcpMtu?.toString() ?: "",
                kcpTti = initialConfig.kcpTti?.toString() ?: "",
                browserDialerMode = initialConfig.browserDialerMode ?: "",
                streamSecurity = initialConfig.security ?: "",
                sni = initialConfig.sni ?: "",
                allowInsecure = initialConfig.insecure == true,
                fingerPrint = initialConfig.fingerPrint ?: "",
                alpn = initialConfig.alpn ?: "",
                cipherSuites = initialConfig.cipherSuites ?: "",
                publicKeyReality = initialConfig.publicKey ?: "",
                shortId = initialConfig.shortId ?: "",
                spiderX = initialConfig.spiderX ?: "",
                mldsa65Verify = initialConfig.mldsa65Verify ?: "",
                echConfigList = initialConfig.echConfigList ?: "",
                echOutbound = initialConfig.echOutbound ?: "",
                verifyPeerCertByName = initialConfig.verifyPeerCertByName ?: "",
                pinnedCA256 = initialConfig.pinnedCA256 ?: ""
            )
        }

        fun from(
            initialConfig: ProfileItem
        ): ServerUiState = fromProfileItem(initialConfig)

        // ProfileItem stores these three text inputs as integers, losing empty or unfinished values.
        val Saver = listSaver<ServerUiState, String>(
            save = { listOf(JsonUtil.toJson(it.draftSnapshot()), it.mtu, it.kcpMtu, it.kcpTti) },
            restore = { (json, mtuText, kcpMtuText, kcpTtiText) ->
                JsonUtil.fromJsonSafe(json, ProfileItem::class.java)?.let { profile ->
                    fromProfileItem(profile).apply {
                        mtu = mtuText
                        kcpMtu = kcpMtuText
                        kcpTti = kcpTtiText
                    }
                }
            }
        )
    }
}
