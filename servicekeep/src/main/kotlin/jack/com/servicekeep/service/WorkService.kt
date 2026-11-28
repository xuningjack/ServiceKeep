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
import jack.com.servicekeep.manager.KeepAliveManager
import jack.com.servicekeep.manager.PreferencesManager
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Core foreground service hosting the persistent heartbeat loop.
 *
 * Register your business logic via [KeepAliveManager.setWorkListener] so external apps can
 * integrate the library without modifying its source code.
 */
class WorkService : Service() {

    private val binder: IBinder = LocalBinder()
    private var executor: ScheduledExecutorService? = null

    inner class LocalBinder : Binder() {
        fun getService(): WorkService = this@WorkService
    }

    override fun onCreate() {
        super.onCreate()
        sRunning.set(true)
    }

    override fun onBind(intent: Intent?): IBinder {
        LogUtils.d(TAG, "WorkService ------- onBind")
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!promoteToForeground()) {
            LogUtils.e(TAG, "WorkService ---------- promoteToForeground failed, stopSelf")
            if (PreferencesManager.isKeepAliveEnabled(this)) {
                KeepAliveManager.scheduleRecoveryJob(applicationContext, 60_000L)
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        ensureWorkLoopStarted()
        return START_STICKY
    }

    /** Android 14: shortService timeout callback. */
    override fun onTimeout(startId: Int) {
        handleTimeout(startId)
    }

    /** Android 15+: dataSync / mediaProcessing 6-hour quota timeout callback. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        handleTimeout(startId)
    }

    private fun handleTimeout(startId: Int) {
        LogUtils.e(TAG, "WorkService ---------- onTimeout, hand over to recovery job")
        if (PreferencesManager.isKeepAliveEnabled(this)) {
            KeepAliveManager.scheduleRecoveryJob(applicationContext, 10_000L)
        }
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
        sForeground.set(false)
        sRunning.set(false)
        LogUtils.d(TAG, "WorkService ------- onDestroy")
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
                { performSingleHeartbeat("foreground_loop") },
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
            LogUtils.e(TAG, "promoteToForeground error: $e", e)
            sForeground.set(false)
            false
        }
    }

    companion object {
        private const val TAG = "WorkService"
        private const val ACTION_START = "action_start"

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
