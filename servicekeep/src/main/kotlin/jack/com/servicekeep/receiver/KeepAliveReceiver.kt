/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import jack.com.servicekeep.manager.KeepAliveManager
import jack.com.servicekeep.manager.PreferencesManager
import jack.com.servicekeep.manager.ServiceManager
import jack.com.servicekeep.utils.LogUtils

/**
 * Broadcast receiver handling boot, Direct Boot, package replacement, and dynamic user-unlock events.
 */
class KeepAliveReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        if (context == null || !PreferencesManager.isKeepAliveEnabled(context)) {
            return
        }
        LogUtils.d(TAG, "onReceive $action")
        try {
            when (action) {
                Intent.ACTION_USER_PRESENT -> {
                    ServiceManager.needKeepAlive(context)
                }
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_LOCKED_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED -> {
                    KeepAliveManager.ensureJobsScheduled(context)
                    ServiceManager.needKeepAlive(context, explicitForegroundContext = true)
                }
            }
        } catch (e: Exception) {
            LogUtils.e(TAG, "onReceive error: $e", e)
        }
    }

    companion object {
        private const val TAG = "KeepAliveReceiver"
    }
}
