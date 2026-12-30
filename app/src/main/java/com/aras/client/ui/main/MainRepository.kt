package com.aras.client.ui.main

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.aras.client.AngApplication
import com.aras.client.AppConfig
import com.aras.client.handler.FreeSubManager
import com.aras.client.R
import com.aras.client.dto.BatchImportResult
import com.aras.client.dto.ConnectionTestResult
import com.aras.client.dto.QuickConnectResult
import com.aras.client.dto.SubscriptionUpdateResult
import com.aras.client.dto.TestServiceMessage
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.dto.entities.ServerAffiliationInfo
import com.aras.client.dto.entities.SubscriptionCache
import com.aras.client.dto.entities.SubscriptionItem
import com.aras.client.extension.serializable
import com.aras.client.handler.AngConfigManager
import com.aras.client.handler.AppLocaleManager
import com.aras.client.handler.MmkvManager
import com.aras.client.handler.SettingsManager
import com.aras.client.handler.SubscriptionUpdater
import com.aras.client.helper.MessageHelper
import com.aras.client.util.LogUtil
import com.aras.client.util.Utils
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.util.concurrent.atomic.AtomicBoolean

class MainRepository(
    private val app: AngApplication
) : MainDataSource {

    private val localizedContext: Context
        get() = AppLocaleManager.localizedContext(app)

    private val closed = AtomicBoolean(false)

    // Unbounded: every MeasureConfigSuccess carries a delay that Smart Connect
    // needs for its round result, so a burst from a large subscription must
    // queue instead of being dropped when the main thread is busy.
    private val serviceEvents = Channel<MainServiceEvent>(Channel.UNLIMITED)

    override val mainServiceEvent: Flow<MainServiceEvent> = serviceEvents.receiveAsFlow()

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val safeIntent = intent ?: return
            val event = when (safeIntent.getIntExtra("key", 0)) {
                AppConfig.MSG_STATE_RUNNING -> MainServiceEvent.StateRunning
                AppConfig.MSG_STATE_NOT_RUNNING -> MainServiceEvent.StateNotRunning
                AppConfig.MSG_STATE_START_SUCCESS -> MainServiceEvent.StateStartSuccess
                AppConfig.MSG_STATE_START_FAILURE -> MainServiceEvent.StateStartFailure(
                    safeIntent.getStringExtra("content")?.takeIf { it.isNotBlank() }
                )

                AppConfig.MSG_STATE_STOP_SUCCESS -> MainServiceEvent.StateStopSuccess
                AppConfig.MSG_MEASURE_DELAY_RESULT -> safeIntent
                    .serializable<ConnectionTestResult>("content")
                    ?.let { MainServiceEvent.MeasureDelayResult(it) }

                AppConfig.MSG_MEASURE_CONFIG_SUCCESS -> MainServiceEvent.MeasureConfigSuccess(
                    safeIntent.getStringExtra("content").orEmpty(),
                    safeIntent.getStringExtra("requestId").orEmpty(),
                    if (safeIntent.hasExtra("delayMillis")) safeIntent.getLongExtra("delayMillis", -1L) else null,
                )
                AppConfig.MSG_MEASURE_CONFIG_NOTIFY -> MainServiceEvent.MeasureConfigNotify(
                    safeIntent.getStringExtra("content").orEmpty(),
                    safeIntent.getStringExtra("requestId").orEmpty(),
                )

                AppConfig.MSG_MEASURE_CONFIG_FINISH -> MainServiceEvent.MeasureConfigFinish(
                    safeIntent.getStringExtra("content"),
                    safeIntent.getStringExtra("requestId").orEmpty(),
                    safeIntent.getBooleanExtra("cancelled", false),
                )

                AppConfig.MSG_QUICK_CONNECT_STARTED -> MainServiceEvent.QuickConnectStarted
                AppConfig.MSG_QUICK_CONNECT_SUCCESS,
                AppConfig.MSG_QUICK_CONNECT_FAILURE -> safeIntent
                    .serializable<QuickConnectResult>("content")
                    ?.let(MainServiceEvent::QuickConnectFinished)

                else -> null
            }
            event?.let { serviceEvents.trySend(it) }
        }
    }

    init {
        ContextCompat.registerReceiver(
            app,
            serviceReceiver,
            IntentFilter(AppConfig.BROADCAST_ACTION_ACTIVITY),
            Utils.receiverFlags()
        )
        MessageHelper.sendMsg2Service(app, AppConfig.MSG_REGISTER_CLIENT, "")
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching {
            MessageHelper.sendMsg2Service(app, AppConfig.MSG_UNREGISTER_CLIENT, "")
        }.onFailure {
            LogUtil.e(AppConfig.TAG, "Failed to unregister service client", it)
        }
        runCatching {
            app.unregisterReceiver(serviceReceiver)
        }.onFailure {
            LogUtil.e(AppConfig.TAG, "Failed to unregister main service receiver", it)
        }
        serviceEvents.close()
    }

    override fun getSelectedSubscriptionId(): String =
        MmkvManager.decodeSettingsString(AppConfig.CACHE_SUBSCRIPTION_ID, "").orEmpty()

    override fun setSelectedSubscriptionId(id: String) {
        MmkvManager.encodeSettings(AppConfig.CACHE_SUBSCRIPTION_ID, id)
    }

    override fun getSelectServer(): String? = MmkvManager.getSelectServer()

    override fun setSelectServer(guid: String) = MmkvManager.setSelectServer(guid)

    override fun getConfirmRemove(): Boolean =
        MmkvManager.decodeSettingsBool(AppConfig.PREF_CONFIRM_REMOVE, false)

    override fun getDoubleColumnDisplay(): Boolean =
        MmkvManager.decodeSettingsBool(AppConfig.PREF_DOUBLE_COLUMN_DISPLAY, false)

    override fun getShowSmartConnect(): Boolean =
        MmkvManager.decodeSettingsBool(AppConfig.PREF_SHOW_SMART_CONNECT, true)

    override fun isGroupAllDisplayEnabled(): Boolean =
        MmkvManager.decodeSettingsBool(AppConfig.PREF_GROUP_ALL_DISPLAY)

    override fun getString(resId: Int): String = localizedContext.getString(resId)

    override fun getString(resId: Int, vararg formatArgs: Any): String =
        localizedContext.getString(resId, *formatArgs)

    override fun getSubscriptions(): List<SubscriptionCache> {
        val result = mutableListOf<SubscriptionCache>()
        if (isGroupAllDisplayEnabled()) {
            result += SubscriptionCache(
                guid = "",
                subscription = SubscriptionItem().apply {
                    remarks = localizedContext.getString(R.string.filter_config_all)
                }
            )
        }
        val subs = MmkvManager.decodeSubscriptions()
        // Only the tab is hidden: the Free group stays synced in the background,
        // so the choice never touches the profiles themselves.
        result += if (MmkvManager.decodeSettingsBool(AppConfig.PREF_SHOW_FREE_SUB, true)) {
            subs
        } else {
            subs.filter {
                !FreeSubManager.isFreeSubId(it.guid) && it.guid != AppConfig.FREE_SUB_GUID
            }
        }
        return result
    }

    override fun getSubscriptionItem(id: String): SubscriptionItem? =
        MmkvManager.decodeSubscription(id)

    override fun getServerGuidList(groupId: String): List<String> =
        if (groupId.isEmpty()) {
            MmkvManager.decodeAllServerList()
        } else {
            MmkvManager.decodeServerList(groupId)
        }

    override fun decodeServerConfig(guid: String): ProfileItem? =
        MmkvManager.decodeServerConfig(guid)

    override fun decodeAffiliationInfo(guid: String): ServerAffiliationInfo? =
        MmkvManager.decodeServerAffiliationInfo(guid)

    override fun encodeServerList(guids: List<String>, groupId: String) =
        MmkvManager.encodeServerList(ArrayList(guids), groupId)

    override fun removeServer(guid: String) = MmkvManager.removeServer(guid)

    override fun removeAllServer(): Int = MmkvManager.removeAllServer()

    override fun removeInvalidServerByGuid(guid: String): Int =
        MmkvManager.removeInvalidServer(guid)

    override fun removeInvalidServersInGroup(groupId: String): Int =
        if (groupId.isEmpty()) {
            MmkvManager.removeInvalidServer("")
        } else {
            getServerGuidList(groupId).sumOf(::removeInvalidServerByGuid)
        }

    override fun clearAllTestDelayResults(guids: List<String>) =
        MmkvManager.clearAllTestDelayResults(guids)

    override fun sortByTestResultsForSub(subId: String) {
        AngConfigManager.sortByTestResultsForSub(subId)
    }

    override fun bestTestedServerGuid(): String? =
        AngConfigManager.bestTestedServerGuid()

    override fun getGroupServerGuids(groupId: String): List<String> =
        MmkvManager.decodeServerList(groupId)

    override fun getShareTextForGuids(guids: List<String>): String =
        AngConfigManager.getShareTextForGuids(guids)

    override fun getSubsList(): List<String> = MmkvManager.decodeSubsList()

    override suspend fun importBatchConfig(
        server: String?,
        subscriptionId: String,
        append: Boolean
    ): BatchImportResult = AngConfigManager.importBatchConfig(server, subscriptionId, append)

    override fun updateConfigViaSubAll(): SubscriptionUpdateResult =
        AngConfigManager.updateConfigViaSubAll()

    override suspend fun updateConfigViaSub(subscriptionCache: SubscriptionCache): SubscriptionUpdateResult =
        AngConfigManager.updateConfigViaSub(subscriptionCache)

    override fun shareNonCustomConfigsToClipboard(guids: List<String>): Int =
        AngConfigManager.shareNonCustomConfigsToClipboard(app, guids)

    override fun share2QRCode(guid: String): android.graphics.Bitmap? =
        AngConfigManager.share2QRCode(guid)

    override fun share2Clipboard(guid: String): Boolean =
        AngConfigManager.share2Clipboard(app, guid) == 0

    override fun sendMsg2Service(msgId: Int, content: String) =
        MessageHelper.sendMsg2Service(app, msgId, content)

    override suspend fun isDaemonReachable(): Boolean {
        val probe = withTimeoutOrNull(DAEMON_PROBE_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                MessageHelper.sendMsg2ServiceForResult(app, AppConfig.MSG_STATE_PROBE, "") { handled ->
                    if (cont.isActive) cont.resume(handled)
                }
            }
        }
        return daemonReachability(probe) { isDaemonProcessAlive() }
    }

    private fun isDaemonProcessAlive(): Boolean {
        return try {
            val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val daemonProcess = app.packageName + DAEMON_PROCESS_SUFFIX
            activityManager?.runningAppProcesses?.any { it.processName == daemonProcess } == true
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Failed to check daemon process: ${e.message}")
            false
        }
    }

    override fun sendMsg2TestService(msg: TestServiceMessage) =
        MessageHelper.sendMsg2TestService(app, msg)

    override fun cancelAllPing() {
        sendMsg2TestService(
            TestServiceMessage(key = AppConfig.MSG_MEASURE_CONFIG_CANCEL)
        )
    }

    override fun cancelPingRequest(requestId: String) {
        if (requestId.isBlank()) return
        sendMsg2TestService(
            TestServiceMessage(
                key = AppConfig.MSG_MEASURE_CONFIG_CANCEL,
                requestId = requestId,
            )
        )
    }

    override fun testCurrentServerRealPing() {
        sendMsg2Service(AppConfig.MSG_MEASURE_DELAY, "")
    }

    override fun syncSubscriptions() {
        SubscriptionUpdater.sync(app)
    }

    override fun initAssets() {
        SettingsManager.initAssets(app, app.assets)
    }
}

/**
 * Decides whether the daemon is reachable from one ordered probe. A definitive
 * answer stands on its own; the process table is consulted only when the probe
 * timed out. A busy daemon main thread can miss the ordered-broadcast deadline on
 * a slow device while the process — and the VPN it runs — is still alive, and
 * treating that as unreachable made the UI report stopped while traffic kept
 * flowing. A prompt "no receiver" answer is not a timeout and must stay false:
 * cached components of a dead daemon process must not keep the UI believing it
 * is up.
 */
internal fun daemonReachability(probe: Boolean?, processAlive: () -> Boolean): Boolean =
    probe ?: processAlive()

/** How long the ordered liveness probe waits for the daemon process to answer. */
private const val DAEMON_PROBE_TIMEOUT_MS = 4000L
/** The process that hosts CoreVpnService and the daemon receivers (see AndroidManifest.xml). */
private const val DAEMON_PROCESS_SUFFIX = ":RunSoArasDaemon"
