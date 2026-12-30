package com.aras.client.core

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.aras.client.AppConfig
import com.aras.client.dto.XrayConfig.OutboundBean
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.core.aether.AetherCoreManager
import com.aras.client.fmt.AetherFmt
import com.aras.client.enums.EConfigType
import com.aras.client.enums.NetworkType
import com.aras.client.extension.isNotNullEmpty
import com.aras.client.extension.nullIfBlank
import com.aras.client.handler.MmkvManager
import com.aras.client.util.DnsBootstrap
import com.aras.client.util.HttpUtil
import com.aras.client.util.JsonUtil
import com.aras.client.util.LogUtil
import com.aras.client.util.MimicPackets
import com.aras.client.util.Utils

/**
 * Centralizes ProfileItem -> OutboundBean conversion.
 * Most protocol builders mirror the previous *Fmt.toOutbound behavior.
 */
object CoreOutboundBuilder {

    /**
     * Seconds between keep-alive packets when a profile says nothing: the
     * interval AmneziaVPN uses, and the one a peer behind NAT needs to keep
     * its mapping.
     */
    private const val DEFAULT_KEEP_ALIVE = 25

    /** Dispatches a profile to protocol-specific outbound builder. */
    fun convert(profileItem: ProfileItem): OutboundBean? {
        val outbound = when (profileItem.configType) {
            EConfigType.VMESS -> toOutboundVmess(profileItem)
            EConfigType.SHADOWSOCKS -> toOutboundShadowsocks(profileItem)
            EConfigType.SOCKS -> toOutboundSocks(profileItem)
            EConfigType.VLESS -> toOutboundVless(profileItem)
            EConfigType.TROJAN -> toOutboundTrojan(profileItem)
            EConfigType.WIREGUARD -> toOutboundWireguard(profileItem)
            EConfigType.AMNEZIAWG -> toOutboundAmneziawg(profileItem)
            EConfigType.HYSTERIA2 -> toOutboundHysteria2(profileItem)
            EConfigType.HTTP -> toOutboundHttp(profileItem)
            EConfigType.ANYTLS -> toOutboundAnytls(profileItem)
            EConfigType.MASQUE -> toOutboundMasque(profileItem)
            EConfigType.AETHER -> toOutboundAether(profileItem)
            EConfigType.PSIPHON, EConfigType.TOR -> toOutboundAether(profileItem)
            EConfigType.MIERU -> toOutboundMieru(profileItem)
            else -> null
        }

        outbound ?: return null
        // An Aether profile's outbound only reaches its core on the loopback address;
        // its dialMode belongs to the exit-node its traffic leaves Xray by.
        if (profileItem.configType !in setOf(
                EConfigType.AETHER,
                EConfigType.PSIPHON,
                EConfigType.TOR,
                EConfigType.MIERU
            )
        ) {
            applyDialMode(outbound, profileItem)
        }
        val ret = updateOutboundWithGlobalSettings(outbound)
        if (!ret) return null
        return outbound
    }

    /**
     * Copies the profile dialMode into streamSettings.sockopt.dialMode.
     *
     * Only the dialMode field is written, so sockopt options set elsewhere
     * (dialerProxy, domainStrategy, happyEyeballs, ...) are kept.
     */
    internal fun applyDialMode(outbound: OutboundBean, profileItem: ProfileItem) =
        applyDialMode(outbound, profileItem.dialMode)

    /** [applyDialMode] with the dialMode itself, as the exit-node of an Aether core takes its profile's. */
    internal fun applyDialMode(outbound: OutboundBean, mode: String?) {
        val dialMode = mode.nullIfBlank() ?: return
        if (outbound.streamSettings == null) {
            // WireGuard outbounds are built without streamSettings, but Xray still
            // dials their endpoint with streamSettings.sockopt. Add one that carries
            // only sockopt: network stays unset as there is no transport.
            outbound.streamSettings = OutboundBean.StreamSettingsBean(network = null)
        }
        outbound.ensureSockopt().dialMode = dialMode
    }

    /** Applies global outbound options (mux, protocol-specific tweaks, etc.). */
    private fun updateOutboundWithGlobalSettings(outbound: OutboundBean): Boolean {
        try {
            var muxEnabled = MmkvManager.decodeSettingsBool(AppConfig.PREF_MUX_ENABLED, false)
            val protocol = outbound.protocol
            if (protocol.equals(EConfigType.SHADOWSOCKS.name, true)
                || protocol.equals(EConfigType.SOCKS.name, true)
                || protocol.equals(EConfigType.HTTP.name, true)
                || protocol.equals(EConfigType.TROJAN.name, true)
                || protocol.equals(EConfigType.WIREGUARD.name, true)
                || protocol.equals(EConfigType.AMNEZIAWG.name, true)
                || protocol.equals(EConfigType.ANYTLS.name, true)
                || protocol.equals(EConfigType.HYSTERIA2.name, true)
                || protocol.equals(EConfigType.HYSTERIA.name, true)
                || protocol.equals(EConfigType.MASQUE.name, true)
            ) {
                muxEnabled = false
            } else if (outbound.streamSettings?.network == NetworkType.XHTTP.type) {
                muxEnabled = false
            }

            if (muxEnabled) {
                outbound.mux?.enabled = true
                outbound.mux?.concurrency = MmkvManager.decodeSettingsString(AppConfig.PREF_MUX_CONCURRENCY, "8")
                    ?.trim()?.toIntOrNull() ?: 8
                outbound.mux?.xudpConcurrency = MmkvManager.decodeSettingsString(AppConfig.PREF_MUX_XUDP_CONCURRENCY, "16")
                    ?.trim()?.toIntOrNull() ?: 16
                outbound.mux?.xudpProxyUDP443 = MmkvManager.decodeSettingsString(AppConfig.PREF_MUX_XUDP_QUIC, "reject")
                if (protocol.equals(EConfigType.VLESS.name, true) && outbound.settings?.flow?.isNotEmpty() == true) {
                    outbound.mux?.concurrency = -1
                }
            } else {
                outbound.mux?.enabled = false
                outbound.mux?.concurrency = -1
            }

        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to update outbound with global settings", e)
            return false
        }
        return true
    }

    /** Creates an initial outbound template for a protocol type. */
    fun createInitOutbound(configType: EConfigType): OutboundBean? {
        return when (configType) {
            EConfigType.VMESS,
            EConfigType.VLESS,
            EConfigType.SHADOWSOCKS,
            EConfigType.SOCKS,
            EConfigType.HTTP,
            EConfigType.TROJAN -> OutboundBean(
                protocol = configType.name.lowercase(),
                settings = OutboundBean.OutSettingsBean(),
                streamSettings = OutboundBean.StreamSettingsBean()
            )

            EConfigType.WIREGUARD -> OutboundBean(
                protocol = configType.name.lowercase(),
                settings = OutboundBean.OutSettingsBean(
                    secretKey = "",
                    peers = listOf(OutboundBean.OutSettingsBean.WireGuardBean())
                )
            )

            EConfigType.AMNEZIAWG -> OutboundBean(
                protocol = EConfigType.WIREGUARD.name.lowercase(),
                settings = OutboundBean.OutSettingsBean(
                    secretKey = "",
                    peers = listOf(OutboundBean.OutSettingsBean.WireGuardBean())
                )
            )

        EConfigType.ANYTLS -> OutboundBean(
            protocol = configType.name.lowercase(),
            settings = OutboundBean.OutSettingsBean(),
            streamSettings = OutboundBean.StreamSettingsBean()
        )

        EConfigType.MASQUE -> OutboundBean(
            protocol = configType.name.lowercase(),
            settings = OutboundBean.OutSettingsBean(),
            streamSettings = OutboundBean.StreamSettingsBean()
        )


            EConfigType.HYSTERIA,
            EConfigType.HYSTERIA2 -> OutboundBean(
                protocol = EConfigType.HYSTERIA.name.lowercase(),
                settings = OutboundBean.OutSettingsBean(),
                streamSettings = OutboundBean.StreamSettingsBean()
            )

            else -> null
        }
    }

    // ── Per-protocol builders — implementations are identical to each *Fmt.toOutbound ──

    private fun toOutboundVmess(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.VMESS)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = serverPortOrNull(profileItem) ?: return null
            settings.id = profileItem.password.orEmpty()
            settings.security = profileItem.method
            settings.level = AppConfig.DEFAULT_LEVEL
        }

        val sni = outboundBean?.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean?.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun toOutboundVless(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.VLESS)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = serverPortOrNull(profileItem) ?: return null
            settings.id = profileItem.password.orEmpty()
            // VLESS requires an explicit encryption value; older manually saved profiles
            // and the manual editor's blank field must not make the core reject the config.
            settings.encryption = profileItem.method?.trim()?.takeIf { it.isNotEmpty() } ?: "none"
            settings.flow = profileItem.flow
            settings.level = AppConfig.DEFAULT_LEVEL
        }

        val sni = outboundBean?.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean?.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun toOutboundShadowsocks(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.SHADOWSOCKS)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = serverPortOrNull(profileItem) ?: return null
            settings.password = profileItem.password
            settings.method = profileItem.method
            settings.level = AppConfig.DEFAULT_LEVEL
        }

        val sni = outboundBean?.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean?.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun toOutboundTrojan(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.TROJAN)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = serverPortOrNull(profileItem) ?: return null
            settings.password = profileItem.password
            settings.flow = profileItem.flow
            settings.level = AppConfig.DEFAULT_LEVEL
        }

        val sni = outboundBean?.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean?.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun toOutboundSocks(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.SOCKS)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = serverPortOrNull(profileItem) ?: return null
            settings.level = AppConfig.DEFAULT_LEVEL
            if (profileItem.username.isNotNullEmpty()) {
                settings.user = profileItem.username.orEmpty()
                settings.pass = profileItem.password.orEmpty()
            }
        }

        return outboundBean
    }

    private fun toOutboundHttp(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.HTTP)

        outboundBean?.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = serverPortOrNull(profileItem) ?: return null
            settings.level = AppConfig.DEFAULT_LEVEL
            if (profileItem.username.isNotNullEmpty()) {
                settings.user = profileItem.username.orEmpty()
                settings.pass = profileItem.password.orEmpty()
            }
        }

        return outboundBean
    }

    /**
     * The WireGuard outbound.
     *
     * Three things the core needs that a profile may not carry:
     *  - the peer's allowed IPs: the device routes packets into the tunnel by
     *    them, so without a route it drops every packet it is handed;
     *  - a keep-alive: without it the peer's NAT mapping expires after a few
     *    minutes and the tunnel goes quiet — "it worked, then it didn't";
     *  - the gVisor TUN: the kernel TUN needs CAP_NET_ADMIN, which an
     *    unprivileged app does not have, and in root mode it would create a
     *    second TUN device fighting the app's own VPN interface.
     */
    private fun toOutboundWireguard(profileItem: ProfileItem): OutboundBean? =
        buildWireguardOutbound(
            profileItem = profileItem,
            ipv6Enabled = MmkvManager.decodeSettingsBool(AppConfig.PREF_IPV6_ENABLED) == true,
        )

    /**
     * The WireGuard outbound as the core receives it, without the settings the
     * app reads from its own storage — kept separate so it can be built and
     * checked without a device.
     */
    internal fun buildWireguardOutbound(profileItem: ProfileItem, ipv6Enabled: Boolean): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.WIREGUARD) ?: return null

        val server = profileItem.server?.trim().orEmpty()
        val port = profileItem.serverPort?.trim()?.toIntOrNull() ?: 0
        if (server.isEmpty() || port <= 0 || port > 65535) return null

        val rawAddresses = profileItem.localAddress
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.ifEmpty { null }
            ?: listOf(AppConfig.WIREGUARD_LOCAL_ADDRESS_V4)

        val addresses = if (ipv6Enabled) {
            rawAddresses
        } else {
            val ipv4Addresses = rawAddresses.filter { !it.contains(":") }
            ipv4Addresses.ifEmpty { listOf(AppConfig.WIREGUARD_LOCAL_ADDRESS_V4) }
        }

        outboundBean.settings?.let { wireguard ->
            wireguard.secretKey = profileItem.secretKey
            wireguard.address = addresses
            wireguard.mtu = profileItem.mtu?.takeIf { it > 0 }
            // The core accepts the reserved bytes only as an empty list or as
            // exactly three of them, so a value the user typed by hand that does
            // not fit is left out rather than handed over to be rejected.
            wireguard.reserved = reservedBytes(profileItem.reserved)
            wireguard.noKernelTun = true
            wireguard.peers?.firstOrNull()?.let { peer ->
                peer.publicKey = profileItem.publicKey.orEmpty()
                peer.preSharedKey = profileItem.preSharedKey?.nullIfBlank()
                peer.endpoint = Utils.getIpv6Address(server) + ":$port"
                peer.allowedIPs = allowedIps(ipv6Enabled)
                peer.keepAlive = keepAliveSeconds(profileItem)
            }
        }

        if (!profileItem.finalMask.isNullOrBlank()) {
            outboundBean.streamSettings = OutboundBean.StreamSettingsBean()
            outboundBean.streamSettings?.let {
                updateOutboundFinalMask(it, profileItem)
                it.network = null
            }
        }
        return outboundBean
    }

    /**
     * The routes the tunnel covers: everything, in IPv4 and — when the app runs
     * with IPv6 on — in IPv6 as well.
     */
    private fun allowedIps(ipv6Enabled: Boolean): List<String> =
        if (ipv6Enabled) listOf("0.0.0.0/0", "::/0") else listOf("0.0.0.0/0")

    /**
     * Seconds between keep-alive packets. The profile's own value wins, including
     * zero, which turns the keep-alive off; a profile that says nothing gets the
     * interval AmneziaVPN uses, because a peer behind NAT loses its mapping
     * after a few minutes of silence.
     */
    private fun keepAliveSeconds(profileItem: ProfileItem): Int {
        val parsed = profileItem.keepAlive?.trim()?.toIntOrNull()
        return when {
            parsed == null -> DEFAULT_KEEP_ALIVE
            parsed < 0 -> DEFAULT_KEEP_ALIVE
            parsed > 65535 -> DEFAULT_KEEP_ALIVE
            else -> parsed
        }
    }

    /**
     * The three reserved bytes, or nothing when the value is not three bytes.
     */
    private fun reservedBytes(reserved: String?): List<Int>? {
        val parts = reserved?.trim()?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?: return null
        if (parts.size != 3) return null
        val bytes = parts.map { it.toIntOrNull() ?: return null }
        if (bytes.any { it < 0 || it > 255 }) return null
        return bytes
    }

    /**
     * AmneziaWG uses the same wireguard outbound protocol as plain WireGuard,
     * but the bundled core is compiled against amneziawg-go, so the junk
     * packet parameters ride along on the peer. Kernel TUN is disabled:
     * the obfuscation only exists in the userspace AWG device.
     */
    private fun toOutboundAmneziawg(profileItem: ProfileItem): OutboundBean? =
        buildAmneziawgOutbound(
            profileItem = profileItem,
            ipv6Enabled = MmkvManager.decodeSettingsBool(AppConfig.PREF_IPV6_ENABLED) == true,
        )

    /**
     * The AmneziaWG outbound as the core receives it, without the settings the
     * app reads from its own storage.
     */
    internal fun buildAmneziawgOutbound(profileItem: ProfileItem, ipv6Enabled: Boolean): OutboundBean? {
        val outboundBean = buildWireguardOutbound(
            profileItem = profileItem,
            ipv6Enabled = ipv6Enabled,
        ) ?: return null

        fun parseJunkInt(value: String?): Int? {
            return value?.nullIfBlank()?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
        }

        fun parseJunkHeader(value: String?): List<Int>? {
            val list = value?.nullIfBlank()?.split(",")?.mapNotNull { it.trim().toIntOrNull() }
            return list?.takeIf { it.isNotEmpty() }
        }

        // Cloudflare WARP endpoints filter IPv6 handshakes; the v6 fallback
        // dial fails with "network is unreachable". Prefer IPv4 here and
        // drop v6 local addresses so the tunnel binds v4 only.
        // Profiles imported before the junk params existed (or with defaults)
        // carry none — apply AmneziaWG's standard obfuscation defaults at
        // connection time so old saved profiles work without re-import.
        // This must run before the values are copied onto the peer, otherwise
        // the defaults only take effect on a later rebuild.
        fun blank(v: String?) = v.isNullOrBlank()
        if (blank(profileItem.junkPacketCount) && blank(profileItem.junkPacketMinSize) &&
            blank(profileItem.junkPacketMaxSize) && blank(profileItem.initPacketJunkSize) &&
            blank(profileItem.responsePacketJunkSize) && blank(profileItem.initPacketJunkHeader) &&
            blank(profileItem.responsePacketJunkHeader) && blank(profileItem.cookiePacketJunkHeader) &&
            blank(profileItem.transportPacketJunkHeader)
        ) {
            profileItem.junkPacketCount = "4"
            profileItem.junkPacketMinSize = "40"
            profileItem.junkPacketMaxSize = "70"
            profileItem.initPacketJunkSize = "15"
            profileItem.responsePacketJunkSize = "20"
            profileItem.initPacketJunkHeader = "1"
            profileItem.responsePacketJunkHeader = "2"
            profileItem.cookiePacketJunkHeader = "3"
            profileItem.transportPacketJunkHeader = "4"
        }

        outboundBean.settings?.peers?.firstOrNull()?.let { peer ->
            peer.junkPacketCount = parseJunkInt(profileItem.junkPacketCount)
            peer.junkPacketMinSize = parseJunkInt(profileItem.junkPacketMinSize)
            peer.junkPacketMaxSize = parseJunkInt(profileItem.junkPacketMaxSize)
            peer.initPacketJunkSize = parseJunkInt(profileItem.initPacketJunkSize)
            peer.responsePacketJunkSize = parseJunkInt(profileItem.responsePacketJunkSize)
            peer.initPacketJunkHeader = parseJunkHeader(profileItem.initPacketJunkHeader)
            peer.responsePacketJunkHeader = parseJunkHeader(profileItem.responsePacketJunkHeader)
            peer.cookiePacketJunkHeader = parseJunkHeader(profileItem.cookiePacketJunkHeader)
            peer.transportPacketJunkHeader = parseJunkHeader(profileItem.transportPacketJunkHeader)
            // Mimic packets ride on the same peer object; the core lifts them back to
            // device level when it writes the UAPI. Left null when unset, so a plain
            // WireGuard or junk-only profile emits none of these keys.
            val mimics = MimicPackets.specs(profileItem.mimicPackets)
                .filter { MimicPackets.validate(it) == null }
            peer.mimicPacket1 = mimics.getOrNull(0)
            peer.mimicPacket2 = mimics.getOrNull(1)
            peer.mimicPacket3 = mimics.getOrNull(2)
            peer.mimicPacket4 = mimics.getOrNull(3)
            peer.mimicPacket5 = mimics.getOrNull(4)
        }
        // Kernel TUN cannot apply AmneziaWG junk packets — always use the
        // userspace (gVisor) TUN for AWG profiles.
        outboundBean.settings?.noKernelTun = true
        // The v6 addresses are dropped, so the IPv6 route has to go with them:
        // a route into a tunnel that carries no IPv6 address makes the device
        // drop what it is handed. The core's wireguard config has no
        // domain-strategy field, so the v4 preference is made here.
        val v4Addresses = outboundBean.settings?.address
            ?.let { list -> (list as? List<*>)?.filterIsInstance<String>()?.filter { !it.contains(":") } }
            ?.takeIf { it.isNotEmpty() }
        if (v4Addresses != null) {
            outboundBean.settings?.address = v4Addresses
            outboundBean.settings?.peers?.firstOrNull()?.allowedIPs = listOf("0.0.0.0/0")
        }
        return outboundBean
    }

    /**
     * AnyTLS outbound: password-based, always over TLS. The core's anytls
     * transport dialer performs session multiplexing and TLS wrapping.
     */
    private fun toOutboundAnytls(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.ANYTLS) ?: return null

        outboundBean.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = serverPortOrNull(profileItem) ?: return null
            settings.password = profileItem.password
        }

        // AnyTLS requires TLS; default the stream security accordingly.
        if (profileItem.security.isNullOrBlank()) {
            profileItem.security = AppConfig.TLS
        }

        // populateTransportSettings derives the transport from profileItem.network, so
        // it has to be set on the profile — assigning it to the stream settings first
        // was silently overwritten and left the anytls branch unreachable.
        profileItem.network = NetworkType.ANYTLS.type

        val sni = outboundBean.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    /**
     * MASQUE outbound (IETF CONNECT-IP, RFC 9484) over the masque transport.
     *
     * Always TLS: MASQUE carries a CONNECT-IP capsule over an HTTP/3 request, so
     * there is no plaintext mode. The transport's `path` supports the {target}
     * and {ipproto} variables and must start with "/".
     */
    private fun toOutboundMasque(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.MASQUE) ?: return null

        outboundBean.settings?.let { settings ->
            settings.address = getServerAddress(profileItem)
            settings.port = serverPortOrNull(profileItem) ?: return null
            settings.remoteDNS = profileItem.remoteDNS?.nullIfBlank()
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.takeIf { it.isNotEmpty() }
        }

        if (profileItem.security.isNullOrBlank()) {
            profileItem.security = AppConfig.TLS
        }
        profileItem.network = NetworkType.MASQUE.type

        val sni = outboundBean.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    /**
     * Aether / gateway profile.
     *
     * The tunnel is dialled by the aether core — a separate process that holds the WARP
     * identity and the scanned endpoint — so the outbound here is a SOCKS hop to that
     * process's loopback listener. Building a WireGuard or MASQUE outbound instead would
     * be wrong: the credentials live in the core, not in the profile.
     *
     * The hop can therefore only be the entry hop of a chain, since it reaches loopback
     * and nothing beyond it.
     */
    private fun toOutboundAether(profileItem: ProfileItem): OutboundBean? {
        // listenPort() applies the default when the profile names none; listenPortOf()
        // only reads what is there, so using it here would drop an unset profile.
        val port = AetherCoreManager.listenPort(profileItem)
        val outbound = createInitOutbound(EConfigType.SOCKS) ?: return null
        outbound.settings?.let { settings ->
            settings.address = AppConfig.LOOPBACK
            settings.port = port
            settings.level = AppConfig.DEFAULT_LEVEL
        }
        return outbound
    }

    /**
     * Mieru is dialled by its own client process, which serves a local SOCKS5, so the
     * outbound is a hop to that listener — the same shape as an Aether profile and for
     * the same reason: the credentials and the tunnel belong to that process.
     */
    private fun toOutboundMieru(profileItem: ProfileItem): OutboundBean? {
        val port = AetherFmt.listenPortOf(profileItem.mieruListenPort) ?: AppConfig.PORT_MIERU_SOCKS.toInt()
        val outbound = createInitOutbound(EConfigType.SOCKS) ?: return null
        outbound.settings?.let { settings ->
            settings.address = AppConfig.LOOPBACK
            settings.port = port
            settings.level = AppConfig.DEFAULT_LEVEL
        }
        return outbound
    }

    private fun toOutboundHysteria2(profileItem: ProfileItem): OutboundBean? {
        val outboundBean = createInitOutbound(EConfigType.HYSTERIA2) ?: return null
        profileItem.network = NetworkType.HYSTERIA.type
        profileItem.alpn = "h3"
        // Hysteria2 always runs over TLS. Profiles restored from older storage or a
        // link with security=none still need the TLS block the core requires.
        profileItem.security = AppConfig.TLS

        outboundBean.settings?.let { server ->
            server.address = getServerAddress(profileItem)
            server.port = serverPortOrNull(profileItem) ?: return null
            server.version = 2
        }

        val sni = outboundBean.streamSettings?.let {
            populateTransportSettings(it, profileItem)
        }

        outboundBean.streamSettings?.let {
            populateTlsSettings(it, profileItem, sni)
        }

        return outboundBean
    }

    private fun createTcpHttpRequest(
        host: String?,
        path: String?
    ): OutboundBean.StreamSettingsBean.TcpSettingsBean.HeaderBean.RequestBean {
        val requestString =
            """{"version":"1.1","method":"GET","headers":{"User-Agent":["Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.6478.122 Mobile Safari/537.36"],"Accept-Encoding":["gzip, deflate"],"Connection":["keep-alive"],"Pragma":"no-cache"}}"""
        val request = JsonUtil.fromJson(
            requestString,
            OutboundBean.StreamSettingsBean.TcpSettingsBean.HeaderBean.RequestBean::class.java
        ) ?: OutboundBean.StreamSettingsBean.TcpSettingsBean.HeaderBean.RequestBean()

        val parsedHost = host.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
        request.headers.Host = parsedHost.ifEmpty { null }
        request.path = path.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("/") }
        return request
    }

    /**
     * Configures transport settings for an outbound connection.
     *
     * Sets up protocol-specific transport options based on the profile settings.
     *
     * @param streamSettings The stream settings to configure
     * @param profileItem The profile containing transport configuration
     * @return The Server Name Indication (SNI) value to use, or null if not applicable
     */
    fun populateTransportSettings(streamSettings: OutboundBean.StreamSettingsBean, profileItem: ProfileItem): String? {
        val transport = profileItem.network.orEmpty()
        val headerType = profileItem.headerType
        val host = profileItem.host
        val path = profileItem.path
        val seed = profileItem.seed
//        val quicSecurity = profileItem.quicSecurity
//        val key = profileItem.quicKey
        val mode = profileItem.mode
        val serviceName = profileItem.serviceName
        val authority = profileItem.authority
        val xhttpMode = profileItem.xhttpMode
        val xhttpExtra = profileItem.xhttpExtra
        val finalMask = profileItem.finalMask
        var sni: String? = null
        streamSettings.network = transport.ifEmpty { NetworkType.TCP.type }
        when (streamSettings.network) {
            NetworkType.TCP.type -> {
                val tcpSetting = OutboundBean.StreamSettingsBean.TcpSettingsBean()
                if (headerType == AppConfig.HEADER_TYPE_HTTP) {
                    tcpSetting.header.type = AppConfig.HEADER_TYPE_HTTP
                    val requestObj = createTcpHttpRequest(host, path)
                    tcpSetting.header.request = requestObj
                    sni = requestObj.headers.Host?.getOrNull(0)
                } else {
                    tcpSetting.header.type = "none"
                    sni = host
                }
                streamSettings.tcpSettings = tcpSetting
            }

            NetworkType.KCP.type -> {
                val kcpSetting = OutboundBean.StreamSettingsBean.KcpSettingsBean()
                profileItem.kcpMtu?.let { kcpSetting.mtu = it }
                profileItem.kcpTti?.let { kcpSetting.tti = it }
                streamSettings.kcpSettings = kcpSetting
                val udpMaskList =
                    mutableListOf<OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean>()
                if (!headerType.isNullOrEmpty() && headerType != "none") {
                    val kcpHeaderType = when {
                        headerType == "wechat-video" -> "wechat"
                        else -> headerType
                    }
                    udpMaskList.add(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                            type = "mkcp-legacy",
                            settings =
                                OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                                    header = kcpHeaderType,
                                    value = if (headerType == "dns" && !host.isNullOrEmpty()) {
                                        host
                                    } else {
                                        null
                                    }
                                )
                        )
                    )
                }
                if (seed.isNullOrEmpty()) {
                    udpMaskList.add(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                            type = "mkcp-legacy"
                        )
                    )
                } else {
                    udpMaskList.add(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                            type = "mkcp-legacy",
                            settings = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                                value = seed
                            )
                        )
                    )
                }
                udpMaskList.reverse()
                streamSettings.finalmask = OutboundBean.StreamSettingsBean.FinalMaskBean(
                    udp = udpMaskList.toList()
                )
            }

            NetworkType.WS.type -> {
                val wssetting = OutboundBean.StreamSettingsBean.WsSettingsBean()
                wssetting.host = host.orEmpty()
                sni = host
                wssetting.path = path ?: "/"
                streamSettings.wsSettings = wssetting
            }

            NetworkType.HTTP_UPGRADE.type -> {
                val httpupgradeSetting = OutboundBean.StreamSettingsBean.HttpupgradeSettingsBean()
                httpupgradeSetting.host = host.orEmpty()
                sni = host
                httpupgradeSetting.path = path ?: "/"
                streamSettings.httpupgradeSettings = httpupgradeSetting
            }

            NetworkType.XHTTP.type -> {
                val xhttpSetting = OutboundBean.StreamSettingsBean.XhttpSettingsBean()
                xhttpSetting.host = host.orEmpty()
                sni = host
                xhttpSetting.path = path ?: "/"
                xhttpSetting.mode = xhttpMode
                xhttpSetting.extra = JsonUtil.parseString(xhttpExtra)
                streamSettings.xhttpSettings = xhttpSetting
            }

            NetworkType.H2.type, NetworkType.HTTP.type -> {
                streamSettings.network = NetworkType.H2.type
                val h2Setting = OutboundBean.StreamSettingsBean.HttpSettingsBean()
                h2Setting.host = host.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
                sni = h2Setting.host.getOrNull(0)
                h2Setting.path = path ?: "/"
                streamSettings.httpSettings = h2Setting
            }

//                    "quic" -> {
//                        val quicsetting = QuicSettingBean()
//                        quicsetting.security = quicSecurity ?: "none"
//                        quicsetting.key = key.orEmpty()
//                        quicsetting.header.type = headerType ?: "none"
//                        quicSettings = quicsetting
//                    }

            NetworkType.GRPC.type -> {
                val grpcSetting = OutboundBean.StreamSettingsBean.GrpcSettingsBean()
                grpcSetting.multiMode = mode == "multi"
                grpcSetting.serviceName = serviceName.orEmpty()
                grpcSetting.authority = authority.orEmpty()
                grpcSetting.idle_timeout = 60
                grpcSetting.health_check_timeout = 20
                sni = authority
                streamSettings.grpcSettings = grpcSetting
            }

            NetworkType.HYSTERIA.type -> {
                val hysteriaSetting = OutboundBean.StreamSettingsBean.HysteriaSettingsBean(
                    version = 2,
                    auth = profileItem.password.orEmpty(),
                )
                val quicParams = OutboundBean.StreamSettingsBean.FinalMaskBean.QuicParamsBean(
                    brutalUp = profileItem.bandwidthUp?.nullIfBlank(),
                    brutalDown = profileItem.bandwidthDown?.nullIfBlank(),
                )
                quicParams.congestion = if (quicParams.brutalUp != null || quicParams.brutalDown != null) "brutal" else null
                if (profileItem.portHopping.isNotNullEmpty()) {
                    val rawInterval = profileItem.portHoppingInterval?.trim().nullIfBlank()
                    val interval = if (rawInterval == null) {
                        "30"
                    } else {
                        val singleValue = rawInterval.toIntOrNull()
                        if (singleValue != null) {
                            if (singleValue < 5) {
                                "30"
                            } else {
                                rawInterval
                            }
                        } else {
                            val parts = rawInterval.split('-')
                            if (parts.size == 2) {
                                val start = parts[0].trim().toIntOrNull()
                                val end = parts[1].trim().toIntOrNull()
                                if (start != null && end != null) {
                                    val minStart = maxOf(5, start)
                                    val minEnd = maxOf(minStart, end)
                                    "$minStart-$minEnd"
                                } else {
                                    "30"
                                }
                            } else {
                                "30"
                            }
                        }
                    }
                    quicParams.udpHop = OutboundBean.StreamSettingsBean.FinalMaskBean.QuicParamsBean.UdpHopBean(
                        ports = profileItem.portHopping,
                        interval = interval
                    )
                }
                val finalmask = OutboundBean.StreamSettingsBean.FinalMaskBean(
                    quicParams = quicParams
                )
                if (profileItem.obfsPassword.isNotNullEmpty() && !profileItem.obfs.equals("none", ignoreCase = true)) {
                    val packetSize = if (profileItem.isGeckoObfs()) {
                        val min = profileItem.minPacketSize?.toIntOrNull() ?: 512
                        val max = profileItem.maxPacketSize?.toIntOrNull() ?: 1200
                        "$min-$max"
                    } else {
                        null
                    }
                    finalmask.udp = listOf(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                            type = "salamander",
                            settings = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                                password = profileItem.obfsPassword.orEmpty(),
                                packetSize = packetSize
                            )
                        )
                    )
                }
                streamSettings.hysteriaSettings = hysteriaSetting
                streamSettings.finalmask = finalmask
            }

            NetworkType.ANYTLS.type -> {
                // The anytls transport dials TLS directly and authenticates
                // with the password carried in anytlsSettings.
                streamSettings.anytlsSettings = OutboundBean.StreamSettingsBean.AnytlsSettingsBean(
                    password = profileItem.password
                )
                sni = profileItem.sni ?: host
            }

            NetworkType.MASQUE.type -> {
                // path defaults server-side; host is the CONNECT authority and is
                // optional. The core rejects a path that does not start with "/"
                // or still contains braces after variable substitution.
                val masquePath = path?.takeIf { it.isNotBlank() }
                    ?.let { if (it.startsWith("/")) it else "/$it" }
                streamSettings.masqueSettings = OutboundBean.StreamSettingsBean.MasqueSettingsBean(
                    host = host?.takeIf { it.isNotBlank() },
                    path = masquePath,
                    headers = emptyMap()
                )
                sni = profileItem.sni ?: host
            }

            NetworkType.XDRIVE.type -> {
                // Every key is optional; the core supplies its own defaults, and any
                // key we do not model can be supplied verbatim through xdriveExtra.
                val extra = profileItem.xdriveExtra?.nullIfBlank()?.let { JsonUtil.parseString(it) }
                val secrets = profileItem.xdriveSecrets?.nullIfBlank()
                    ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
                streamSettings.xdriveSettings = OutboundBean.StreamSettingsBean.XdriveSettingsBean(
                    remoteFolder = profileItem.xdriveRemoteFolder?.nullIfBlank(),
                    service = profileItem.xdriveService?.nullIfBlank(),
                    secrets = secrets,
                    template = extra
                )
            }
        }
        finalMask?.let {
            val parsedFinalMask = JsonUtil.parseString(finalMask)
            if (parsedFinalMask != null) {
                streamSettings.finalmask = parsedFinalMask
            } else {
                LogUtil.w("XrayConfigManager", "Invalid finalMask JSON, keeping previously generated finalmask")
            }
        }
        return sni
    }

    /**
     * Configures TLS or REALITY security settings for an outbound connection.
     *
     * Sets up security-related parameters like certificates, fingerprints, and SNI.
     *
     * @param streamSettings The stream settings to configure
     * @param profileItem The profile containing security configuration
     * @param sniExt An external SNI value to use if the profile doesn't specify one
     */
    fun populateTlsSettings(streamSettings: OutboundBean.StreamSettingsBean, profileItem: ProfileItem, sniExt: String?) {
        val streamSecurity = profileItem.security.orEmpty()
        val allowInsecure = profileItem.insecure == true && profileItem.pinnedCA256.isNullOrEmpty()
        val sni = if (profileItem.sni.isNullOrEmpty()) {
            when {
                sniExt.isNotNullEmpty() && Utils.isDomainName(sniExt) -> sniExt
                profileItem.server.isNotNullEmpty() && Utils.isDomainName(profileItem.server) -> profileItem.server
                else -> sniExt
            }
        } else {
            profileItem.sni
        }

        streamSettings.security = streamSecurity.nullIfBlank()
        if (streamSettings.security == null) return
        val tlsSetting = OutboundBean.StreamSettingsBean.TlsSettingsBean(
            allowInsecure = allowInsecure,
            serverName = sni.nullIfBlank(),
            fingerprint = profileItem.fingerPrint.nullIfBlank(),
            alpn = profileItem.alpn?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.takeIf { !it.isNullOrEmpty() },
            cipherSuites = profileItem.cipherSuites.nullIfBlank(),
            echConfigList = profileItem.echConfigList.nullIfBlank(),
            verifyPeerCertByName = profileItem.verifyPeerCertByName.nullIfBlank(),
            pinnedPeerCertSha256 = profileItem.pinnedCA256.nullIfBlank(),
            publicKey = profileItem.publicKey.nullIfBlank(),
            shortId = profileItem.shortId.nullIfBlank(),
            spiderX = profileItem.spiderX.nullIfBlank(),
            mldsa65Verify = profileItem.mldsa65Verify.nullIfBlank(),
        )
        if (streamSettings.security == AppConfig.TLS) {
            streamSettings.tlsSettings = tlsSetting
            streamSettings.realitySettings = null
            // The ECH config query goes through the profile's ECH outbound, which
            // EchOutbound.serialize checks, points echSockopt at and appends after every other outbound
            tlsSetting.echOutbound = profileItem.echOutbound.nullIfBlank()
        } else if (streamSettings.security == AppConfig.REALITY) {
            streamSettings.tlsSettings = null
            streamSettings.realitySettings = tlsSetting
        }

        if (profileItem.finalMask.isNullOrEmpty()) {
            updateOutboundFragment(streamSettings)
        }
    }

    /**
     * Updates the outbound with fragment settings for traffic optimization.
     *
     * Configures packet fragmentation for TLS and REALITY protocols if enabled.
     *
     * @param streamSettings The streamSettings object to be modified
     * @return true if fragment configuration was successful, false otherwise
     */
    private fun updateOutboundFragment(streamSettings: OutboundBean.StreamSettingsBean): Boolean {
        try {
            if (MmkvManager.decodeSettingsBool(AppConfig.PREF_FRAGMENT_ENABLED, false) == false) {
                return true
            }
            if (streamSettings.security != AppConfig.TLS
                && streamSettings.security != AppConfig.REALITY
            ) {
                return true
            }
            if (streamSettings.sockopt?.dialerProxy.isNotNullEmpty()) {
                return true
            }

            var packets =
                MmkvManager.decodeSettingsString(AppConfig.PREF_FRAGMENT_PACKETS) ?: "tlshello"
            if (streamSettings.security == AppConfig.REALITY
                && packets == "tlshello"
            ) {
                packets = "1-3"
            }

            val fragmentMask = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                type = "fragment",
                settings = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                    packets = packets,
                    length = MmkvManager.decodeSettingsString(AppConfig.PREF_FRAGMENT_LENGTH)
                        ?: "50-100",
                    delay = MmkvManager.decodeSettingsString(AppConfig.PREF_FRAGMENT_INTERVAL)
                        ?: "10-20",
                    maxSplit = MmkvManager.decodeSettingsString(AppConfig.PREF_FRAGMENT_MAXSPLIT)
                        ?: "10"
                )
            )
            val noiseMask = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean(
                type = "noise",
                settings = OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean(
                    noise = listOf(
                        OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean.MaskSettingsBean.NoiseMaskBean(
                            rand = "10-20",
                            delay = "10-16",
                        )
                    )
                )
            )

            val finalMaskObj = streamSettings.finalmask?.let { existingFinalMask ->
                JsonUtil.parseString(JsonUtil.toJson(existingFinalMask))
            } ?: JsonObject()

            fun appendMask(scope: String, mask: OutboundBean.StreamSettingsBean.FinalMaskBean.MaskBean) {
                val current = finalMaskObj.get(scope)
                if (current != null && current.isJsonArray && current.asJsonArray.size() > 0) {
                    return
                }

                val newArray = JsonArray()
                newArray.add(JsonUtil.parseString(JsonUtil.toJson(mask)))

                if (current != null && current.isJsonArray) {
                    current.asJsonArray.forEach { newArray.add(it) }
                }
                finalMaskObj.add(scope, newArray)
            }

            appendMask("tcp", fragmentMask)
            appendMask("udp", noiseMask)
            streamSettings.finalmask = finalMaskObj
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to update outbound fragment", e)
            return false
        }
        return true
    }

    /**
     * Parses the profile's port, or null when it is absent or not a valid port.
     *
     * A bad port must skip only this profile — the convertProfile2Outbound callers
     * guard against a null return but not against a thrown NumberFormatException,
     * so letting one escape would abort the whole config build and take every other
     * server down with it.
     */
    private fun serverPortOrNull(profileItem: ProfileItem): Int? {
        return profileItem.serverPort?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }
    }

    private fun getServerAddress(profileItem: ProfileItem): String {
        if (Utils.isPureIpAddress(profileItem.server.orEmpty())) {
            return profileItem.server.orEmpty()
        }

        val domain = HttpUtil.toIdnDomain(profileItem.server.orEmpty())
        if (MmkvManager.decodeSettingsString(AppConfig.PREF_OUTBOUND_DOMAIN_RESOLVE_METHOD, "1") != "2") {
            return domain
        }
        //Resolve and replace domain
        val resolved = DnsBootstrap.resolveHost(domain, MmkvManager.decodeSettingsBool(AppConfig.PREF_PREFER_IPV6))
        val resolvedIps = resolved.ips
        if (resolvedIps.isEmpty()) {
            LogUtil.w(
                AppConfig.TAG,
                "Bootstrap resolution failed for proxy host $domain (${resolved.source}: ${resolved.detail})"
            )
            return domain
        }
        val logLine = "Resolved proxy host $domain via ${resolved.source}" +
            (resolved.provider?.let { " provider=$it" } ?: "") + ": ${resolvedIps.joinToString()}"
        if (resolved.source == DnsBootstrap.Source.SYSTEM) {
            LogUtil.w(AppConfig.TAG, logLine)
        } else {
            LogUtil.i(AppConfig.TAG, logLine)
        }
        return resolvedIps.first()
    }

    fun updateOutboundFinalMask(streamSettings: OutboundBean.StreamSettingsBean, profileItem: ProfileItem) {
        val finalMask = profileItem.finalMask
        finalMask?.let {
            val parsedFinalMask = JsonUtil.parseString(profileItem.finalMask)
            if (parsedFinalMask != null) {
                streamSettings.finalmask = parsedFinalMask
            } else {
                LogUtil.w("XrayConfigManager", "Invalid finalMask JSON, keeping previously generated finalmask")
            }
        }
    }
}
