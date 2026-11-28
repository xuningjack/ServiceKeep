/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import jack.com.servicekeep.Constant
import jack.com.servicekeep.R
import jack.com.servicekeep.lifecycle.ProcessForegroundMonitor
import jack.com.servicekeep.location.LocationKeepAliveProvider
import jack.com.servicekeep.manager.KeepAliveManager
import jack.com.servicekeep.manager.PreferencesManager
import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.scheduler.MultiJobScheduler
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Core foreground service hosting the persistent heartbeat loop, AlarmManager wake-up handling,
 * Android 15/16 `onTimeout` handover, and optional passive location SPI coordination.
 */
class WorkService : Service() {

    private val binder: IBinder = LocalBinder()
    private var executor: ScheduledExecutorService? = null
    private var locationProvider: LocationKeepAliveProvider? = null

    inner class LocalBinder : Binder() {
        fun getService(): WorkService = this@WorkService
    }

    override fun onCreate() {
        super.onCreate()
        sRunning.set(true)
        val strategy = KeepAliveManager.currentStrategy()
        if (strategy.enableLocationKeepAlive) {
            locationProvider = strategy.locationProvider
        }
    }

    override fun onBind(intent: Intent?): IBinder {
        LogUtils.d(TAG, "WorkService ------- onBind")
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val promoted = promoteToForeground()
        if (!promoted) {
            LogUtils.e(TAG, "WorkService ---------- promoteToForeground failed")
            if (action == ACTION_DO_ALARM_JOB) {
                dispatchAlarmTrigger(intent)
            }
            if (PreferencesManager.isKeepAliveEnabled(this)) {
                KeepAliveManager.scheduleRecoveryJob(applicationContext, 60_000L)
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }

        syncLocationKeepAliveState()

        if (action == ACTION_DO_ALARM_JOB) {
            dispatchAlarmTrigger(intent)
        }
        ensureWorkLoopStarted()
        return START_STICKY
    }

    private fun dispatchAlarmTrigger(intent: Intent) {
        val jobId = intent.getIntExtra(Constant.EXTRA_POLLING_JOB_ID, -1)
        val intervalMs = intent.getLongExtra(Constant.EXTRA_POLLING_JOB_INTERVAL, Constant.DEFAULT_HEARTBEAT_INTERVAL_MS)
        if (jobId >= 0) {
            MultiJobScheduler.onChannelTriggered(
                context = applicationContext,
                jobId = jobId,
                fallbackIntervalMillis = intervalMs,
                source = KeepAliveMetrics.SOURCE_ALARM
            )
        }
    }

    /** Android 14: shortService timeout callback. */
    override fun onTimeout(startId: Int) {
        handleTimeout(startId, 0)
    }

    /** Android 15+: FGS 6-hour quota timeout callback. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        handleTimeout(startId, fgsType)
    }

    private fun handleTimeout(startId: Int, fgsType: Int) {
        KeepAliveMetrics.recordFgsTimeout()
        LogUtils.e(TAG, "WorkService ---------- onTimeout(fgsType=$fgsType), hand over to recovery job")
        try {
            KeepAliveManager.getCallback()?.onForegroundServiceTimeout(fgsType)
        } catch (t: Throwable) {
            LogUtils.e(TAG, "onForegroundServiceTimeout callback error: $t", t)
        }
        if (PreferencesManager.isKeepAliveEnabled(this)) {
            KeepAliveManager.scheduleRecoveryJob(applicationContext, 10_000L)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (t: Throwable) {
            LogUtils.e(TAG, "stopForeground onTimeout error: $t", t)
        }
        sForeground.set(false)
        stopSelf(startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (PreferencesManager.isKeepAliveEnabled(this)) {
            KeepAliveManager.scheduleRecoveryJob(applicationContext, 5_000L)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopWorkLoop()
        try {
            locationProvider?.stopLocationUpdates()
        } catch (t: Throwable) {
            LogUtils.e(TAG, "stopLocationUpdates error: $t", t)
        }
        sForeground.set(false)
        sRunning.set(false)
        LogUtils.d(TAG, "WorkService ------- onDestroy")
    }

    private fun syncLocationKeepAliveState() {
        val strategy = KeepAliveManager.currentStrategy()
        val provider = locationProvider ?: strategy.locationProvider?.also { locationProvider = it } ?: return
        if (!strategy.enableLocationKeepAlive) {
            if (provider.isRunning()) provider.stopLocationUpdates()
            return
        }
        if (ProcessForegroundMonitor.isForeground()) {
            if (provider.isRunning()) provider.stopLocationUpdates()
        } else {
            if (!provider.isRunning()) {
                provider.startLocationUpdates(applicationContext, LOCATION_INTERVAL_MILLIS) { location ->
                    LogUtils.d(TAG, "location keepalive tick: (${location.latitude}, ${location.longitude})")
                }
            }
        }
    }

    @Synchronized
    private fun ensureWorkLoopStarted() {
        if (executor?.isShutdown == false) {
            return
        }
        val intervalMs = KeepAliveManager.currentConfig().heartbeatIntervalMs
        executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "WorkService-heartbeat").apply { isDaemon = true }
        }.also { pool ->
            pool.scheduleWithFixedDelay(
                { performSingleHeartbeat(KeepAliveMetrics.SOURCE_FOREGROUND_LOOP) },
                0L,
                intervalMs,
                TimeUnit.MILLISECONDS
            )
        }
    }

    @Synchronized
    private fun stopWorkLoop() {
        executor?.shutdownNow()
        executor = null
    }

    private fun promoteToForeground(): Boolean {
        return try {
            val config = KeepAliveManager.currentConfig()
            val channelName = config.notificationChannelName
                ?: getString(R.string.sk_notification_channel_name)
            val title = config.notificationTitle ?: getString(R.string.sk_notification_title)
            val text = config.notificationText ?: getString(R.string.sk_notification_text)

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
                val channel = NotificationChannel(
                    Constant.NOTIFICATION_CHANNEL_ID,
                    channelName,
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setSound(null, null)
                    enableVibration(false)
                }
                nm.createNotificationChannel(channel)
            }

            var piFlags = PendingIntent.FLAG_UPDATE_CURRENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                piFlags = piFlags or PendingIntent.FLAG_IMMUTABLE
            }
            val tapIntent = config.contentActivityClass?.let { Intent(this, it) }
                ?: packageManager.getLaunchIntentForPackage(packageName)
            val contentIntent = tapIntent?.let {
                PendingIntent.getActivity(this, 0, it, piFlags)
            }

            @Suppress("DEPRECATION")
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, Constant.NOTIFICATION_CHANNEL_ID)
            } else {
                Notification.Builder(this)
            }
            builder.setSmallIcon(config.notificationSmallIconRes)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
            if (contentIntent != null) {
                builder.setContentIntent(contentIntent)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            val notification = builder.build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    Constant.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(Constant.NOTIFICATION_ID, notification)
            }
            sForeground.set(true)
            true
        } catch (e: Exception) {
            KeepAliveMetrics.recordIpcError()
            LogUtils.e(TAG, "promoteToForeground error: $e", e)
            sForeground.set(false)
            false
        }
    }

    companion object {
        private const val TAG = "WorkService"
        private const val LOCATION_INTERVAL_MILLIS = 180_000L
        private const val ACTION_START = "action_start"
        const val ACTION_DO_ALARM_JOB = "jack.com.servicekeep.action.DO_ALARM_JOB"

        private val sRunning = AtomicBoolean(false)
        private val sForeground = AtomicBoolean(false)
        private val sHeartbeatCount = AtomicLong(0)

        @Volatile
        private var sLastHeartbeatTime = 0L

        @JvmStatic
        fun isRunning(): Boolean = sRunning.get()

        @JvmStatic
        fun isForeground(): Boolean = sForeground.get()

        @JvmStatic
        fun getHeartbeatCount(): Long = sHeartbeatCount.get()

        @JvmStatic
        fun getLastHeartbeatTime(): Long = sLastHeartbeatTime

        /**
         * Executes one idempotent business heartbeat and dispatches to [KeepAliveManager.getWorkListener].
         */
        @JvmStatic
        fun performSingleHeartbeat(triggerSource: String) {
            val count = sHeartbeatCount.incrementAndGet()
            sLastHeartbeatTime = System.currentTimeMillis()
            KeepAliveMetrics.recordTrigger(triggerSource)
            LogUtils.d(TAG, "WorkService ---------- heartbeat#$count source=$triggerSource")
            try {
                KeepAliveManager.getWorkListener()?.onHeartbeat(triggerSource, count)
            } catch (e: Exception) {
                LogUtils.e(TAG, "WorkListener error: $e", e)
            }
        }

        @JvmStatic
        fun stopService(context: Context?) {
            if (context != null) {
                LogUtils.d(TAG, "WorkService ------- stopService")
                context.stopService(Intent(context, WorkService::class.java))
            }
        }

        @Deprecated("Use stopService(context)", ReplaceWith("stopService(context)"))
        @JvmStatic
        fun stopservice(context: Context?) {
            stopService(context)
        }

        @JvmStatic
        @JvmOverloads
        fun startService(context: Context?, allowForegroundStart: Boolean = false) {
            LogUtils.d(TAG, "WorkService ------- startService")
            if (context != null) {
                val intent = Intent(context, WorkService::class.java).apply {
                    action = ACTION_START
                }
                if (allowForegroundStart && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }
}
