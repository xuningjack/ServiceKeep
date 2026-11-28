/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.engine

import android.os.Handler
import android.os.HandlerThread
import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.utils.LogUtils

/**
 * Dedicated single-threaded IPC isolator.
 *
 * Offloads system_server Binder calls (JobScheduler / AlarmManager / BroadcastReceiver registration)
 * off the main thread to eliminate main-thread Binder lock ANRs.
 */
internal object IpcGuardExecutor {

    private const val TAG = "IpcGuardExecutor"

    private val thread: HandlerThread by lazy {
        HandlerThread("servicekeep-ipc").apply { start() }
    }

    private val handler: Handler by lazy {
        Handler(thread.looper)
    }

    /**
     * Posts a system IPC task onto the dedicated background HandlerThread.
     * In JVM unit-test environments where Looper may be unavailable, falls back to direct execution.
     */
    fun post(task: () -> Unit) {
        try {
            val posted = handler.post {
                runSafely(task)
            }
            if (!posted) {
                runSafely(task)
            }
        } catch (_: Throwable) {
            runSafely(task)
        }
    }

    private fun runSafely(task: () -> Unit) {
        try {
            task()
        } catch (t: Throwable) {
            KeepAliveMetrics.recordIpcError()
            LogUtils.e(TAG, "IPC task error: $t", t)
        }
    }
}
