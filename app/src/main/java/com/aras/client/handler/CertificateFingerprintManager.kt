package com.aras.client.handler

import com.aras.client.AppConfig
import com.aras.client.dto.CertSha256Request
import com.aras.client.dto.CertSha256Result
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.EConfigType
import com.aras.client.util.DnsBootstrap
import com.aras.client.util.JsonUtil
import com.aras.client.util.LogUtil
import com.aras.client.core.ArasCore
import com.aras.client.util.Utils

object CertificateFingerprintManager {
    private const val TIMEOUT_MS = 5000L

    fun fetchForManualFill(profile: ProfileItem): String? {
        val request = buildRequest(profile) ?: return null
        // MASQUE, like Hysteria2, presents its certificate over HTTP/3, so the
        // QUIC fetcher is the one that can actually complete the handshake.
        val overQuic = profile.configType == EConfigType.HYSTERIA2 ||
            profile.configType == EConfigType.MASQUE
        val result = if (overQuic) {
            fetch("quic", request) { ArasCore.fetchQuicCertSha256(it) }
        } else {
            fetch("tls", request) { ArasCore.fetchTlsCertSha256(it) }
        }

        return result
            ?.takeIf { it.error.isBlank() }
            ?.sha256
            ?.takeIf { it.isNotBlank() }
    }

    private fun buildRequest(profile: ProfileItem): CertSha256Request? {
        if (!isFetchable(profile)) return null

        val server = profile.server?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val port = profile.serverPort?.toIntOrNull()?.takeIf { it > 0 } ?: AppConfig.DEFAULT_PORT

        return CertSha256Request(
            address = resolveDialAddress(server),
            port = port,
            serverName = inferServerName(profile),
            timeoutMs = TIMEOUT_MS,
        )
    }

    private fun isFetchable(profile: ProfileItem): Boolean {
        return profile.configType == EConfigType.HYSTERIA2 || profile.security == AppConfig.TLS
    }

    private fun fetch(
        type: String,
        request: CertSha256Request,
        fetcher: (String) -> String,
    ): CertSha256Result? {
        return try {
            JsonUtil.fromJsonSafe(fetcher(JsonUtil.toJson(request)), CertSha256Result::class.java)
        } catch (e: UnsatisfiedLinkError) {
            LogUtil.e(AppConfig.TAG, "Fetch $type cert SHA-256 API unavailable", e)
            null
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Fetch $type cert SHA-256 failed", e)
            null
        }
    }

    private fun resolveDialAddress(server: String): String {
        if (Utils.isPureIpAddress(server) || !Utils.isDomainName(server)) return server

        val preferIpv6 = MmkvManager.decodeSettingsBool(AppConfig.PREF_PREFER_IPV6)
        val resolved = DnsBootstrap.resolveHost(server, preferIpv6)
        val first = resolved.ips.firstOrNull()?.takeIf { it.isNotBlank() }
        if (first != null) {
            val logLine = "Resolved fingerprint host $server via ${resolved.source}" +
                (resolved.provider?.let { " provider=$it" } ?: "") + ": ${resolved.ips.joinToString()}"
            if (resolved.source == DnsBootstrap.Source.SYSTEM) {
                LogUtil.w(AppConfig.TAG, logLine)
            } else {
                LogUtil.i(AppConfig.TAG, logLine)
            }
        }
        return first ?: server
    }

    private fun inferServerName(profile: ProfileItem): String? {
        val sni = profile.sni?.takeIf { it.isNotBlank() }
        return sni?.takeUnless { Utils.isPureIpAddress(it) }
    }
}
