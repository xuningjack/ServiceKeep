/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.legacy

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import jack.com.servicekeep.compat.KeepAliveCompatPolicy
import jack.com.servicekeep.utils.LogUtils
import java.lang.ref.WeakReference

/**
 * Legacy 1-pixel translucent activity effective ONLY on Android 5.0–9.0 (API < 29).
 *
 * Automatically circuit-broken on Android 10+ (API 29+) to comply with Background Activity
 * Launch (BAL) restrictions. Isolated inside `:servicekeep-legacy` so Google Play builds
 * never merge this component into their Manifest.
 */
class OnePixelKeepAliveActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (KeepAliveCompatPolicy.restrictsBackgroundActivityLaunch(Build.VERSION.SDK_INT)) {
            finish()
            return
        }
        activeActivityRef = WeakReference(this)

        window?.apply {
            setGravity(Gravity.START or Gravity.TOP)
            val params = attributes
            params.x = 0
            params.y = 0
            params.width = 1
            params.height = 1
            attributes = params
        }
    }

    override fun onDestroy() {
        if (activeActivityRef?.get() === this) {
            activeActivityRef = null
        }
        super.onDestroy()
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev?.action == MotionEvent.ACTION_DOWN) {
            finish()
        }
        return false
    }

    override fun finish() {
        if (isFinishing || isDestroyed) {
            return
        }
        super.finish()
    }

    class ScreenBroadcastReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            val action = intent?.action ?: return
            LogUtils.d(TAG, "ScreenBroadcastReceiver onReceive: $action")
            when (action) {
                Intent.ACTION_USER_PRESENT,
                Intent.ACTION_SCREEN_ON -> finishActive()
                Intent.ACTION_SCREEN_OFF -> startIfAllowed(context)
            }
        }
    }

    companion object {
        private const val TAG = "OnePixelKeepAliveActivity"
        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var activeActivityRef: WeakReference<OnePixelKeepAliveActivity>? = null

        fun startIfAllowed(context: Context?) {
            if (context == null) return
            if (KeepAliveCompatPolicy.restrictsBackgroundActivityLaunch(Build.VERSION.SDK_INT)) {
                LogUtils.d(TAG, "skip 1px activity on API ${Build.VERSION.SDK_INT} (BAL compliant)")
                return
            }
            val appContext = context.applicationContext ?: context
            val componentName = ComponentName(appContext.packageName, OnePixelKeepAliveActivity::class.java.name)
            val intent = Intent().apply {
                component = componentName
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                appContext.startActivity(intent)
            } catch (e: Exception) {
                LogUtils.d(TAG, "start OnePixelKeepAliveActivity failed: ${e.message}")
                try {
                    appContext.packageManager?.setComponentEnabledSetting(
                        componentName,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                    )
                    appContext.startActivity(intent)
                } catch (retryEx: Exception) {
                    LogUtils.e(TAG, "retry start OnePixelKeepAliveActivity error: $retryEx", retryEx)
                }
            }
        }

        fun finishActive() {
            mainHandler.post {
                try {
                    activeActivityRef?.get()?.finish()
                    activeActivityRef = null
                } catch (t: Throwable) {
                    LogUtils.e(TAG, "finishActive error: $t", t)
                }
            }
        }

        fun registerScreenBroadcastReceiver(context: Context): ScreenBroadcastReceiver? {
            if (KeepAliveCompatPolicy.restrictsBackgroundActivityLaunch(Build.VERSION.SDK_INT)) {
                LogUtils.d(TAG, "skip screen receiver registration on API ${Build.VERSION.SDK_INT}")
                return null
            }
            val receiver = ScreenBroadcastReceiver()
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            return try {
                val app = context.applicationContext ?: context
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    app.registerReceiver(receiver, filter)
                }
                receiver
            } catch (t: Throwable) {
                LogUtils.e(TAG, "registerScreenBroadcastReceiver error: $t", t)
                null
            }
        }

        fun unregisterScreenBroadcastReceiver(context: Context, receiver: BroadcastReceiver?) {
            if (receiver == null) return
            try {
                (context.applicationContext ?: context).unregisterReceiver(receiver)
            } catch (_: Throwable) {
            }
        }
    }
}
