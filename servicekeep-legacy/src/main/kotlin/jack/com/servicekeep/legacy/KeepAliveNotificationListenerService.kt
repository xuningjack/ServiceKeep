/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.legacy

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import jack.com.servicekeep.utils.LogUtils

/**
 * Optional NotificationListenerService helper (disabled by default in Manifest).
 *
 * Strictly complies with Android 14+ rules: never invokes `startForeground()` from a
 * system-bound NotificationListenerService. Isolated in `:servicekeep-legacy`.
 */
class KeepAliveNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        LogUtils.d(TAG, "onListenerConnected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        LogUtils.d(TAG, "onListenerDisconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        LogUtils.d(TAG, "onNotificationPosted: ${sbn?.packageName}")
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        LogUtils.d(TAG, "onNotificationRemoved: ${sbn?.packageName}")
    }

    companion object {
        private const val TAG = "KeepAliveNotificationListener"
    }
}
