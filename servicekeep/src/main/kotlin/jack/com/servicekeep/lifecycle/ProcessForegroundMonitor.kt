/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.lifecycle

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Zero-dependency process foreground/background state monitor.
 *
 * Uses symmetric [Application.ActivityLifecycleCallbacks] atomic counting, and exposes
 * [onExternalForegroundSignal] so optional extension modules (such as `:servicekeep-ktx`)
 * can bridge Jetpack `ProcessLifecycleOwner` without coupling `:servicekeep` to AndroidX.
 */
object ProcessForegroundMonitor {

    fun interface LifecycleListener {
        fun onAppForegroundChanged(isForeground: Boolean)
    }

    private val registered = AtomicBoolean(false)
    private val startedCount = AtomicInteger(0)
    private val foreground = AtomicBoolean(false)
    private val whiteList = CopyOnWriteArraySet<String>()
    private val listeners = CopyOnWriteArrayList<LifecycleListener>()

    @Volatile
    private var topActivityRef: WeakReference<Activity>? = null

    @JvmStatic
    fun addWhiteList(className: String) {
        whiteList.add(className)
    }

    @JvmStatic
    fun registerListener(listener: LifecycleListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    @JvmStatic
    fun unregisterListener(listener: LifecycleListener) {
        listeners.remove(listener)
    }

    @JvmStatic
    fun isForeground(): Boolean = foreground.get()

    @JvmStatic
    fun isRegistered(): Boolean = registered.get()

    @JvmStatic
    fun getTopActivity(): Activity? {
        val activity = topActivityRef?.get() ?: return null
        return if (whiteList.contains(activity.javaClass.name)) null else activity
    }

    @JvmStatic
    fun register(application: Application) {
        if (!registered.compareAndSet(false, true)) {
            return
        }
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

            override fun onActivityStarted(activity: Activity) {
                if (whiteList.contains(activity.javaClass.name)) return
                topActivityRef = WeakReference(activity)
                if (startedCount.incrementAndGet() == 1) {
                    updateForeground(true)
                }
            }

            override fun onActivityResumed(activity: Activity) {
                if (!whiteList.contains(activity.javaClass.name)) {
                    topActivityRef = WeakReference(activity)
                }
            }

            override fun onActivityPaused(activity: Activity) {}

            override fun onActivityStopped(activity: Activity) {
                if (whiteList.contains(activity.javaClass.name)) return
                val count = decrementStartedCountSafely()
                if (count == 0) {
                    updateForeground(false)
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

            override fun onActivityDestroyed(activity: Activity) {
                if (topActivityRef?.get() === activity) {
                    topActivityRef = null
                }
            }
        })
    }

    /**
     * Bridge entry point for external lifecycle providers (e.g. Jetpack ProcessLifecycleOwner).
     */
    @JvmStatic
    fun onExternalForegroundSignal(isForeground: Boolean) {
        if (!isForeground && startedCount.get() > 0) {
            return
        }
        updateForeground(isForeground)
    }

    private fun decrementStartedCountSafely(): Int {
        while (true) {
            val current = startedCount.get()
            val next = (current - 1).coerceAtLeast(0)
            if (startedCount.compareAndSet(current, next)) {
                return next
            }
        }
    }

    internal fun updateForeground(isForeground: Boolean) {
        if (foreground.compareAndSet(!isForeground, isForeground)) {
            for (listener in listeners) {
                try {
                    listener.onAppForegroundChanged(isForeground)
                } catch (_: Throwable) {
                }
            }
        }
    }

    internal fun resetForTest() {
        startedCount.set(0)
        foreground.set(false)
        topActivityRef = null
        whiteList.clear()
        listeners.clear()
        registered.set(false)
    }
}
