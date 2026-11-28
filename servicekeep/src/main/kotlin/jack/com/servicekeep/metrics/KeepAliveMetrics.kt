/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.metrics

import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe atomic telemetry center tracking keep-alive health and multi-channel dispatches.
 */
object KeepAliveMetrics {

    data class MetricsSnapshot(
        val initTimestampMillis: Long,
        val totalTriggers: Long,
        val tickerTriggers: Long,
        val jobSchedulerTriggers: Long,
        val alarmTriggers: Long,
        val foregroundLoopTriggers: Long,
        val backgroundFallbackTriggers: Long,
        val deduplicatedTriggers: Long,
        val foregroundServiceStarts: Long,
        val foregroundServiceDeferred: Long,
        val foregroundServiceTimeouts: Long,
        val ipcErrorsIntercepted: Long
    )

    private val initTimestamp = AtomicLong(0L)
    private val totalTriggers = AtomicLong(0L)
    private val tickerTriggers = AtomicLong(0L)
    private val jobSchedulerTriggers = AtomicLong(0L)
    private val alarmTriggers = AtomicLong(0L)
    private val foregroundLoopTriggers = AtomicLong(0L)
    private val backgroundFallbackTriggers = AtomicLong(0L)
    private val deduplicatedTriggers = AtomicLong(0L)
    private val foregroundServiceStarts = AtomicLong(0L)
    private val foregroundServiceDeferred = AtomicLong(0L)
    private val foregroundServiceTimeouts = AtomicLong(0L)
    private val ipcErrorsIntercepted = AtomicLong(0L)

    @JvmStatic
    fun markInitialized(nowMillis: Long = System.currentTimeMillis()) {
        initTimestamp.compareAndSet(0L, nowMillis)
    }

    @JvmStatic
    fun recordTrigger(source: String) {
        totalTriggers.incrementAndGet()
        when (source) {
            SOURCE_TICKER, SOURCE_COROUTINE -> tickerTriggers.incrementAndGet()
            SOURCE_JOB_SCHEDULER -> jobSchedulerTriggers.incrementAndGet()
            SOURCE_ALARM -> alarmTriggers.incrementAndGet()
            SOURCE_FOREGROUND_LOOP -> foregroundLoopTriggers.incrementAndGet()
            SOURCE_BACKGROUND_FALLBACK -> backgroundFallbackTriggers.incrementAndGet()
        }
    }

    @JvmStatic
    fun recordDeduplicatedTrigger() {
        deduplicatedTriggers.incrementAndGet()
    }

    @JvmStatic
    fun recordFgsStart() {
        foregroundServiceStarts.incrementAndGet()
    }

    @JvmStatic
    fun recordFgsDeferred() {
        foregroundServiceDeferred.incrementAndGet()
    }

    @JvmStatic
    fun recordFgsTimeout() {
        foregroundServiceTimeouts.incrementAndGet()
    }

    @JvmStatic
    fun recordIpcError() {
        ipcErrorsIntercepted.incrementAndGet()
    }

    @JvmStatic
    fun snapshot(): MetricsSnapshot = MetricsSnapshot(
        initTimestampMillis = initTimestamp.get(),
        totalTriggers = totalTriggers.get(),
        tickerTriggers = tickerTriggers.get(),
        jobSchedulerTriggers = jobSchedulerTriggers.get(),
        alarmTriggers = alarmTriggers.get(),
        foregroundLoopTriggers = foregroundLoopTriggers.get(),
        backgroundFallbackTriggers = backgroundFallbackTriggers.get(),
        deduplicatedTriggers = deduplicatedTriggers.get(),
        foregroundServiceStarts = foregroundServiceStarts.get(),
        foregroundServiceDeferred = foregroundServiceDeferred.get(),
        foregroundServiceTimeouts = foregroundServiceTimeouts.get(),
        ipcErrorsIntercepted = ipcErrorsIntercepted.get()
    )

    @JvmStatic
    fun reset() {
        initTimestamp.set(0L)
        totalTriggers.set(0L)
        tickerTriggers.set(0L)
        jobSchedulerTriggers.set(0L)
        alarmTriggers.set(0L)
        foregroundLoopTriggers.set(0L)
        backgroundFallbackTriggers.set(0L)
        deduplicatedTriggers.set(0L)
        foregroundServiceStarts.set(0L)
        foregroundServiceDeferred.set(0L)
        foregroundServiceTimeouts.set(0L)
        ipcErrorsIntercepted.set(0L)
    }

    const val SOURCE_TICKER = "TICKER"
    const val SOURCE_COROUTINE = "COROUTINE"
    const val SOURCE_JOB_SCHEDULER = "JOB_SCHEDULER"
    const val SOURCE_ALARM = "ALARM"
    const val SOURCE_FOREGROUND_LOOP = "foreground_loop"
    const val SOURCE_BACKGROUND_FALLBACK = "background_job_fallback"
}
