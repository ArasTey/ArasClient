package com.aras.client.core

import android.content.Context
import com.aras.client.AppConfig
import com.aras.client.util.LogUtil
import com.aras.client.util.Utils
import go.Seq
import com.aras.client.core.CoreController
import com.aras.client.core.ArasCore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Xray Native Library Manager
 *
 * Thread-safe singleton wrapper for native core methods.
 * Provides initialization protection and unified API for Xray core operations.
 */
object CoreNativeManager {
    private val initialized = AtomicBoolean(false)

    /**
     * Initialize Xray core environment.
     * This method is thread-safe and ensures initialization happens only once.
     * Subsequent calls will be ignored silently.
     *
     */
    fun initCoreEnv(context: Context?) {
        if (initialized.compareAndSet(false, true)) {
            try {
                Seq.setContext(context?.applicationContext)
                val assetPath = Utils.userAssetPath(context)
                val deviceId = Utils.getDeviceIdForXUDPBaseKey()
                ArasCore.initCoreEnv(assetPath, deviceId)
                LogUtil.i(AppConfig.TAG, "Xray core environment initialized successfully")
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to initialize Xray core environment", e)
                initialized.set(false)
                throw e
            }
        } else {
            LogUtil.d(AppConfig.TAG, "Xray core environment already initialized, skipping")
        }
    }

    fun reconcileBrowserDialer(dialerAddr: String) {
        try {
            ArasCore.reconcileBrowserDialer(dialerAddr)
            LogUtil.i(AppConfig.TAG, "Browser dialer reconciled successfully with address: $dialerAddr")
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to reconcile browser dialer with address: $dialerAddr", e)
        }
    }


    /**
     * Get Xray core version.
     *
     * Never throws: the About and update screens must still render if the native
     * library is broken. A failure here is logged at error level, because
     * "Unknown" on the About screen is the only symptom of a broken binding and
     * is otherwise invisible.
     *
     * @return Version string of the Xray core, or "Unknown" if it cannot be read
     */
    fun getLibVersion(): String {
        return try {
            ArasCore.checkVersionX().also {
                if (it.isBlank()) {
                    LogUtil.e(AppConfig.TAG, "Core reported a blank version string")
                }
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to check Xray version", e)
            UNKNOWN_VERSION
        }
    }

    /**
     * Strict counterpart of [getLibVersion] for callers that must not proceed with an
     * unknown core. Throws instead of returning a placeholder.
     */
    fun requireLibVersion(): String {
        val raw = ArasCore.checkVersionX()
        check(raw.isNotBlank()) { "Core reported a blank version string" }
        return raw
    }

    const val UNKNOWN_VERSION = "Unknown"

    /**
     * Measure outbound connection delay.
     *
     * @param config The configuration JSON string
     * @param testUrl The URL to test against
     * @return Delay in milliseconds, or -1 if test failed
     */
    fun measureOutboundDelay(
        config: String,
        testUrl: String,
        timeoutMs: Long = AppConfig.STANDARD_DELAY_TIMEOUT_MS
    ): Long {
        val outcome = PingTimeout.call(timeoutMs) {
            ArasCore.measureOutboundDelay(config, testUrl)
        }
        return if (outcome.timedOut) -1L else outcome.value ?: -1L
    }

    /**
     * Measure a delay as part of a native batch, honouring the real deadline.
     * On timeout the native batch is cancelled so its worker does not linger.
     */
    fun measureOutboundDelayInBatch(
        config: String,
        testUrl: String,
        batch: String,
        timeoutMs: Long = AppConfig.PING_TIMEOUT_MS,
        onTimeout: () -> Unit = { cancelOutboundDelays(batch) }
    ): Long {
        val outcome = PingTimeout.call(timeoutMs, onTimeout) {
            ArasCore.measureOutboundDelayInBatch(config, testUrl, batch)
        }
        if (outcome.error != null) {
            LogUtil.e(AppConfig.TAG, "Failed to measure outbound delay in batch", outcome.error)
        }
        return if (outcome.timedOut) -1L else outcome.value ?: -1L
    }

    /**
     * Cancel every in-flight native measurement carrying [batch].
     */
    fun cancelOutboundDelays(batch: String) {
        try {
            ArasCore.cancelOutboundDelays(batch)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to cancel outbound delays", e)
        }
    }

    /**
     * Measure outbound connection delay AND fetch egress IP/country info through
     * the same core.Dial path.
     *
     * @param config The configuration JSON string
     * @param testUrl The URL to test against
     * @param ipApiUrl The IP API URL for egress country lookup
     * @return OutboundDelayResult with delay/country/ip, or null on failure
     */
    fun measureOutboundDelayWithInfo(
        config: String,
        testUrl: String,
        ipApiUrl: String,
        timeoutMs: Long = AppConfig.STANDARD_PING_TIMEOUT_MS
    ): libv2ray.OutboundDelayResult? {
        val outcome = PingTimeout.call(timeoutMs) {
            try {
                ArasCore.measureOutboundDelayWithInfo(config, testUrl, ipApiUrl)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to measure outbound delay with info", e)
                null
            }
        }
        if (outcome.error != null) {
            LogUtil.e(AppConfig.TAG, "Failed to measure outbound delay with info", outcome.error)
        }
        return if (outcome.timedOut) null else outcome.value?.also { r ->
            // Kotlin property access on the gomobile proxy: keep nulls tidy.
            if (r.getCountry()?.isBlank() == true) r.setCountry(null)
            if (r.getIP()?.isBlank() == true) r.setIP(null)
        }
    }

    /**
     * Create a new core controller instance.
     *
     * @param handler The callback handler for core events
     * @return A new CoreController instance
     */
    fun newCoreController(handler: CoreCallbackHandler): CoreController {
        return try {
            ArasCore.newCoreController(handler)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to create core controller", e)
            throw e
        }
    }
}