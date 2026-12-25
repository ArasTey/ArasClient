package com.aras.client.service

import android.content.Context
import com.aras.client.AppConfig
import com.aras.client.core.CoreConfigContextBuilder
import com.aras.client.core.CoreConfigManager
import com.aras.client.core.CoreNativeManager
import com.aras.client.core.CoreServiceManager
import com.aras.client.core.HelperProcessSupport
import com.aras.client.core.IkeV2Manager
import com.aras.client.core.PingTimeout
import com.aras.client.dto.RealPingEvent
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.EConfigType
import com.aras.client.extension.isComplexType
import com.aras.client.extension.isNotNullEmpty
import com.aras.client.handler.MmkvManager
import com.aras.client.handler.SettingsManager
import com.aras.client.handler.SpeedtestManager
import com.aras.client.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

internal object RealPingExecutionLimiter {
    // Custom profiles start complete Xray configs, exit-node profiles bind one fixed
    // loopback port, and Aether, Mieru, Tor and Psiphon share the daemon's single
    // helper slot. Two probes of those kinds running at once take each other's core
    // and both measure -1, so they share one lane. Ordinary configs stay parallel.
    private val exclusiveMutex = Mutex()

    suspend fun <T> run(exclusive: Boolean, block: suspend () -> T): T =
        if (exclusive) exclusiveMutex.withLock { block() } else block()
}

/**
 * Worker that runs a batch of real-ping tests independently.
 * Each batch owns its own CoroutineScope/dispatcher and can be cancelled separately.
 */
class RealPingWorkerService(
    private val context: Context,
    private val guids: List<String>,
    private val onlyTcp: Boolean = false,
    private val onEvent: (RealPingEvent) -> Unit = {}
) {
    private val job = SupervisorJob()
    private val concurrency = SettingsManager.getRealPingConcurrency()
    private val dispatcher = Executors.newFixedThreadPool(if (onlyTcp) concurrency * 2 else concurrency).asCoroutineDispatcher()
    private val scope = CoroutineScope(job + dispatcher + CoroutineName("RealPingBatchWorker"))

    /** Fast mode mirrors PattNG's batch-based measurement; Standard is the existing Aras path. */
    private val fastMode = SettingsManager.isFastPingMode()
    private val batch = UUID.randomUUID().toString()
    private val activeBatchIds = ConcurrentHashMap.newKeySet<String>()
    private val cancelled = AtomicBoolean(false)
    private val batchSequence = AtomicInteger(0)

    private val runningCount = AtomicInteger(0)
    private val totalCount = AtomicInteger(0)

    fun start() {
        val jobs = guids.map { guid ->
            totalCount.incrementAndGet()
            scope.launch {
                runningCount.incrementAndGet()
                try {
                    val result = when {
                        onlyTcp -> startTcping(guid)
                            ?: if (fastMode) startFastPing(guid) else startRealPing(guid)
                        fastMode -> startFastPing(guid)
                        else -> startRealPing(guid)
                    }
                    if (scope.isActive) {
                        onEvent(
                            RealPingEvent.Result(
                                guid = guid,
                                delayMillis = result.delayMillis,
                                country = result.country,
                                ipAddress = result.ipAddress,
                            )
                        )
                    }
                } catch (_: Throwable) {
                    // ignore
                } finally {
                    val count = totalCount.decrementAndGet()
                    val left = runningCount.decrementAndGet()
                    if (scope.isActive) {
                        onEvent(RealPingEvent.Progress("$left / $count"))
                    }
                }
            }
        }

        scope.launch {
            try {
                joinAll(*jobs.toTypedArray())
                if (isActive) {
                    onEvent(RealPingEvent.Finish("0"))
                }
            } catch (_: CancellationException) {
                // If cancelled, don't send finish event to avoid confusion
            } finally {
                close()
            }
        }
    }

    fun cancel() {
        cancelled.set(true)
        job.cancel()
        if (fastMode) {
            // A measurement blocks its thread in the native core, where a cancelled
            // coroutine does not reach it. Cancel the native batches on their own
            // thread, never on the caller's (often the main thread).
            val batches = activeBatchIds.toList()
            thread(name = "RealPingCancel") {
                batches.forEach { CoreNativeManager.cancelOutboundDelays(it) }
            }
        }
    }

    private fun close() {
        try {
            dispatcher.close()
        } catch (_: Throwable) {
            // ignore
        }
    }

    /** A delay measurement plus whatever egress info the dial path carried back. */
    internal data class PingResult(
        val delayMillis: Long,
        val country: String? = null,
        val ipAddress: String? = null,
    )

    /**
     * The last delay each IKEv2 profile actually measured. An IKEv2 profile without a
     * live platform session cannot be probed at all — and the solo-test flow wipes the
     * stored result before dispatching — so the probe reports this instead of a hollow
     * -1 that makes a working profile look broken.
     */
    private val ikev2LastDelays = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun rememberIkev2Delay(guid: String, config: ProfileItem, delayMillis: Long) {
        if (config.configType == EConfigType.IKEV2 && delayMillis > 0) {
            ikev2LastDelays[guid] = delayMillis
            MmkvManager.encodeServerLastMeasuredDelay(guid, delayMillis)
        }
    }

    /**
     * Standard mode: Aras's existing measurement, bounded by one real five-second
     * budget per profile across live tunnel, fallback endpoints, helper startup and
     * the one helper warm-up retry.
     */
    private suspend fun startRealPing(guid: String): PingResult {
        val retFailure = PingResult(-1L)
        val deadline = PingTimeout.Deadline()

        val config = MmkvManager.decodeServerConfig(guid) ?: return retFailure
        // IKEv2 has no core outbound to probe: without a live platform session the
        // only measurable path is the gateway's plain TCP door, and when even that
        // is filtered the honest answer is the last measured delay, not a -1 that
        // would make a working profile look broken.
        measureIkev2Fallback(guid, config, deadline)?.let { return it }
        // The profile the tunnel is running right now is measured through that tunnel —
        // the same instance and endpoints the bottom bar uses, so the card and the bar
        // cannot disagree. The fresh instance the probe builds keeps only the outbounds,
        // which is a different set of decisions than the live tunnel makes.
        if (guid == MmkvManager.getSelectServer()) {
            val remaining = deadline.remainingMillis()
            val live = if (remaining > 0L) CoreServiceManager.measureLiveTunnelDelay(remaining) else -1L
            if (live >= 0) {
                rememberIkev2Delay(guid, config, live)
                return PingResult(live)
            }
            if (deadline.expired()) {
                return retFailure
            }
        }
        val chain = CoreConfigContextBuilder.resolveChainProfiles(context, guid)

        val configResult = CoreConfigManager.getXrayConfig4Speedtest(context, guid)
        if (!configResult.status) {
            return retFailure
        }
        // Any Aether, Mieru, Tor or Psiphon hop in the chain needs the daemon's single
        // helper slot, which only one profile can hold at a time.
        val helperChain = HelperProcessSupport.helperProfilesOf(chain).isNotEmpty()
        // An exit-node profile serves its egress on a fixed loopback port that
        // every concurrent Xray instance would also bind, so only one such test
        // may run at a time — together with the helper-backed and custom probes.
        val exclusive = helperChain || config.aetherExitNode.isNotNullEmpty() ||
            config.configType == EConfigType.CUSTOM

        return RealPingExecutionLimiter.run(exclusive) {
            // Any Aether or Mieru hop in the resolved chain lowers to a SOCKS hop on
            // loopback, so its daemon has to be listening or every measurement through
            // it is -1. The refcounts here mean a batch of profiles sharing one entry
            // proxy starts that daemon once, not once per profile.
            val helpers = HelperProcessSupport.acquire(context, chain)
            if (!helpers.ok) {
                LogUtil.w(AppConfig.TAG, "RealPing: ${helpers.error}")
                HelperProcessSupport.release(helpers)
                return@run retFailure
            }
            try {
                val first = measureOnce(configResult.content, deadline)
                if (first.delayMillis >= 0 || !helperChain) {
                    rememberIkev2Delay(guid, config, first.delayMillis)
                    return@run first
                }
                // A helper that has just come up can lose the first probe while its
                // listener settles; a second try is what turns a cold -1 into a delay.
                val remaining = deadline.remainingMillis()
                if (remaining <= 400L) {
                    rememberIkev2Delay(guid, config, first.delayMillis)
                    return@run first
                }
                delay(400L)
                val second = measureOnce(configResult.content, deadline)
                val picked = if (second.delayMillis >= 0) second else first
                rememberIkev2Delay(guid, config, picked.delayMillis)
                picked
            } finally {
                HelperProcessSupport.release(helpers)
            }
        }
    }

    /**
     * Fast mode: PattNG's ping gathering. A cheap TCP pre-check rejects a profile
     * whose server port does not answer before building a config, the speed-test
     * config is then measured in the native batch (one URL, like PattNG), and
     * cancellation reaches the native call through its batch id.
     */
    private suspend fun startFastPing(guid: String): PingResult {
        val retFailure = PingResult(-1L)
        val deadline = PingTimeout.Deadline()
        val config = MmkvManager.decodeServerConfig(guid) ?: return retFailure

        measureIkev2Fallback(guid, config, deadline)?.let { return it }

        if (canTcpPreCheck(config)) {
            val url = config.server.orEmpty()
            val port = config.serverPort.orEmpty().toInt()
            val remaining = deadline.remainingMillis()
            if (remaining <= 0L) return retFailure
            // DNS and connect both block inside the socket call; the wall-clock
            // budget keeps a slow resolver from stretching the ping past five seconds.
            val tcpOutcome = PingTimeout.call(remaining) {
                SpeedtestManager.socketConnectTime(
                    url,
                    port,
                    minOf(1000L, remaining).toInt()
                )
            }
            val tcpTime = if (tcpOutcome.timedOut) -1L else tcpOutcome.value ?: -1L
            if (tcpTime < 0L || deadline.expired()) {
                return retFailure
            }
        }

        val chain = CoreConfigContextBuilder.resolveChainProfiles(context, guid)
        val configResult = CoreConfigManager.getXrayConfig4Speedtest(context, guid)
        if (!configResult.status) {
            return retFailure
        }
        val helperChain = HelperProcessSupport.helperProfilesOf(chain).isNotEmpty()
        val exclusive = helperChain || config.aetherExitNode.isNotNullEmpty() ||
            config.configType == EConfigType.CUSTOM

        return RealPingExecutionLimiter.run(exclusive) {
            val helpers = HelperProcessSupport.acquire(context, chain)
            if (!helpers.ok) {
                LogUtil.w(AppConfig.TAG, "RealPingFast: ${helpers.error}")
                HelperProcessSupport.release(helpers)
                return@run retFailure
            }
            val batchId = "$batch:${batchSequence.incrementAndGet()}:$guid"
            activeBatchIds.add(batchId)
            try {
                if (cancelled.get()) return@run retFailure
                val remaining = deadline.remainingMillis()
                if (remaining <= 0L) return@run retFailure
                val delay = CoreNativeManager.measureOutboundDelayInBatch(
                    config = configResult.content,
                    testUrl = SettingsManager.getDelayTestUrl(),
                    batch = batchId,
                    timeoutMs = remaining,
                    onTimeout = { CoreNativeManager.cancelOutboundDelays(batchId) }
                )
                rememberIkev2Delay(guid, config, delay)
                if (delay < 0 || cancelled.get() || !SettingsManager.isFastPingLocationEnabled()) {
                    return@run PingResult(delay)
                }
                // The native batch API only returns the delay. Reuse the standard
                // ping's own measurement (same config, dial path and IP API) for
                // the follow-up lookup, then keep the fast delay it already got.
                val located = measureOnce(configResult.content, PingTimeout.Deadline())
                if (cancelled.get()) PingResult(delay) else PingResult(
                    delayMillis = delay,
                    country = located.country,
                    ipAddress = located.ipAddress,
                )
            } finally {
                activeBatchIds.remove(batchId)
                HelperProcessSupport.release(helpers)
            }
        }
    }

    private fun measureIkev2Fallback(
        guid: String,
        config: ProfileItem,
        deadline: PingTimeout.Deadline
    ): PingResult? {
        if (config.configType != EConfigType.IKEV2 ||
            (guid == MmkvManager.getSelectServer() && IkeV2Manager.isActive())
        ) {
            return null
        }
        val tcp = startTcping(guid, deadline)
        if (deadline.expired()) {
            return PingResult(-1L)
        }
        val result = if (tcp != null && tcp.delayMillis >= 0) tcp
            else PingResult(
                ikev2LastDelays[guid]
                    ?: MmkvManager.decodeServerLastMeasuredDelay(guid)
            )
        rememberIkev2Delay(guid, config, result.delayMillis)
        return result
    }

    private fun measureOnce(
        content: String,
        deadline: PingTimeout.Deadline = PingTimeout.Deadline()
    ): PingResult {
        for (url in delayTestUrls()) {
            val remaining = deadline.remainingMillis()
            if (remaining <= 0L) return PingResult(-1L)
            val info = CoreNativeManager.measureOutboundDelayWithInfo(
                content,
                url,
                ipApiUrl(),
                remaining
            ) ?: continue
            if (info.getDelay() >= 0) {
                return PingResult(info.getDelay(), info.getCountry(), info.getIP())
            }
            if (deadline.expired()) return PingResult(-1L)
        }
        return PingResult(-1L)
    }

    private fun ipApiUrl(): String =
        MmkvManager.decodeSettingsString(AppConfig.PREF_IP_API_URL)
            .takeIf { !it.isNullOrBlank() }
            ?: AppConfig.IP_API_URL

    /**
     * The endpoints to probe, in order. The connected bottom-bar measure already falls
     * back to the second one; the card probe asked only the first, so a profile whose
     * first endpoint is the one being interfered with read -1 on the card while the bar
     * read a delay for the same tunnel.
     */
    private fun delayTestUrls(): List<String> {
        val primary = SettingsManager.getDelayTestUrl()
        return listOfNotNull(primary, SettingsManager.getDelayTestUrl(second = true))
            .filter { it.isNotBlank() }
            .distinct()
    }

    /**
     * The handshake delay, or null when TCP cannot reach this kind of profile at
     * all — a complex config, a single-protocol tunnel without a TCP path, a
     * carrier-only tunnel, or one that only speaks over HTTP/3. Null sends the
     * caller to the real probe rather than reporting -1 for a profile that works.
     */
    private fun startTcping(
        guid: String,
        deadline: PingTimeout.Deadline = PingTimeout.Deadline()
    ): PingResult? {
        val config = MmkvManager.decodeServerConfig(guid) ?: return PingResult(-1L)
        if (!canTcpPreCheck(config) && config.configType != EConfigType.IKEV2) {
            return null
        }
        val remaining = deadline.remainingMillis()
        if (remaining <= 0L) return PingResult(-1L)
        val timeoutMs = minOf(1000L, remaining).toInt()

        val url = config.server.orEmpty()
        // IKEv2 speaks UDP only (serverPort is the cosmetic "500" of IKE), so no TCP
        // door exists to open — but the refusal RST to TCP 500 travels the same path
        // as any IKE packet, which makes its timing a genuine round trip to the
        // gateway rather than a hollow failure.
        val port = if (config.configType == EConfigType.IKEV2) {
            500
        } else {
            config.serverPort?.toIntOrNull() ?: return null
        }
        val outcome = PingTimeout.call(remaining) {
            if (config.configType == EConfigType.IKEV2) {
                SpeedtestManager.socketRoundTripTime(url, port, timeoutMs)
            } else {
                SpeedtestManager.socketConnectTime(url, port, timeoutMs)
            }
        }
        val connectTime = if (outcome.timedOut) -1L else outcome.value ?: -1L
        return PingResult(connectTime)
    }

    /**
     * Protocols for which a direct TCP connect to serverPort is a meaningful
     * pre-check. Mirrors PattNG's exclusions plus the Aras-only protocols whose
     * configured server/port is not a plain TCP door (helpers, carrier-only, h3).
     */
    private fun canTcpPreCheck(config: ProfileItem): Boolean {
        return !(config.configType.isComplexType()
            || config.configType == EConfigType.HYSTERIA2
            || config.configType == EConfigType.WIREGUARD
            || config.configType == EConfigType.AMNEZIAWG
            || config.configType == EConfigType.ANYTLS
            || config.configType == EConfigType.MASQUE
            || config.configType == EConfigType.AETHER
            || config.configType == EConfigType.MIERU
            || config.configType.isCarrierOnly
            || config.alpn?.split(',')?.all { it.trim().startsWith("h3") } == true)
            && config.server.isNotNullEmpty()
            && config.serverPort?.toIntOrNull() != null
    }
}
