package com.aras.client.handler

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.aras.client.AppConfig
import com.aras.client.R
import com.aras.client.core.CoreServiceManager
import com.aras.client.dto.entities.ProfileItem
import com.aras.client.extension.delay
import com.aras.client.extension.toSpeedString
import com.aras.client.ui.main.MainActivity
import com.aras.client.util.LogUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

object NotificationManager {
    private const val NOTIFICATION_ID = 1
    private const val NOTIFICATION_PENDING_INTENT_CONTENT = 0
    private const val NOTIFICATION_PENDING_INTENT_STOP_XRAY = 1
    private const val NOTIFICATION_PENDING_INTENT_RESTART_XRAY = 2
    private const val NOTIFICATION_ICON_THRESHOLD = 3000
    private const val QUERY_INTERVAL_MS = 3000L

    private val lock = Any()
    private var lastQueryTime = 0L
    private var mBuilder: NotificationCompat.Builder? = null
    private var speedNotificationJob: Job? = null
    private var speedGeneration = 0
    private var mNotificationManager: NotificationManager? = null

    /**
     * Starts the speed notification.
     */
    fun startSpeedNotification() {
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_SPEED_ENABLED) != true) return
        synchronized(lock) {
            if (mBuilder == null || speedNotificationJob?.isActive == true) return
            if (CoreServiceManager.isRunning() == false) return

            lastQueryTime = System.currentTimeMillis()
            val generation = ++speedGeneration
            val job = CoroutineScope(Dispatchers.IO).launch {
                var lastZeroSpeed = false
                while (isActive) {
                    delay(QUERY_INTERVAL_MS)
                    lastZeroSpeed = try {
                        updateSpeedNotificationOnce(lastZeroSpeed, generation)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        // A failed stats query must not end the poller: the notification
                        // would keep its old speed lines for the rest of the session.
                        LogUtil.w(AppConfig.TAG, "Speed notification update failed", t)
                        lastZeroSpeed
                    }
                }
            }
            speedNotificationJob = job
            job.invokeOnCompletion {
                synchronized(lock) {
                    if (speedNotificationJob === job) speedNotificationJob = null
                }
            }
        }
    }

    /**
     * Shows the notification.
     * @param currentConfig The current profile configuration.
     */
    fun showNotification(currentConfig: ProfileItem?) {
        val service = getService() ?: return
        synchronized(lock) {
            // Reset last query time to avoid querying stats too soon after showing the notification
            lastQueryTime = System.currentTimeMillis()

            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

            val startMainIntent = Intent(service, MainActivity::class.java)
            val contentPendingIntent = PendingIntent.getActivity(service, NOTIFICATION_PENDING_INTENT_CONTENT, startMainIntent, flags)

            val stopXrayIntent = Intent(AppConfig.BROADCAST_ACTION_SERVICE)
            stopXrayIntent.`package` = AppConfig.ANG_PACKAGE
            stopXrayIntent.putExtra("key", AppConfig.MSG_STATE_STOP)
            val stopXrayPendingIntent = PendingIntent.getBroadcast(service, NOTIFICATION_PENDING_INTENT_STOP_XRAY, stopXrayIntent, flags)

            val restartXrayIntent = Intent(AppConfig.BROADCAST_ACTION_SERVICE)
            restartXrayIntent.`package` = AppConfig.ANG_PACKAGE
            restartXrayIntent.putExtra("key", AppConfig.MSG_STATE_RESTART)
            val restartXrayPendingIntent = PendingIntent.getBroadcast(service, NOTIFICATION_PENDING_INTENT_RESTART_XRAY, restartXrayIntent, flags)

            val channelId =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    createNotificationChannel()
                } else {
                    // If earlier version channel ID is not used
                    // https://developer.android.com/reference/android/support/v4/app/NotificationCompat.Builder.html#NotificationCompat.Builder(android.content.Context)
                    ""
                }

            val builder = NotificationCompat.Builder(service, channelId)
                .setSmallIcon(R.drawable.ic_stat_name)
                .setContentTitle(currentConfig?.remarks ?: service.getString(R.string.app_name))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(contentPendingIntent)
                .addAction(
                    R.drawable.ic_delete_24dp,
                    service.getString(R.string.notification_action_stop_xray),
                    stopXrayPendingIntent
                )
                .addAction(
                    R.drawable.ic_restore_24dp,
                    service.getString(R.string.title_service_restart),
                    restartXrayPendingIntent
                )

            mBuilder = builder
            service.startForeground(NOTIFICATION_ID, builder.build())
        }
    }

    /**
     * Fulfills or refreshes the foreground-service contract before a start command can
     * return early. A duplicate startForegroundService call still requires the service
     * to enter foreground state promptly, even when the core is already running.
     */
    fun ensureForeground() {
        val service = getService() ?: return
        synchronized(lock) {
            val builder = mBuilder
            if (builder == null) {
                showNotification(null)
            } else {
                service.startForeground(NOTIFICATION_ID, builder.build())
            }
        }
    }

    /**
     * Cancels the notification.
     */
    fun cancelNotification() {
        synchronized(lock) {
            speedGeneration++
            mBuilder = null
            speedNotificationJob?.cancel()
            speedNotificationJob = null
            mNotificationManager = null
            val service = getService() ?: return
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        }
    }

    /**
     * Stops polling speeds while the screen is off. The status lines stay on the
     * notification at zero instead of being cleared: the lock screen still shows it.
     */
    fun stopSpeedNotification() {
        synchronized(lock) {
            val hadJob = speedNotificationJob?.isActive == true
            speedGeneration++
            speedNotificationJob?.cancel()
            speedNotificationJob = null
            if (hadJob && mBuilder != null) {
                updateNotificationLocked(buildSpeedText(0.0, 0.0, 0.0, 0.0), 0, 0)
            }
        }
    }

    /**
     * Creates a notification channel for Android O and above.
     * @return The channel ID.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun createNotificationChannel(): String {
        val channelId = AppConfig.RAY_NG_CHANNEL_ID
        val channelName = AppConfig.RAY_NG_CHANNEL_NAME
        // Foreground-service notifications must remain visible; LOW is silent but valid.
        val chan = NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_LOW)
        chan.lightColor = Color.DKGRAY
        chan.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        getNotificationManager()?.createNotificationChannel(chan)
        return channelId
    }

    /**
     * Updates the notification with the given content text and traffic data.
     * @param contentText The content text.
     * @param proxyTraffic The proxy traffic.
     * @param directTraffic The direct traffic.
     * @param generation The speed poller that produced this update; stale pollers are ignored.
     */
    private fun updateNotification(contentText: String, proxyTraffic: Long, directTraffic: Long, generation: Int) {
        synchronized(lock) {
            if (generation != speedGeneration) return
            updateNotificationLocked(contentText, proxyTraffic, directTraffic)
        }
    }

    private fun updateNotificationLocked(contentText: String, proxyTraffic: Long, directTraffic: Long) {
        val builder = mBuilder ?: return
        val service = getService() ?: return
        when {
            proxyTraffic < NOTIFICATION_ICON_THRESHOLD && directTraffic < NOTIFICATION_ICON_THRESHOLD ->
                builder.setSmallIcon(R.drawable.ic_stat_name)
            proxyTraffic > directTraffic ->
                builder.setSmallIcon(R.drawable.ic_stat_proxy)
            else ->
                builder.setSmallIcon(R.drawable.ic_stat_direct)
        }
        builder.setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
        builder.setContentText(contentText)
        val notification = builder.build()
        // Re-post through startForeground so every update keeps the foreground-service
        // record. A bare notify() with the same id can drop those flags on some builds,
        // after which the system is free to remove the notification mid-session.
        try {
            service.startForeground(NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Speed notification foreground update failed", e)
            getNotificationManager()?.notify(NOTIFICATION_ID, notification)
        }
    }

    /**
     * Gets the notification manager.
     * @return The notification manager.
     */
    private fun getNotificationManager(): NotificationManager? {
        if (mNotificationManager == null) {
            val service = getService() ?: return null
            mNotificationManager = service.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        }
        return mNotificationManager
    }

    /**
     * Appends the speed string to the given text.
     * @param text The text to append to.
     * @param name The name of the tag.
     * @param up The uplink speed.
     * @param down The downlink speed.
     */
    private fun appendSpeedString(text: StringBuilder, name: String?, up: Double, down: Double) {
        var n = name ?: "no tag"
        n = n.take(min(n.length, 6))
        text.append(n)
        for (i in n.length..6 step 2) {
            text.append("\t")
        }
        text.append("•  ${up.toLong().toSpeedString()}↑  ${down.toLong().toSpeedString()}↓\n")
    }

    private fun buildSpeedText(proxyUplink: Double, proxyDownlink: Double, directUplink: Double, directDownlink: Double): String {
        val text = StringBuilder()
        appendSpeedString(text, AppConfig.TAG_PROXY, proxyUplink, proxyDownlink)
        appendSpeedString(text, AppConfig.TAG_DIRECT, directUplink, directDownlink)
        return text.toString()
    }

    /**
     * Updates the speed notification once.
     * Queries traffic stats, separates proxy and direct, and updates the notification.
     * @param lastZeroSpeed The previous zero speed state.
     * @param generation The speed poller that owns this update.
     * @return The current zero speed state.
     */
    private fun updateSpeedNotificationOnce(lastZeroSpeed: Boolean, generation: Int): Boolean {
        val queryTime = System.currentTimeMillis()
        val sinceLastQueryIn = queryTime - synchronized(lock) {
            if (generation != speedGeneration) return lastZeroSpeed
            lastQueryTime
        }

        // If the query interval is too short, skip this round to avoid excessive CPU usage
        if (sinceLastQueryIn < QUERY_INTERVAL_MS) {
            synchronized(lock) {
                if (generation == speedGeneration) lastQueryTime = queryTime
            }
            return lastZeroSpeed
        }
        val sinceLastQueryInSeconds = sinceLastQueryIn / 1000.0

        var proxyUplink = 0L
        var proxyDownlink = 0L
        var directUplink = 0L
        var directDownlink = 0L

        CoreServiceManager.queryAllOutboundTrafficStats().forEach { stat ->
            when {
                stat.tag == AppConfig.TAG_DIRECT -> {
                    when (stat.direction) {
                        AppConfig.UPLINK -> directUplink += stat.value
                        AppConfig.DOWNLINK -> directDownlink += stat.value
                    }
                }

                // Accumulate stats for all proxy outbounds (including custom subscription tags)
                stat.tag != AppConfig.TAG_BLOCKED -> {
                    when (stat.direction) {
                        AppConfig.UPLINK -> proxyUplink += stat.value
                        AppConfig.DOWNLINK -> proxyDownlink += stat.value
                    }
                }
            }
        }

        val proxyTotal = proxyUplink + proxyDownlink
        val directTotal = directUplink + directDownlink
        val zeroSpeed = proxyTotal + directTotal == 0L
        if (!zeroSpeed || !lastZeroSpeed) {
            updateNotification(
                buildSpeedText(
                    proxyUplink / sinceLastQueryInSeconds,
                    proxyDownlink / sinceLastQueryInSeconds,
                    directUplink / sinceLastQueryInSeconds,
                    directDownlink / sinceLastQueryInSeconds
                ),
                proxyTotal,
                directTotal,
                generation
            )
        }
        synchronized(lock) {
            if (generation == speedGeneration) lastQueryTime = queryTime
        }
        return zeroSpeed
    }

    /**
     * Gets the service instance.
     * @return The service instance.
     */
    private fun getService(): Service? {
        return CoreServiceManager.serviceControl?.get()?.getService()
    }
}
