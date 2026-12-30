package com.aras.client.core

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.content.ContextCompat
import com.aras.client.AppConfig
import com.aras.client.util.ConnectionStatsManager
import com.aras.client.util.DnsBootstrap
import com.aras.client.contracts.IDialerService
import com.aras.client.contracts.ServiceControl
import com.aras.client.dto.ConnectionTestResult
import com.aras.client.dto.OutboundTrafficStat
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.enums.BrowserDialerMode
import com.aras.client.extension.isNotNullEmpty
import com.aras.client.handler.MmkvManager
import com.aras.client.handler.NotificationManager
import com.aras.client.handler.SettingsManager
import com.aras.client.handler.SpeedtestManager
import com.aras.client.helper.MessageHelper
import com.aras.client.service.DialerNativeService
import com.aras.client.service.DialerWebviewService
import com.aras.client.service.NetworkMonitor
import com.aras.client.service.QSTileService
import com.aras.client.util.LogUtil
import com.aras.client.util.Utils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import com.aras.client.extension.delay
import kotlinx.coroutines.launch
import com.aras.client.core.aether.AetherCoreManager
import com.aras.client.core.CoreCallbackHandler
import com.aras.client.core.CoreController
import com.aras.client.core.ProcessFinder
import java.lang.ref.SoftReference
import java.net.InetSocketAddress

object CoreServiceManager {

    private val coreController: CoreController = CoreNativeManager.newCoreController(CoreCallback())
    private val mMsgReceive = ReceiveMessageHandler()
    private var currentConfig: ProfileItem? = null
    private var processFinder: XrayProcessFinder? = null
    private var browserDialer: IDialerService? = null
    private var networkMonitor: NetworkMonitor? = null

    @Volatile
    private var isReloading = false

    /**
     * A stop landed while the tunnel was still coming up. The start then aborts with an
     * error of its own, but that end was requested — reporting it as a failure would
     * toast an error for a cancel the user just asked for.
     */
    @Volatile
    private var stopDuringStart = false

    private fun notifyTileState(service: Service, what: Int, content: String = "") {
        MessageHelper.sendMsg2UI(service, what, content)
        QSTileService.requestStateRefresh(service)
    }

    /** Tun descriptor the core was started with, null in the proxy only and root run modes. */
    private var currentVpnInterface: ParcelFileDescriptor? = null

    var serviceControl: SoftReference<ServiceControl>? = null
        set(value) {
            field = value
            val service = value?.get()?.getService()
            CoreNativeManager.initCoreEnv(service)
            if (service != null) {
                appContext = service.applicationContext
                ensureMessageReceiver(service)
            }
            if (service != null && processFinder == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                processFinder = XrayProcessFinder(service)
                coreController.registerProcessFinder(processFinder)
            }
        }

    /** The daemon's context, for refreshing the tiles from the core callback. */
    @Volatile
    private var appContext: Context? = null

    private var receiverRegistered = false

    /**
     * Listens for service messages from the moment the service exists, not only once the
     * core loop starts: a stop that arrives while the VPN interface is still being set up
     * must be able to end the session instead of being dropped on the floor.
     */
    private fun ensureMessageReceiver(service: Service) {
        if (receiverRegistered) return
        val filter = IntentFilter(AppConfig.BROADCAST_ACTION_SERVICE)
        filter.addAction(Intent.ACTION_SCREEN_ON)
        filter.addAction(Intent.ACTION_SCREEN_OFF)
        filter.addAction(Intent.ACTION_USER_PRESENT)
        ContextCompat.registerReceiver(service, mMsgReceive, filter, Utils.receiverFlags())
        receiverRegistered = true
    }

    private fun unregisterMessageReceiver(service: Service) {
        if (!receiverRegistered) return
        receiverRegistered = false
        try {
            service.unregisterReceiver(mMsgReceive)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to unregister receiver", e)
        }
    }

    /**
     * Checks if the Xray service is running.
     * @return True if the service is running, false otherwise.
     */
    fun isRunning() = coreController.isRunning

    /**
     * Round trip through the tunnel that is carrying traffic right now, or -1 when the
     * VPN is down or neither delay endpoint answers. Both delay endpoints are tried, the
     * same pair the bottom-bar measure uses.
     */
    fun measureLiveTunnelDelay(timeoutMs: Long = AppConfig.STANDARD_DELAY_TIMEOUT_MS): Long {
        if (!isRunning()) return -1L
        // The native delay call has its own 12-second bound; each endpoint gets the
        // full native-compatible budget so a failing first URL cannot starve the second.
        for (second in listOf(false, true)) {
            val time = measureCoreDelay(SettingsManager.getDelayTestUrl(second), timeoutMs)
            if (time >= 0) return time
        }
        return -1L
    }

    /**
     * Measure one delay endpoint with a real wall-clock limit. The native call is
     * blocked on its own daemon worker so the timeout holds even when JNI ignores
     * interruption.
     */
    private fun measureCoreDelay(url: String, timeoutMs: Long): Long {
        if (timeoutMs <= 0L) return -1L
        val outcome = PingTimeout.call(timeoutMs) {
            try {
                coreController.measureDelay(url)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to measure delay", e)
                -1L
            }
        }
        if (outcome.error != null) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to measure live delay", outcome.error)
        }
        return if (outcome.timedOut) -1L else outcome.value ?: -1L
    }

    /**
     * Whether a session is running by the daemon's own account: the core is up and
     * the daemon has not ended the session. A stop that never reached the native
     * core still leaves the client off, so the persisted flag has the last word.
     * Until the daemon has written one (an update from a build without it), the
     * live core state stands alone. A platform IKEv2 session owns the flag too.
     */
    fun isSessionRunning(): Boolean =
        (coreController.isRunning || IkeV2Manager.isActive() || isReloading) &&
            MmkvManager.decodeSettingsBool(AppConfig.PREF_SESSION_RUNNING, true)

    private fun markSession(running: Boolean) {
        MmkvManager.encodeSettings(AppConfig.PREF_SESSION_RUNNING, running)
    }

    /**
     * Gets the name of the currently running server.
     * @return The name of the running server.
     */
    fun getRunningServerName() = currentConfig?.remarks.orEmpty()

    /**
     * Refer to the official documentation for [registerReceiver](https://developer.android.com/reference/androidx/core/content/ContextCompat#registerReceiver(android.content.Context,android.content.BroadcastReceiver,android.content.IntentFilter,int):
     * `registerReceiver(Context, BroadcastReceiver, IntentFilter, int)`.
     * Starts the Xray core service.
     */
    fun startCoreLoop(vpnInterface: ParcelFileDescriptor?): Boolean {
        if (isRunning()) {
            LogUtil.w(AppConfig.TAG, "StartCore-Manager: Core already running")
            return false
        }

        val service = getService()
        if (service == null) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Service is null")
            return false
        }

        stopDuringStart = false
        // Never reuse bootstrap answers from an earlier session or network.
        DnsBootstrap.clearCache()
        try {
            doStartCoreLoop(service, vpnInterface)
            return true
        } catch (e: Exception) {
            val message = e.message?.takeUnless { it.isBlank() } ?: e.javaClass.simpleName
            if (stopDuringStart) {
                LogUtil.i(AppConfig.TAG, "StartCore-Manager: Start cancelled by a stop request")
                NotificationManager.cancelNotification()
                return false
            }
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: $message", e)
            notifyTileState(service, AppConfig.MSG_STATE_START_FAILURE, message)
            NotificationManager.cancelNotification()
            return false
        }
    }

    @Throws(Exception::class)
    private fun doStartCoreLoop(service: Service, vpnInterface: ParcelFileDescriptor?) {
        ensureMessageReceiver(service)

        currentVpnInterface = vpnInterface
        launchCore(service, vpnInterface)
        startNetworkMonitor(service)
        ConnectionStatsManager.onSessionStarted()
    }

    @Throws(Exception::class)
    private fun launchCore(service: Service, vpnInterface: ParcelFileDescriptor?, isReload: Boolean = false) {
        val guid = MmkvManager.getSelectServer() ?: error("No server selected")
        val config = MmkvManager.decodeServerConfig(guid) ?: error("Failed to decode server config")

        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Starting core loop for ${config.remarks}")

        // An Aether or Mieru hop is dialled by a separate process serving a local SOCKS,
        // so the daemon has to be up and listening before the config that dials it is
        // built. The hop can be
        // anywhere in the chain, not just the selected profile: an entry proxy is the
        // outermost hop of every profile in its subscription, so its daemon is what
        // the whole subscription depends on.
        val helpers = HelperProcessSupport.acquire(
            service,
            CoreConfigContextBuilder.resolveChainProfiles(service, guid),
        ) { reason ->
            // The session's aether core ended on its own, Tor or Psiphon inside its tunnel
            // among the reasons: the tunnel carries nothing from here on, so the session
            // ends with it, and the core's own words say why.
            val message = AetherCoreManager.stoppedMessage(service)
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: $message (reason: $reason)")
            CoroutineScope(Dispatchers.Main).launch {
                notifyTileState(service, AppConfig.MSG_STATE_START_FAILURE, message)
                // End the whole session, not just the core loop: a core that died on its
                // own would otherwise leave the VPN interface established and the start
                // lock held, so the UI could neither stop nor reconnect without a restart.
                val control = serviceControl?.get()
                if (control != null) control.stopService() else stopCoreLoop()
            }
        }
        helpers.error?.let { reason ->
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: $reason")
            HelperProcessSupport.reset()
            error(reason)
        }

        val result = CoreConfigManager.getXrayConfig(service, guid)
        LogUtil.d(AppConfig.TAG, result.content)
        if (!result.status) {
            LogUtil.e(AppConfig.TAG, "Config build failed: ${result.errorMessage}")
            HelperProcessSupport.reset()
            error(result.errorMessage.ifBlank { "Failed to get Xray config" })
        }

        currentConfig = config

        var tunFd = vpnInterface?.fd ?: 0
        val dialerMode = BrowserDialerMode.from(config.browserDialerMode)
        val dialerAddr = if (dialerMode != null) {
            "127.0.0.1:${Utils.findRandomFreePort()}"
        } else {
            ""
        }
        if (SettingsManager.isUsingHevTun()) {
            tunFd = 0
        }

        NotificationManager.showNotification(currentConfig)
        if (dialerAddr.isNotNullEmpty()) {
            CoreNativeManager.reconcileBrowserDialer(dialerAddr)
        }
        coreController.startLoop(result.content, tunFd)

        if (!isRunning()) {
            // The core parses the config in Go and reports *why* it refused only through
            // its own log. Dump the config at error level so a rejection stays
            // diagnosable from a release build, where the debug-level dump above is
            // compiled away.
            LogUtil.e(AppConfig.TAG, "Core failed to start. Generated config:\n${result.content}")
            error("Core failed to start")
        }

        browserDialer.let {
            browserDialer = null
            it?.stop()
        }
        when (dialerMode) {
            BrowserDialerMode.OKHTTP -> {
                val dialer = DialerNativeService()
                browserDialer = dialer
                dialer.start(service, dialerAddr)
            }

            BrowserDialerMode.WEBVIEW -> {
                val dialer = DialerWebviewService()
                browserDialer = dialer
                dialer.start(service, dialerAddr)
            }

            else -> {}
        }

        if (!isReload) {
            markSession(true)
            notifyTileState(service, AppConfig.MSG_STATE_START_SUCCESS)
        }
        NotificationManager.startSpeedNotification()
        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core started successfully")
    }

    /**
     * Stops the Xray core service.
     * Unregisters broadcast receivers, stops notifications, and shuts down plugins.
     * @return True if the core was stopped successfully, false otherwise.
     */
    fun stopCoreLoop(): Boolean {
        // The session ends here, before anything below can return early or fail:
        // the tiles read this flag and must never keep showing a session that the
        // client has already ended.
        markSession(false)

        val service = getService() ?: return false

        networkMonitor?.unregister()
        networkMonitor = null
        currentVpnInterface = null

        // A start still waiting for the aether listener holds HelperProcessSupport's lock;
        // cancel it first so the teardown below cannot sit behind the readiness timeout.
        AetherCoreManager.cancelStart()

        // The aether core and the mieru client are child processes; stopping them here
        // keeps them from outliving the session they were started for. reset() also
        // clears the refcounts HelperProcessSupport keeps for concurrent chain tests.
        HelperProcessSupport.reset()

        if (isRunning()) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    coreController.stopLoop()
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to stop Xray loop", e)
                } finally {
                    // The tile must be told once the core has actually stopped: refreshing
                    // right after this call raced the async stop and left it lit.
                    QSTileService.requestStateRefresh(service.applicationContext)
                }
            }
        }

        // Close existing browser dialer. Take the reference first: a start still
        // finishing on another thread may clear or replace it concurrently.
        CoreNativeManager.reconcileBrowserDialer("")
        browserDialer.let {
            browserDialer = null
            it?.stop()
        }

        ConnectionStatsManager.onSessionStopped()
        notifyTileState(service, AppConfig.MSG_STATE_STOP_SUCCESS)
        NotificationManager.cancelNotification()

        unregisterMessageReceiver(service)

        return true
    }

    /**
     * Subscribes to upstream network changes for whichever run mode is active.
     * All three services share this manager, so the tunnel recovers from a handover in proxy only
     * and root mode as well, not just behind the VPN interface.
     */
    private fun startNetworkMonitor(service: Service) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (networkMonitor != null) return

        val connectivity = service.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkMonitor = NetworkMonitor(
            connectivity = connectivity,
            onUnderlyingNetworksChanged = { networks -> serviceControl?.get()?.setUnderlyingNetworks(networks) },
            onHandover = { reloadCore() },
        ).also { it.register() }
    }

    /**
     * Restarts the core in place after the upstream network changed: the service, the notification
     * and the VPN interface all stay up, so nothing of this is visible.
     *
     * The config is rebuilt on purpose, outbound server domains are resolved while building it and
     * an address resolved on a network that is gone can be unusable on the new one.
     *
     * @return True if the core is running again.
     */
    private fun reloadCore(): Boolean {
        if (isReloading) return false
        val service = getService() ?: return false
        if (!isRunning()) return false

        return try {
            val tunFd = currentVpnInterface

            isReloading = true
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core reload start...")

            coreController.stopLoop()
            // Upstream network changed: re-run bootstrap resolution from scratch.
            DnsBootstrap.clearCache()
            launchCore(service, tunFd, isReload = true)

            LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core reload finished")
            true
        } catch (e: Exception) {
            val message = e.message?.takeUnless { it.isBlank() } ?: e.javaClass.simpleName
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to reload core: $message", e)
            notifyTileState(service, AppConfig.MSG_STATE_START_FAILURE, message)
            // The old core was already stopped and the replacement did not come up.
            // End the whole service as well, so the VPN interface, notification or
            // root routing rules do not outlive a dead core while the UI says stopped.
            val control = serviceControl?.get()
            if (control != null) control.stopService() else stopCoreLoop()
            false
        } finally {
            isReloading = false
        }
    }

    /**
     * Queries and resets all outbound traffic counters in one core call.
     * Go side format: tag,direction,value;tag,direction,value;
     */
    fun queryAllOutboundTrafficStats(): List<OutboundTrafficStat> {
        // The stats manager is gone once the core stops, querying it then reaches into freed state.
        if (!isRunning()) return emptyList()

        val payload = coreController.queryAllOutboundTrafficStats()

        val result = ArrayList<OutboundTrafficStat>()

        payload.split(';').forEach { entry ->
            if (entry.isBlank()) return@forEach

            val parts = entry.split(',', limit = 3)
            if (parts.size != 3) return@forEach

            val value = parts[2].toLongOrNull() ?: return@forEach

            result.add(
                OutboundTrafficStat(
                    tag = parts[0],
                    direction = parts[1],
                    value = value,
                )
            )
        }
//        LogUtil.d(AppConfig.TAG, "Queried outbound traffic stats: $result")
        return result
    }

    /**
     * Measures the connection delay for the current Xray configuration.
     * Tests with primary URL first, then falls back to alternative URL if needed.
     * Also fetches remote IP information if the delay test was successful.
     */
    private fun measureXrayDelay() {
        if (!isRunning()) {
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            val service = getService() ?: return@launch
            val testedGuid = MmkvManager.getSelectServer()
            MmkvManager.clearServerTestCountry(testedGuid.orEmpty())
            var time = measureCoreDelay(
                SettingsManager.getDelayTestUrl(),
                AppConfig.STANDARD_DELAY_TIMEOUT_MS,
            )
            if (time == -1L) {
                time = measureCoreDelay(
                    SettingsManager.getDelayTestUrl(true),
                    AppConfig.STANDARD_DELAY_TIMEOUT_MS,
                )
            }
            val errorStr = ""

            val result = ConnectionTestResult(
                delayMillis = time,
                errorMessage = errorStr,
            )
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_RESULT, result)

            // Only fetch IP info if the delay test was successful
            if (time >= 0) {
                SpeedtestManager.getRemoteIPInfo()?.let { ip ->
                    MmkvManager.encodeServerTestCountry(
                        guid = testedGuid.orEmpty(),
                        country = ip.country,
                        ipAddress = ip.ipAddress,
                    )
                    MessageHelper.sendMsg2UI(
                        service,
                        AppConfig.MSG_MEASURE_DELAY_RESULT,
                        result.copy(
                            country = ip.country,
                            ipAddress = ip.ipAddress,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Gets the current service instance.
     * @return The current service instance, or null if not available.
     */
    private fun getService(): Service? {
        return serviceControl?.get()?.getService()
    }

    /**
     * Core callback handler implementation for handling Xray core events.
     * Handles startup, shutdown, socket protection, and status emission.
     */
    private class CoreCallback : CoreCallbackHandler {
        /**
         * Called when Xray core starts up.
         * @return 0 for success, any other value for failure.
         */
        override fun startup(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback startup")
            return 0
        }

        /**
         * Called when Xray core shuts down.
         * @return 0 for success, any other value for failure.
         */
        override fun shutdown(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback shutdown")
            // A core that stops on its own (fatal dial failure, a helper it needs gone)
            // ends the session without any service path running. stopCoreLoop() clears
            // the session flag before asking the core to stop, so a still-set flag here
            // means the shutdown was not requested: end the service too, or the VPN
            // interface / notification / root routing rules stay behind while the UI
            // still says connected. Post to the main thread; shutdown is a native callback.
            if (isReloading) return 0
            if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_SESSION_RUNNING, false)) {
                return 0
            }
            markSession(false)
            appContext?.let { QSTileService.requestStateRefresh(it) }
            CoroutineScope(Dispatchers.Main).launch {
                val control = serviceControl?.get()
                if (control != null) control.stopService() else stopCoreLoop()
            }
            return 0
        }

        /**
         * Called when Xray core emits status information.
         * @param l Status code.
         * @param s Status message.
         * @return Always returns 0.
         */
        override fun onEmitStatus(l: Long, s: String?): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback onEmitStatus $s")
            return 0
        }
    }

    /**
     * Process finder implementation for Xray core.
     * Uses ConnectivityManager to find the owning UID of a connection based on network parameters.
     */
    private class XrayProcessFinder(context: Context) : ProcessFinder {
        private val cm: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)

        override fun findProcessByConnection(network: String, srcIP: String, srcPort: Long, destIP: String, destPort: Long): Long {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1L
            if (cm == null) return -1L
            val proto = when (network) {
                "tcp" -> OsConstants.IPPROTO_TCP
                "udp" -> OsConstants.IPPROTO_UDP
                else -> return -1L
            }

            if (destIP.isBlank() || destPort == 0L) {
                LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to :$destPort, (no dest)")
                return -1L
            }

            return try {
                val uid = cm.getConnectionOwnerUid(
                    proto,
                    InetSocketAddress(srcIP, srcPort.toInt()),
                    InetSocketAddress(destIP, destPort.toInt())
                ).toLong()
                LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to $destIP:$destPort, uid=$uid")
                //LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to $destIP:$destPort, uid=$uid,${PackageUidResolver.uidToPackageName(uid.toString())}")

                uid
            } catch (_: Exception) {
                -1L
            }
        }
    }

    /**
     * Broadcast receiver for handling messages sent to the service.
     * Handles registration, service control, and screen events.
     */
    private class ReceiveMessageHandler : BroadcastReceiver() {
        /**
         * Handles received broadcast messages.
         * Processes service control messages and screen state changes.
         * @param ctx The context in which the receiver is running.
         * @param intent The intent being received.
         */
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val serviceControl = serviceControl?.get() ?: return
            when (intent?.getIntExtra("key", 0)) {
                AppConfig.MSG_REGISTER_CLIENT -> {
                    if (isSessionRunning()) {
                        MessageHelper.sendMsg2UI(serviceControl.getService(), AppConfig.MSG_STATE_RUNNING, "")
                    } else {
                        MessageHelper.sendMsg2UI(serviceControl.getService(), AppConfig.MSG_STATE_NOT_RUNNING, "")
                    }
                }

                AppConfig.MSG_UNREGISTER_CLIENT -> {
                    // nothing to do
                }

                AppConfig.MSG_STATE_START -> {
                    // nothing to do
                }

                AppConfig.MSG_STATE_PROBE -> {
                    // Answering the ordered probe is the proof that this process lives.
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK
                }

                AppConfig.MSG_STATE_STOP -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Stop service")
                    stopDuringStart = true
                    serviceControl.stopService()
                }

                AppConfig.MSG_STATE_RESTART -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Restart service")
                    // The UI and daemon run in separate processes, so acknowledge the active
                    // daemon before stopping it instead of relying on possibly stale UI state.
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK

                    val pendingResult = goAsync()
                    CoroutineScope(Dispatchers.Default).launch {
                        try {
                            serviceControl.stopService()
                            delay(500L)
                            LauncherManager.startService(serviceControl.getService())
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }

                AppConfig.MSG_MEASURE_DELAY -> {
                    measureXrayDelay()
                }
            }

            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Screen off")
                    NotificationManager.stopSpeedNotification()
                }

                Intent.ACTION_SCREEN_ON -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Screen on")
                    NotificationManager.startSpeedNotification()
                }
            }
        }
    }
}
