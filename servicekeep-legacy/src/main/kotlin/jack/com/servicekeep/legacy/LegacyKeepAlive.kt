/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.legacy

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import jack.com.servicekeep.compat.KeepAliveCompatPolicy
import jack.com.servicekeep.lifecycle.ProcessForegroundMonitor
import jack.com.servicekeep.utils.LogUtils

/**
 * Entry point for optional legacy/non-Play keep-alive capabilities isolated in `:servicekeep-legacy`.
 */
object LegacyKeepAlive {

    private const val TAG = "LegacyKeepAlive"
    private const val ENABLED_NOTIFICATION_LISTENERS = "enabled_notification_listeners"

    @Volatile
    private var screenReceiver: OnePixelKeepAliveActivity.ScreenBroadcastReceiver? = null

    /**
     * Returns whether 1-pixel translucent activity is allowed on [sdkInt] (strictly API < 29).
     */
    @JvmStatic
    fun isOnePixelEffective(enabledByHost: Boolean, sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
        return enabledByHost && !KeepAliveCompatPolicy.restrictsBackgroundActivityLaunch(sdkInt)
    }

    /**
     * Dynamically toggles the legacy 1-pixel keep-alive receiver on Android 5.0–9.0 (no-op on API 29+).
     */
    @JvmStatic
    @Synchronized
    fun setOnePixelKeepAliveOnLegacyOs(context: Context, enable: Boolean) {
        val app = context.applicationContext ?: context
        ProcessForegroundMonitor.addWhiteList(OnePixelKeepAliveActivity::class.java.name)
        val effective = isOnePixelEffective(enable)
        if (effective && screenReceiver == null) {
            screenReceiver = OnePixelKeepAliveActivity.registerScreenBroadcastReceiver(app)
        } else if (!effective && screenReceiver != null) {
            OnePixelKeepAliveActivity.finishActive()
            OnePixelKeepAliveActivity.unregisterScreenBroadcastReceiver(app, screenReceiver)
            screenReceiver = null
        }
    }

    /**
     * Checks whether the host app has been granted Notification Listener access.
     */
    @JvmStatic
    fun isNotificationListenerGranted(context: Context): Boolean {
        val app = context.applicationContext ?: context
        val flat = Settings.Secure.getString(app.contentResolver, ENABLED_NOTIFICATION_LISTENERS)
            ?: return false
        return flat.split(":").any { entry ->
            val component = ComponentName.unflattenFromString(entry)
            component != null && component.packageName == app.packageName
        }
    }

    /**
     * Enables the listener component and opens the system Notification Listener settings page.
     */
    @JvmStatic
    fun openNotificationListenerSettings(activity: Activity) {
        try {
            val componentName = ComponentName(
                activity.packageName,
                KeepAliveNotificationListenerService::class.java.name
            )
            activity.packageManager.setComponentEnabledSetting(
                componentName,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            activity.startActivity(intent)
        } catch (t: Throwable) {
            LogUtils.e(TAG, "openNotificationListenerSettings error: $t", t)
        }
    }
}
