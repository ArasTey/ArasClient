package com.aras.client.fmt

import com.aras.client.AppConfig
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.NetworkType
import com.aras.client.extension.nullIfBlank
import com.aras.client.util.HttpUtil
import com.aras.client.util.Utils
import java.net.URI

open class FmtBase {
    /**
     * Converts a ProfileItem object to a URI string.
     *
     * @param config the ProfileItem object to convert
     * @param userInfo the user information to include in the URI
     * @param dicQuery the query parameters to include in the URI
     * @return the converted URI string
     */
    fun toUri(config: ProfileItem, userInfo: String?, dicQuery: HashMap<String, String>?): String {
        val query = if (dicQuery != null)
            "?" + dicQuery.toList().joinToString(
                separator = "&",
                transform = { it.first + "=" + Utils.encodeURIComponent(it.second) })
        else ""

        val url = String.format(
            "%s@%s:%s",
            Utils.encodeURIComponent(userInfo ?: ""),
            Utils.getIpv6Address(HttpUtil.toIdnDomain(config.server.orEmpty())),
            config.serverPort
        )

        return "${url}${query}#${Utils.encodeURIComponent(config.remarks)}"
    }

    /**
     * Extracts query parameters from a URI.
     *
     * @param uri the URI to extract query parameters from
     * @return a map of query parameters
     */
    fun getQueryParam(uri: URI): Map<String, String> {
        val rawQuery = uri.rawQuery
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        return rawQuery.split("&")
            .filter { it.isNotEmpty() }
            .associate { part ->
                val separator = part.indexOf('=')
                if (separator < 0) {
                    // A bare flag such as `?insecure` is still a parameter with an empty value.
                    part to ""
                } else {
                    // Keep every '=' after the first in the value: base64 / ECH values end in padding.
                    part.substring(0, separator) to
                        Utils.decodeURIComponent(part.substring(separator + 1))
                }
            }
    }

    /**
     * Splits an endpoint into its host and its port.
     *
     * An IPv6 endpoint is written with brackets — "[2001:db8::1]:51820" — and
     * splitting it on the first colon cuts the address in half, which left the
     * profile with a host of "[2001" and a port of "db8::1]:51820". The port is
     * taken from the last colon, so a host without one is left whole.
     */
    fun parseEndpoint(endpoint: String?): Pair<String, String> {
        val value = endpoint?.trim().orEmpty()
        if (value.isEmpty()) return "" to ""
        if (value.startsWith("[")) {
            val closing = value.indexOf(']')
            if (closing > 1) {
                val host = value.substring(1, closing)
                val port = value.substring(closing + 1).removePrefix(":")
                return host to port
            }
        }
        val separator = value.lastIndexOf(':')
        if (separator <= 0 || separator == value.length - 1) return value to ""
        return value.substring(0, separator) to value.substring(separator + 1)
    }

    /**
     * Populates a ProfileItem object with values from query parameters.
     *
     * @param config the ProfileItem object to populate
     * @param queryParam the query parameters to use for populating the ProfileItem
     */
    fun getItemFormQuery(config: ProfileItem, queryParam: Map<String, String>) {
        config.network = queryParam["type"] ?: NetworkType.TCP.type
        config.headerType = queryParam["headerType"]
        config.host = queryParam["host"]
        config.path = queryParam["path"]

        config.seed = queryParam["seed"]
        config.kcpMtu = queryParam["mtu"]?.toIntOrNull()
        config.kcpTti = queryParam["tti"]?.toIntOrNull()
        config.quicSecurity = queryParam["quicSecurity"]
        config.quicKey = queryParam["key"]
        config.mode = queryParam["mode"]
        config.serviceName = queryParam["serviceName"]
        config.authority = queryParam["authority"]
        config.xhttpMode = queryParam["mode"]
        config.xhttpExtra = queryParam["extra"]
        config.finalMask = queryParam["fm"]
        config.dialMode = queryParam["dialMode"]

        config.xdriveService = queryParam["xdriveService"]
        config.xdriveRemoteFolder = queryParam["xdriveFolder"]
        config.xdriveSecrets = queryParam["xdriveSecrets"]
        config.xdriveExtra = queryParam["xdriveExtra"]

        config.security = queryParam["security"]
        if (config.security != AppConfig.TLS && config.security != AppConfig.REALITY) {
            config.security = null
        }
        // Support multiple possible query keys for allowInsecure like the C# implementation
        val allowInsecureKeys = arrayOf("insecure", "allowInsecure", "allow_insecure")
        config.insecure = allowInsecureKeys.any { key ->
            when (queryParam[key]?.lowercase()) {
                "1", "true", "yes" -> true
                else -> false
            }
        }
        config.sni = queryParam["sni"]
        config.fingerPrint = queryParam["fp"]
        config.alpn = queryParam["alpn"]
        config.cipherSuites = queryParam["cs"]
        config.echConfigList = queryParam["ech"]
        config.echOutbound = queryParam["echOutbound"]
        config.verifyPeerCertByName = queryParam["vcn"]
        config.pinnedCA256 = queryParam["pcs"]
        config.publicKey = queryParam["pbk"]
        config.shortId = queryParam["sid"]
        config.spiderX = queryParam["spx"]
        config.mldsa65Verify = queryParam["pqv"]
        config.flow = queryParam["flow"]
    }

    /**
     * Creates a map of query parameters from a ProfileItem object.
     *
     * @param config the ProfileItem object to create query parameters from
     * @return a map of query parameters
     */
    fun getQueryDic(config: ProfileItem): HashMap<String, String> {
        val dicQuery = HashMap<String, String>()
        dicQuery["security"] = config.security?.ifEmpty { "none" }.orEmpty()
        config.sni?.nullIfBlank()?.let { dicQuery["sni"] = it }
        config.alpn?.nullIfBlank()?.let { dicQuery["alpn"] = it }
        config.cipherSuites?.nullIfBlank()?.let { dicQuery["cs"] = it }
        config.echConfigList?.nullIfBlank()?.let { dicQuery["ech"] = it }
        config.echOutbound?.nullIfBlank()?.let { dicQuery["echOutbound"] = it }
        config.verifyPeerCertByName?.nullIfBlank()?.let { dicQuery["vcn"] = it }
        config.pinnedCA256?.nullIfBlank()?.let { dicQuery["pcs"] = it }
        config.fingerPrint?.nullIfBlank()?.let { dicQuery["fp"] = it }
        config.publicKey?.nullIfBlank()?.let { dicQuery["pbk"] = it }
        config.shortId?.nullIfBlank()?.let { dicQuery["sid"] = it }
        config.spiderX?.nullIfBlank()?.let { dicQuery["spx"] = it }
        config.mldsa65Verify?.nullIfBlank()?.let { dicQuery["pqv"] = it }
        config.flow?.nullIfBlank()?.let { dicQuery["flow"] = it }
        config.finalMask?.nullIfBlank()?.let { dicQuery["fm"] = it }
        config.dialMode?.nullIfBlank()?.let { dicQuery["dialMode"] = it }
        config.kcpMtu?.let { dicQuery["mtu"] = it.toString() }
        config.kcpTti?.let { dicQuery["tti"] = it.toString() }
        // Add two keys for compatibility: "insecure" and "allowInsecure"
        if (config.security == AppConfig.TLS) {
            val insecureFlag = if (config.insecure == true) "1" else "0"
            dicQuery["insecure"] = insecureFlag
            dicQuery["allowInsecure"] = insecureFlag
        }

        val networkType = NetworkType.fromString(config.network)
        dicQuery["type"] = networkType.type

        when (networkType) {
            NetworkType.TCP -> {
                dicQuery["headerType"] = config.headerType?.ifEmpty { "none" }.orEmpty()
                config.host?.nullIfBlank()?.let { dicQuery["host"] = it }
            }

            NetworkType.KCP -> {
                dicQuery["headerType"] = config.headerType?.ifEmpty { "none" }.orEmpty()
                config.seed?.nullIfBlank()?.let { dicQuery["seed"] = it }
            }

            NetworkType.WS, NetworkType.HTTP_UPGRADE -> {
                config.host?.nullIfBlank()?.let { dicQuery["host"] = it }
                config.path?.nullIfBlank()?.let { dicQuery["path"] = it }
            }

            NetworkType.XHTTP -> {
                config.host?.nullIfBlank()?.let { dicQuery["host"] = it }
                config.path?.nullIfBlank()?.let { dicQuery["path"] = it }
                config.xhttpMode?.nullIfBlank()?.let { dicQuery["mode"] = it }
                config.xhttpExtra?.nullIfBlank()?.let { dicQuery["extra"] = it }
            }

            NetworkType.HTTP, NetworkType.H2 -> {
                dicQuery["type"] = "http"
                config.host?.nullIfBlank()?.let { dicQuery["host"] = it }
                config.path?.nullIfBlank()?.let { dicQuery["path"] = it }
            }

//            NetworkType.QUIC -> {
//                dicQuery["headerType"] = config.headerType?.ifEmpty { "none" }.orEmpty()
//                config.quicSecurity?.nullIfBlank()?.let { dicQuery["quicSecurity"] = it }
//                config.quicKey?.nullIfBlank()?.let { dicQuery["key"] = it }
//            }

            NetworkType.GRPC -> {
                config.mode?.nullIfBlank()?.let { dicQuery["mode"] = it }
                config.authority?.nullIfBlank()?.let { dicQuery["authority"] = it }
                config.serviceName?.nullIfBlank()?.let { dicQuery["serviceName"] = it }
            }

            NetworkType.MASQUE -> {
                config.host?.nullIfBlank()?.let { dicQuery["host"] = it }
                config.path?.nullIfBlank()?.let { dicQuery["path"] = it }
            }

            NetworkType.XDRIVE -> {
                config.xdriveService?.nullIfBlank()?.let { dicQuery["xdriveService"] = it }
                config.xdriveRemoteFolder?.nullIfBlank()?.let { dicQuery["xdriveFolder"] = it }
                config.xdriveSecrets?.nullIfBlank()?.let { dicQuery["xdriveSecrets"] = it }
                config.xdriveExtra?.nullIfBlank()?.let { dicQuery["xdriveExtra"] = it }
            }

            else -> {}
        }

        return dicQuery
    }
}
