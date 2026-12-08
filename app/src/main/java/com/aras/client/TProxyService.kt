package com.aras.client

import android.content.Context
import android.os.ParcelFileDescriptor
import com.aras.client.AppConfig
import com.aras.client.contracts.Tun2SocksControl
import com.aras.client.handler.MmkvManager
import com.aras.client.handler.SettingsManager
import com.aras.client.util.LogUtil
import java.io.File

/**
 * Manages the tun2socks process that handles VPN traffic
 */
class TProxyService(
    private val context: Context,
    private val vpnInterface: ParcelFileDescriptor,
    private val isRunningProvider: () -> Boolean,
    private val restartCallback: () -> Unit
) : Tun2SocksControl {
    companion object {
        /**
         * Loading happens on the first start/stop call, not in a class initializer:
         * an initializer failure (UnsatisfiedLinkError on an ABI whose binary the
         * linker rejects) is an Error that the caller could not catch, and it took
         * down the whole daemon with the VPN interface already established.
         */
        @Volatile
        private var nativeLoaded = false

        @Volatile
        private var loadFailure: Throwable? = null

        @Synchronized
        private fun ensureNativeLoaded(): Boolean {
            if (nativeLoaded) return true
            loadFailure?.let { return false }
            return try {
                System.loadLibrary("hev-socks5-tunnel")
                nativeLoaded = true
                true
            } catch (t: Throwable) {
                loadFailure = t
                LogUtil.e(AppConfig.TAG, "hev-socks5-tunnel could not be loaded", t)
                false
            }
        }

        @JvmStatic
        @Suppress("FunctionName")
        private external fun TProxyStartService(configPath: String, fd: Int): Boolean

        @JvmStatic
        @Suppress("FunctionName")
        private external fun TProxyStopService(): Boolean

        @JvmStatic
        @Suppress("FunctionName")
        private external fun TProxyIsRunning(): Boolean

        @JvmStatic
        @Suppress("FunctionName")
        private external fun TProxyGetStats(): LongArray?
    }

    /**
     * Starts the tun2socks process with the appropriate parameters.
     *
     * @return true only when the native tunnel accepted the config and the VPN fd; a
     * missing/incompatible native library or a native refusal is a real start failure.
     */
    override fun startTun2Socks(): Boolean {
        if (!ensureNativeLoaded()) {
            LogUtil.e(
                AppConfig.TAG,
                "hev-socks5-tunnel is unavailable on this device: ${loadFailure?.message}",
            )
            return false
        }

        val configContent = buildConfig()
        val configFile = File(context.filesDir, "hev-socks5-tunnel.yaml").apply {
            writeText(configContent)
        }
        LogUtil.d(AppConfig.TAG, "HevSocks5Tunnel Config content:\n$configContent")

        return try {
            val started = TProxyStartService(configFile.absolutePath, vpnInterface.fd)
            if (!started) {
                LogUtil.e(AppConfig.TAG, "hev-socks5-tunnel refused to start")
            }
            started
        } catch (t: Throwable) {
            LogUtil.e(AppConfig.TAG, "HevSocks5Tunnel exception: ${t.message}", t)
            false
        }
    }

    private fun buildConfig(): String {
        val socksPort = SettingsManager.getSocksPort()
        val socksUsername = SettingsManager.getSocksUsername()
        val socksPassword = SettingsManager.getSocksPassword()
        val vpnConfig = SettingsManager.getCurrentVpnInterfaceAddressConfig()
        val escapedSocksUsername = socksUsername?.replace("'", "''")
        val escapedSocksPassword = socksPassword?.replace("'", "''")
        return buildString {
            appendLine("tunnel:")
            appendLine("  mtu: ${SettingsManager.getVpnMtu()}")
            appendLine("  ipv4: ${vpnConfig.ipv4Client}")

            if (MmkvManager.decodeSettingsBool(AppConfig.PREF_IPV6_ENABLED)) {
                appendLine("  ipv6: '${vpnConfig.ipv6Client}'")
            }

            appendLine("socks5:")
            appendLine("  port: ${socksPort}")
            appendLine("  address: ${AppConfig.LOOPBACK}")
            appendLine("  udp: 'udp'")
            if (escapedSocksUsername != null && escapedSocksPassword != null) {
                appendLine("  username: '${escapedSocksUsername}'")
                appendLine("  password: '${escapedSocksPassword}'")
            }

            // Read-write timeout settings
            val timeoutSetting = MmkvManager.decodeSettingsString(AppConfig.PREF_HEV_TUNNEL_RW_TIMEOUT) ?: AppConfig.HEVTUN_RW_TIMEOUT
            val parts = timeoutSetting.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val tcpTimeout = parts.getOrNull(0)?.toIntOrNull() ?: 300
            val udpTimeout = parts.getOrNull(1)?.toIntOrNull() ?: 60

            appendLine("misc:")
            appendLine("  tcp-read-write-timeout: ${tcpTimeout * 1000}")
            appendLine("  udp-read-write-timeout: ${udpTimeout * 1000}")
            appendLine("  log-level: ${MmkvManager.decodeSettingsString(AppConfig.PREF_HEV_TUNNEL_LOGLEVEL) ?: "warn"}")
        }
    }

    /**
     * Stops the tun2socks process
     */
    override fun stopTun2Socks() {
        // Stop runs during teardown too, when the library may never have loaded.
        // Nothing native exists in that case, so there is nothing to stop.
        if (!ensureNativeLoaded()) return
        try {
            LogUtil.i(AppConfig.TAG, "TProxyStopService...")
            TProxyStopService()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to stop hev-socks5-tunnel", e)
        }
    }
}
