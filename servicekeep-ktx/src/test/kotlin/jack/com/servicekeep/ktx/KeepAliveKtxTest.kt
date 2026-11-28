/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.ktx

import jack.com.servicekeep.metrics.KeepAliveMetrics
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KeepAliveKtxTest {

    @Before
    fun setUp() {
        KeepAliveMetrics.reset()
        KeepAliveKtx.resetForTest()
    }

    @After
    fun tearDown() {
        KeepAliveKtx.resetForTest()
    }

    @Test
    fun coroutineTickerFiresAndStopsCleanlyOnCancel() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val factory = CoroutineJobTickerFactory(dispatcher)
        val firedSources = mutableListOf<String>()

        val handle = factory.startTicker(
            jobId = 1,
            nextDelayProvider = { 1_000L },
            onTick = { source -> firedSources.add(source) }
        )

        advanceTimeBy(2_500L)
        assertEquals(2, firedSources.size)
        assertTrue(firedSources.all { it == KeepAliveMetrics.SOURCE_COROUTINE })

        handle.cancel()
        advanceTimeBy(5_000L)
        assertEquals(2, firedSources.size)
    }

    @Test
    fun metricsFlowEmitsLatestAtomicSnapshot() = runTest {
        KeepAliveMetrics.recordTrigger(KeepAliveMetrics.SOURCE_COROUTINE)
        KeepAliveMetrics.recordFgsStart()

        val snap = KeepAliveKtx.metricsFlow(pollIntervalMs = 250L).first()
        assertEquals(1L, snap.totalTriggers)
        assertEquals(1L, snap.tickerTriggers)
        assertEquals(1L, snap.foregroundServiceStarts)
    }
}
