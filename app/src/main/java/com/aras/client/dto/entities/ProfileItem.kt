package com.aras.client.dto.entities

import com.aras.client.AppConfig
import com.aras.client.enums.EConfigType
import com.aras.client.util.Utils

data class ProfileItem(
    val configVersion: Int = 4,
    val configType: EConfigType,
    var subscriptionId: String = "",
    var addedTime: Long = System.currentTimeMillis(),

    var remarks: String = "",
    var description: String? = null,
    var server: String? = null,
    var serverPort: String? = null,

    var password: String? = null,
    var method: String? = null,
    var flow: String? = null,
    var username: String? = null,

    var network: String? = null,
    var headerType: String? = null,
    var host: String? = null,
    var path: String? = null,
    var seed: String? = null,
    var kcpMtu: Int? = null,
    var kcpTti: Int? = null,

    var quicSecurity: String? = null,
    var quicKey: String? = null,
    var mode: String? = null,
    var serviceName: String? = null,
    var authority: String? = null,
    var xhttpMode: String? = null,
    var xhttpExtra: String? = null,
    var finalMask: String? = null,
    var dialMode: String? = null,

    var security: String? = null,
    var sni: String? = null,
    var alpn: String? = null,
    var fingerPrint: String? = null,
    var cipherSuites: String? = null,
    var insecure: Boolean? = null,
    var echConfigList: String? = null,
    var echOutbound: String? = null,
    var verifyPeerCertByName: String? = null,
    var pinnedCA256: String? = null,

    var publicKey: String? = null,
    var shortId: String? = null,
    var spiderX: String? = null,
    var mldsa65Verify: String? = null,

    var secretKey: String? = null,
    var preSharedKey: String? = null,
    var localAddress: String? = null,
    var reserved: String? = null,
    var mtu: Int? = null,
    var keepAlive: String? = null,

    // AmneziaWG obfuscation parameters.
    var junkPacketCount: String? = null,
    var junkPacketMinSize: String? = null,
    var junkPacketMaxSize: String? = null,
    var initPacketJunkSize: String? = null,
    var responsePacketJunkSize: String? = null,
    var initPacketJunkHeader: String? = null,
    var responsePacketJunkHeader: String? = null,
    var cookiePacketJunkHeader: String? = null,
    var transportPacketJunkHeader: String? = null,
    // Mimic packets I1..I5, one obfuscation spec per line. Blank means none.
    var mimicPackets: String? = null,

    var obfs: String? = null,
    var obfsPassword: String? = null,
    var minPacketSize: String? = null,
    var maxPacketSize: String? = null,
    var portHopping: String? = null,
    var portHoppingInterval: String? = null,

    // MASQUE: the server-side resolver list the proxy should use, comma separated.
    var remoteDNS: String? = null,

    // XDRIVE transport.
    var xdriveService: String? = null,
    var xdriveRemoteFolder: String? = null,
    var xdriveSecrets: String? = null,
    /** Raw JSON for any further xdriveSettings keys not modelled individually. */
    var xdriveExtra: String? = null,

    // Aether / gateway profile. Field names match PattNG's so a .arasc file moves
    // between the two clients unchanged; values are the ones aether itself uses
    // (protocol "wg" not "wireguard", ip "v6" not "ipv6", obfuscation under "noize").
    var aetherProtocol: String? = null,
    var aetherTransport: String? = null,
    var aetherFingerprint: String? = null,
    var aetherScanMode: String? = null,
    var aetherObfuscation: String? = null,
    var aetherIpVersion: String? = null,
    /** Two-hop tunnels (gool, mim) name their outer and inner gateway instead of one endpoint. */
    var aetherWiwOuter: String? = null,
    var aetherWiwInner: String? = null,
    var aetherFragment: Boolean? = null,
    var aetherFragmentSize: String? = null,
    var aetherFragmentDelay: String? = null,
    var aetherEch: Boolean? = null,
    /** The name of the one other profile the aether core dials out through; blank = direct exit. */
    var aetherExitNode: String? = null,
    /** The resolver --ech auto asks for the ECH key (aether 2.3). */
    var aetherEchDns: String? = null,
    /** The domain whose key --ech auto takes (aether 2.3, default cloudflare-ech.com). */
    var aetherEchDomain: String? = null,
    /** The address the calls to the WARP API go to (aether 2.3.7, --api-address; blank = the API server name's). */
    var aetherApiAddress: String? = null,
    /** The server name of the WARP API calls' ClientHello (aether 2.3.7, --api-sni; blank = the API host's). */
    var aetherApiSni: String? = null,
    /** The HTTP host of the WARP API calls (aether 2.3.7, --api-host; blank = the core's own). */
    var aetherApiHost: String? = null,
    /** The server name the MASQUE handshakes put in their ClientHello (aether 2.3). */
    var aetherMasqueSni: String? = null,
    /** How the MASQUE SNI is chosen: default, auto, manual, custom or list. */
    var aetherMasqueSniMode: String? = null,
    var aetherDns: String? = null,
    var aetherExitLoc: String? = null,
    var aetherListenPort: String? = null,
    var aetherPsiphon: String? = null,
    var aetherPsiphonMode: String? = null,
    var aetherPsiphonCdnIps: String? = null,
    var aetherPsiphonCdnSni: String? = null,
    var aetherPsiphonCdnSets: String? = null,
    var aetherPsiphonRegion: String? = null,
    var aetherPsiphonBundledList: Boolean? = null,
    var aetherTor: String? = null,
    var aetherTorBridges: String? = null,
    /** The profile's own bridge lines, one per line as torrc writes them. */
    var aetherTorBridgeLines: String? = null,
    var aetherTorRelays: String? = null,

    // Zero Trust (WARP for organizations). One team identity is shared by MASQUE
    // and WireGuard, signed in by an emailed one-time code, a service token, or a
    // token already held. The fields below `aetherTeam` are the three ways in.
    var aetherTeam: String? = null,
    var aetherAccessEmail: String? = null,
    var aetherAccessId: String? = null,
    var aetherAccessSecret: String? = null,
    var aetherAccessToken: String? = null,
    /** Send HTTP and HTTPS through the organization's Gateway proxy. */
    var aetherGateway: Boolean? = null,

    /** The QUIC v2 opener; the core sends it by default, so only "off" is stored. */
    var aetherQuicV2: Boolean? = null,

    /** What opens every HTTP/3 flow (aether 2.5, --opener): auto, stun, quic-v2 or off. */
    var aetherOpener: String? = null,

    /** Make the HTTP/3 handshake through a helper abroad (aether 2.5, --handshake-via): a region or a proxy URL. */
    var aetherHandshakeVia: String? = null,

    /** How gool reaches its WireGuard hop (aether 2.5, --nat64): auto, off, a country list or /96 prefixes. */
    var aetherNat64: String? = null,

    /** Skip the system-root checks on the sign-in, bridge, API and DoH calls (aether 2.5, --insecure). */
    var aetherInsecure: Boolean? = null,

    /** The older gool: WireGuard inside WireGuard, a plain WARP exit instead of one over MASQUE. */
    var aetherGoolClassic: Boolean? = null,

    /** Core-level routing, beside the app's own Xray routing: never send, or bypass the tunnel. */
    var aetherRouteBlock: String? = null,
    var aetherRouteDirect: String? = null,

    /** Dial everything through another proxy already running here (socks5://, http://). */
    var aetherUpstream: String? = null,

    /** WireGuard keepalive interval, in seconds. */
    var aetherKeepalive: String? = null,

    /** MASQUE startup and data-validation deadlines, in seconds. */
    var aetherStartupSecs: String? = null,
    var aetherValidateSecs: String? = null,

    /** Delay before reconnecting after the tunnel drops, in seconds. */
    var aetherReconnectSecs: String? = null,

    /** Trust a gateway that answered the handshake without carrying real data. */
    var aetherNoDataCheck: Boolean? = null,

    /** Do not retry other obfuscation profiles after a failed WireGuard scan. */
    var aetherNoProfileRetry: Boolean? = null,

    /** Hold the MASQUE gateway certificate to the organization's pins. */
    var aetherTlsVerify: Boolean? = null,

    /** Resource profile: low, medium or high; blank leaves the core to detect it. */
    var aetherPerf: String? = null,

    /** Firewall mark (SO_MARK) for outgoing sockets; needs root or CAP_NET_ADMIN. */
    var aetherMark: String? = null,

    // Mieru: the loopback port its client listens on, when not the default.
    var mieruListenPort: String? = null,

    // IKEv2 identities. The local id is what the profile presents to the server (the
    // platform "identity"); the remote id, when set, pins the server certificate's
    // expected identity. Username/password auth reuses the username/password fields.
    var ikev2LocalId: String? = null,
    var ikev2RemoteId: String? = null,
    // Auth mode the gateway expects: null/"eap" = platform EAP-MSCHAPv2, "psk" = pre-shared key.
    var ikev2AuthMode: String? = null,
    // The gateway's CA, base64 DER. Given to the platform IKE engine so a gateway
    // with a private certificate chain can prove its identity; blank = system trust.
    var ikev2CaCert: String? = null,
    /** A command line used in place of the settings. */
    var aetherCommand: String? = null,
    @Deprecated("Use pinnedCA256")
    var pinSHA256: String? = null,
    var bandwidthDown: String? = null,
    var bandwidthUp: String? = null,

    var policyGroupType: String? = null,
    var policyGroupSubscriptionId: String? = null,
    var policyGroupFilter: String? = null,
    var policyGroupTestOutbounds: Boolean? = null,
    var policyGroupFallbackTag: String? = null,
    var proxyChainProfiles: String? = null,

    var browserDialerMode: String? = null,
) {

    companion object {
        fun create(configType: EConfigType): ProfileItem =
            ProfileItem(configType = configType)
    }

    fun getServerAddressAndPort(): String {
        if (server.isNullOrEmpty() && configType == EConfigType.CUSTOM) {
            return "${AppConfig.LOOPBACK}:${AppConfig.PORT_SOCKS}"
        }
        return "${Utils.getIpv6Address(server)}:$serverPort"
    }

    /** True when the profile uses Gecko obfuscation or carries its packet size bounds. */
    fun isGeckoObfs(): Boolean =
        obfs.equals("gecko", ignoreCase = true) ||
            !minPacketSize.isNullOrEmpty() ||
            !maxPacketSize.isNullOrEmpty()

    /**
     * Dedicated identity for "remove duplicate configurations".
     *
     * Ignores metadata that does not affect connection:
     * - configVersion
     * - subscriptionId
     * - addedTime
     * - remarks
     * - description
     *
     * All other fields, including configType, are included in the comparison.
     *
     * Returns a copy; the caller must not modify it further.
     */
    fun duplicateIdentity(): ProfileItem =
        copy(
            configVersion = 0,
            subscriptionId = "",
            addedTime = 0L,
            remarks = "",
            description = null
        )
}
