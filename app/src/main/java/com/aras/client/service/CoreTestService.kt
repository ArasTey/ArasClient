package com.aras.client.service

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.aras.client.AppConfig
import com.aras.client.R
import com.aras.client.core.CoreNativeManager
import com.aras.client.dto.RealPingEvent
import com.aras.client.dto.TestServiceMessage
import com.aras.client.enums.NotificationChannelType
import com.aras.client.extension.serializable
import com.aras.client.handler.AngConfigManager
import com.aras.client.handler.AppLocaleManager
import com.aras.client.handler.MmkvManager
import com.aras.client.helper.MessageHelper
import com.aras.client.helper.NotificationHelper
import com.aras.client.util.LogUtil
import java.util.concurrent.CopyOnWriteArrayList

class CoreTestService : Service() {

    override fun attachBaseContext(newBase: Context?) {
        super.attachBaseContext(newBase?.let(AppLocaleManager::localizedContext))
    }

    private class ActiveTest(
        val requestId: String,
        val message: TestServiceMessage,
        val expectedMembers: Set<String>,
        val worker: RealPingWorkerService,
    ) {
        @Volatile
        var cancelled: Boolean = false
    }

    // Each request owns its own worker and is tagged with the caller's requestId,
    // so cancelling or finishing Real Delay never touches a concurrent Smart Connect
    // request (and vice versa).
    private val activeWorkers = CopyOnWriteArrayList<ActiveTest>()
    private val stateLock = Any()

    @Volatile
    private var latestStartId: Int = 0

    private val cancelAction by lazy {
        val intent = Intent(this, CoreTestService::class.java).putExtra(
            "content",
            TestServiceMessage(AppConfig.MSG_MEASURE_CONFIG_CANCEL)
        )
        val pendingIntent = PendingIntent.getService(
            this,
            NotificationChannelType.CORE_TEST.notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        NotificationCompat.Action.Builder(
            R.drawable.ic_stop_24dp,
            getString(R.string.action_cancel),
            pendingIntent
        ).build()
    }

    /**
     * Initializes the Xray environment.
     */
    override fun onCreate() {
        super.onCreate()
        CoreNativeManager.initCoreEnv(this)
    }

    /**
     * Binds the service.
     * @param intent The intent.
     * @return The binder.
     */
    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    /**
     * Cleans up resources when the service is destroyed.
     */
    override fun onDestroy() {
        LogUtil.i(AppConfig.TAG, "CoreTestService is being destroyed, cancelling ${activeWorkers.size} active workers")
        // cancel any active workers
        val snapshot = ArrayList(activeWorkers)
        snapshot.forEach {
            it.cancelled = true
            it.worker.cancel()
        }
        activeWorkers.clear()
        NotificationHelper.stopForeground(this)
        super.onDestroy()
    }

    /**
     * Handles the start command for the service.
     * @param intent The intent.
     * @param flags The flags.
     * @param startId The start ID.
     * @return The start mode.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        synchronized(stateLock) { latestStartId = startId }
        NotificationHelper.startForeground(
            this,
            NotificationChannelType.CORE_TEST,
            getString(R.string.app_name),
            getString(R.string.title_real_ping_all_server),
            cancelAction
        )
        val message = intent?.serializable<TestServiceMessage>("content")
        if (message == null) {
            if (activeWorkers.isEmpty()) stopSelf(startId)
            return START_NOT_STICKY
        }

        when (message.key) {
            AppConfig.MSG_MEASURE_CONFIG_START -> handleMeasureStart(message, startId)
            AppConfig.MSG_MEASURE_CONFIG_CANCEL -> handleMeasureCancel(message.requestId)
            else -> {
                if (activeWorkers.isEmpty()) {
                    NotificationHelper.stopForeground(this)
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun handleMeasureStart(message: TestServiceMessage, startId: Int) {
        LogUtil.i(AppConfig.TAG, "CoreTestService starting worker subscription=${message.subscriptionId} request=${message.requestId}")

        val guidsList = when {
            message.serverGuids.isNotEmpty() -> message.serverGuids
            message.subscriptionId.isNotEmpty() -> MmkvManager.decodeServerList(message.subscriptionId)
            else -> MmkvManager.decodeAllServerList()
        }

        if (guidsList.isNotEmpty()) {
            val expectedMembers = guidsList.toSet()
            lateinit var active: ActiveTest
            val worker = RealPingWorkerService(
                context = this,
                guids = guidsList,
                onlyTcp = message.onlyTcp,
                onEvent = { event ->
                    handleWorkerEvent(event, active) {
                        activeWorkers.remove(active)
                    }
                }
            )
            active = ActiveTest(message.requestId, message, expectedMembers, worker)
            synchronized(stateLock) {
                latestStartId = startId
                activeWorkers.add(active)
            }
            worker.start()
        } else {
            synchronized(stateLock) {
                if (activeWorkers.isEmpty()) {
                    NotificationHelper.stopForeground(this)
                    stopSelfResult(latestStartId)
                }
            }
        }
    }

    private fun handleWorkerEvent(
        event: RealPingEvent,
        active: ActiveTest,
        onWorkerDone: () -> Unit,
    ) {
        if (active.cancelled) return
        val message = active.message
        val requestId = active.requestId
        val expectedMembers = active.expectedMembers
        when (event) {
            is RealPingEvent.Progress -> {
                NotificationHelper.updateNotification(
                    channelType = NotificationChannelType.CORE_TEST,
                    context = this,
                    title = getString(R.string.app_name),
                    content = getString(R.string.connection_running_task_left, event.text)
                )
                MessageHelper.sendMsg2UI(this, AppConfig.MSG_MEASURE_CONFIG_NOTIFY, event.text, requestId)
            }

            is RealPingEvent.Result -> {
                if (event.guid in expectedMembers &&
                    MmkvManager.decodeServerConfig(event.guid) != null
                ) {
                    if (message.persistResults) {
                        MmkvManager.encodeServerTestDelayMillis(event.guid, event.delayMillis)
                        // The batch measurement can carry the egress country back through
                        // the same core dial path — persist it so cards show a flag
                        // without a separate IP-echo request. A failed/egress-less probe
                        // clears any old flag instead of leaving a stale country beside
                        // the fresh result.
                        if (event.delayMillis >= 0 && (event.country != null || event.ipAddress != null)) {
                            MmkvManager.encodeServerTestCountry(
                                guid = event.guid,
                                country = event.country,
                                ipAddress = event.ipAddress,
                            )
                        } else {
                            MmkvManager.clearServerTestCountry(event.guid)
                        }
                    }
                    MessageHelper.sendMsg2UI(
                        this,
                        AppConfig.MSG_MEASURE_CONFIG_SUCCESS,
                        event.guid,
                        requestId,
                        event.delayMillis,
                    )
                }
            }

            is RealPingEvent.Finish -> {
                // Smart Connect only measures to pick a target; it must not remove
                // or reorder profiles out from under a concurrent Real Delay run.
                if (message.finalizeSubscription && message.subscriptionId.isNotEmpty()) {
                    val currentMembers = MmkvManager.decodeServerList(message.subscriptionId).toSet()
                    val roundStillCurrent = expectedMembers.isNotEmpty() &&
                            expectedMembers.all { it in currentMembers }
                    if (roundStillCurrent) {
                        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_REMOVE_INVALID_AFTER_TEST, false)) {
                            AngConfigManager.removeInvalidServer(message.subscriptionId)
                        }

                        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_SORT_AFTER_TEST, true)) {
                            AngConfigManager.sortByTestResultsForSub(message.subscriptionId)
                        }
                    }
                }

                onWorkerDone()
                val finishRequest: Boolean
                synchronized(stateLock) {
                    finishRequest = activeWorkers.none { it.requestId == requestId }
                }
                // Every request finalizes on its own finish broadcast, even while
                // another lane's workers are still measuring. The service itself
                // stays in the foreground until no worker remains at all.
                if (finishRequest) {
                    MessageHelper.sendMsg2UI(this, AppConfig.MSG_MEASURE_CONFIG_FINISH, event.status, requestId)
                }
                synchronized(stateLock) {
                    if (activeWorkers.isEmpty()) {
                        NotificationHelper.stopForeground(this)
                        stopSelfResult(latestStartId)
                    }
                }
            }
        }
    }

    private fun handleMeasureCancel(requestId: String) {
        val cancelled = synchronized(stateLock) {
            val matching = if (requestId.isBlank()) {
                activeWorkers.toList()
            } else {
                activeWorkers.filter { it.requestId == requestId }
            }
            matching.forEach {
                it.cancelled = true
                activeWorkers.remove(it)
            }
            matching
        }
        cancelled.forEach { it.worker.cancel() }
        if (cancelled.isNotEmpty()) {
            // A worker that had already finished its own Finish event was removed
            // above; don't emit a duplicate finish for the same request. A global
            // cancel (blank requestId, e.g. the notification stop action) ends every
            // lane, so each cancelled request gets its own finish broadcast.
            val finishedRequests = cancelled.mapTo(LinkedHashSet()) { it.requestId }
            finishedRequests.forEach { cancelledRequestId ->
                MessageHelper.sendMsg2UI(
                    this,
                    AppConfig.MSG_MEASURE_CONFIG_FINISH,
                    "0",
                    cancelledRequestId,
                    cancelled = true,
                )
            }
        }
        LogUtil.i(AppConfig.TAG, "CoreTestService cancelled request=$requestId workers=${cancelled.size}")
        synchronized(stateLock) {
            if (activeWorkers.isEmpty()) {
                NotificationHelper.stopForeground(this)
                stopSelfResult(latestStartId)
            }
        }
    }
}
