/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.ktx

import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.scheduler.MultiJobScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coroutine-backed L1 high-precision ticker factory replacing the default executor ticker
 * when `:servicekeep-ktx` is installed.
 */
class CoroutineJobTickerFactory(
    dispatcher: CoroutineDispatcher = Dispatchers.Default
) : MultiJobScheduler.JobTickerFactory {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    override fun startTicker(
        jobId: Int,
        nextDelayProvider: () -> Long,
        onTick: (source: String) -> Unit
    ): MultiJobScheduler.CancellableTicker {
        val job = scope.launch {
            while (isActive) {
                val waitMs = nextDelayProvider().coerceAtLeast(1_000L)
                delay(waitMs)
                if (isActive) {
                    onTick(KeepAliveMetrics.SOURCE_COROUTINE)
                }
            }
        }
        return MultiJobScheduler.CancellableTicker { job.cancel() }
    }
}
