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
import jack.com.servicekeep.service.WorkService
import jack.com.servicekeep.utils.LogUtils

/**
 * Version-aware orchestrator for starting, binding, and degrading [WorkService].
 *
 * - API 21–25: `startService`
 * - API 26–30: `startForegroundService`
 * - API 31+: `startForegroundService` only when the app is visible or in an exempted boot/user
 *   context; otherwise gracefully degrades to `bindService` + one heartbeat without throwing
 *   `ForegroundServiceStartNotAllowedException`.
 */
object ServiceManager {

    private const val TAG = "ServiceManager"

    private val lock = Any()
    private var bound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            LogUtils.d(TAG, "WorkService connected")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            LogUtils.d(TAG, "WorkService disconnected")
        }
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
        if (WorkService.isForeground()) {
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
                return
            }
            if (sdk < Build.VERSION_CODES.S || explicitForegroundContext) {
                WorkService.startService(context, allowForegroundStart = true)
                return
            }
        } catch (e: RuntimeException) {
            LogUtils.e(TAG, "startWorkService rejected, fallback: $e", e)
        }
        fallbackWhenBackgroundRestricted(context)
    }

    private fun fallbackWhenBackgroundRestricted(context: Context) {
        LogUtils.d(TAG, "fallbackWhenBackgroundRestricted -------- bind + single heartbeat")
        bindWorkService(context)
        WorkService.performSingleHeartbeat("background_job_fallback")
    }

    private fun bindWorkService(context: Context) {
        synchronized(lock) {
            if (bound) return
            try {
                val intent = Intent(context, WorkService::class.java)
                bound = context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
            } catch (e: Exception) {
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
        unbindWorkService(app)
        WorkService.stopService(app)
    }
}
