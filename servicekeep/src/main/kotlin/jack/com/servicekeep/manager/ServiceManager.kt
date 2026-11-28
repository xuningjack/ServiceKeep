/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.manager

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.Process
import jack.com.servicekeep.lifecycle.ProcessForegroundMonitor
import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.service.WorkService
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Version-aware orchestrator for starting, binding, deferring, and degrading [WorkService].
 *
 * - API 21–25: `startService`
 * - API 26–30: `startForegroundService`
 * - API 31+: `startForegroundService` when foreground or battery-exempt; otherwise atomically
 *   records a deferred foreground-start flag (resumed automatically upon returning to foreground)
 *   AND degrades to `bindService` + single heartbeat without throwing
 *   `ForegroundServiceStartNotAllowedException`.
 */
object ServiceManager {

    private const val TAG = "ServiceManager"

    private val lock = Any()
    private var bound = false
    private val pendingForegroundStart = AtomicBoolean(false)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            LogUtils.d(TAG, "WorkService connected")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            LogUtils.d(TAG, "WorkService disconnected")
        }
    }

    fun hasPendingForegroundStart(): Boolean = pendingForegroundStart.get()

    fun clearPendingForegroundStart() {
        pendingForegroundStart.set(false)
    }

    /**
     * Resumes a previously deferred foreground service start once the host returns to foreground.
     */
    fun resumePendingForegroundStartIfNeeded(context: Context) {
        val app = context.applicationContext ?: context
        if (!pendingForegroundStart.get()) return
        if (!PreferencesManager.isKeepAliveEnabled(app)) {
            pendingForegroundStart.set(false)
            return
        }
        if (!KeepAliveManager.currentStrategy().enableForegroundService) {
            pendingForegroundStart.set(false)
            return
        }
        if (WorkService.isForeground()) {
            pendingForegroundStart.set(false)
            return
        }
        LogUtils.d(TAG, "app entered foreground -> resuming deferred WorkService FGS start")
        startWorkService(app, explicitForegroundContext = true)
    }

    fun needKeepAlive(context: Context?) {
        if (context == null) return
        needKeepAlive(context, isAppInForegroundState(context))
    }

    fun needKeepAlive(context: Context?, explicitForegroundContext: Boolean) {
        if (context == null) return
        val app = context.applicationContext ?: context
        if (!PreferencesManager.isKeepAliveEnabled(app)) {
            LogUtils.d(TAG, "needKeepAlive -------- keep alive disabled, ignore")
            return
        }
        if (!KeepAliveManager.currentStrategy().enableForegroundService) {
            LogUtils.d(TAG, "needKeepAlive -------- foreground service disabled by strategy")
            return
        }
        if (WorkService.isForeground()) {
            pendingForegroundStart.set(false)
            LogUtils.d(TAG, "needKeepAlive -------- WorkService already foreground")
            bindWorkService(app)
            return
        }
        LogUtils.d(
            TAG,
            "needKeepAlive -------- start WorkService, sdk=${Build.VERSION.SDK_INT}, explicitForeground=$explicitForegroundContext"
        )
        startWorkService(app, explicitForegroundContext)
    }

    fun isAppInForegroundState(context: Context): Boolean {
        if (ProcessForegroundMonitor.isForeground()) {
            return true
        }
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            val myPid = Process.myPid()
            am.runningAppProcesses?.any { info ->
                info.pid == myPid && info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
            } ?: false
        } catch (e: Exception) {
            LogUtils.e(TAG, "isAppInForegroundState error: $e", e)
            false
        }
    }

    private fun startWorkService(context: Context, explicitForegroundContext: Boolean) {
        val sdk = Build.VERSION.SDK_INT
        try {
            if (sdk < Build.VERSION_CODES.O) {
                WorkService.startService(context, allowForegroundStart = false)
                pendingForegroundStart.set(false)
                KeepAliveMetrics.recordFgsStart()
                return
            }
            val allowedByBatteryWhitelist = KeepAliveManager.isIgnoringBatteryOptimizations(context)
            if (sdk < Build.VERSION_CODES.S || explicitForegroundContext || allowedByBatteryWhitelist) {
                WorkService.startService(context, allowForegroundStart = true)
                pendingForegroundStart.set(false)
                KeepAliveMetrics.recordFgsStart()
                return
            }
        } catch (e: RuntimeException) {
            KeepAliveMetrics.recordIpcError()
            LogUtils.e(TAG, "startWorkService rejected, defer & fallback: $e", e)
        }
        pendingForegroundStart.set(true)
        KeepAliveMetrics.recordFgsDeferred()
        fallbackWhenBackgroundRestricted(context)
    }

    private fun fallbackWhenBackgroundRestricted(context: Context) {
        LogUtils.d(TAG, "fallbackWhenBackgroundRestricted -------- bind + single heartbeat")
        bindWorkService(context)
        WorkService.performSingleHeartbeat(KeepAliveMetrics.SOURCE_BACKGROUND_FALLBACK)
    }

    private fun bindWorkService(context: Context) {
        synchronized(lock) {
            if (bound) return
            try {
                val intent = Intent(context, WorkService::class.java)
                bound = context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            } catch (e: Exception) {
                KeepAliveMetrics.recordIpcError()
                LogUtils.e(TAG, "bindWorkService error: $e", e)
            }
        }
    }

    fun unbindWorkService(context: Context) {
        synchronized(lock) {
            if (!bound) return
            try {
                context.unbindService(serviceConnection)
            } catch (e: IllegalArgumentException) {
                LogUtils.e(TAG, "unbindWorkService error: $e", e)
            }
            bound = false
        }
    }

    fun stopAndUnbindWorkService(context: Context) {
        val app = context.applicationContext ?: context
        pendingForegroundStart.set(false)
        unbindWorkService(app)
        WorkService.stopService(app)
    }
}
