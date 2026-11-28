/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.ktx

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import jack.com.servicekeep.lifecycle.ProcessForegroundMonitor
import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.scheduler.MultiJobScheduler
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional Jetpack + Kotlin Coroutines extension entry point for `:servicekeep`.
 *
 * Call [install] once in `Application.onCreate` (or main entry) to:
 * 1. Bridge Jetpack [ProcessLifecycleOwner] into [ProcessForegroundMonitor]
 * 2. Upgrade [MultiJobScheduler]'s L1 ticker to structured Kotlin Coroutines
 * 3. Expose reactive [StateFlow]/[Flow] streams for Compose & MVVM hosts
 */
object KeepAliveKtx {

    private val installed = AtomicBoolean(false)
    private val foregroundState = MutableStateFlow(ProcessForegroundMonitor.isForeground())

    private val stateSyncListener = ProcessForegroundMonitor.LifecycleListener { isForeground ->
        foregroundState.value = isForeground
    }

    @JvmStatic
    fun install(application: Application) {
        ProcessForegroundMonitor.register(application)
        if (!installed.compareAndSet(false, true)) {
            return
        }

        foregroundState.value = ProcessForegroundMonitor.isForeground()
        ProcessForegroundMonitor.registerListener(stateSyncListener)
        MultiJobScheduler.setTickerFactory(CoroutineJobTickerFactory())

        try {
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    ProcessForegroundMonitor.onExternalForegroundSignal(true)
                }

                override fun onStop(owner: LifecycleOwner) {
                    ProcessForegroundMonitor.onExternalForegroundSignal(false)
                }
            })
        } catch (_: Throwable) {
            // Safe fallback in unit tests or non-main thread environments.
        }
    }

    @JvmStatic
    fun isInstalled(): Boolean = installed.get()

    /** Reactive foreground/background state stream backed by [ProcessForegroundMonitor]. */
    fun foregroundStateFlow(): StateFlow<Boolean> = foregroundState.asStateFlow()

    /** Cold flow emitting atomic [KeepAliveMetrics.MetricsSnapshot] updates at [pollIntervalMs]. */
    fun metricsFlow(pollIntervalMs: Long = 1_000L): Flow<KeepAliveMetrics.MetricsSnapshot> = flow {
        val safeInterval = pollIntervalMs.coerceAtLeast(250L)
        while (currentCoroutineContext().isActive) {
            emit(KeepAliveMetrics.snapshot())
            delay(safeInterval)
        }
    }

    internal fun resetForTest() {
        ProcessForegroundMonitor.unregisterListener(stateSyncListener)
        MultiJobScheduler.resetDefaultTickerFactory()
        foregroundState.value = false
        installed.set(false)
    }
}
