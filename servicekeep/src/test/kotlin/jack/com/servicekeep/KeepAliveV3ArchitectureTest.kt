/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep

import jack.com.servicekeep.channel.LongLinkChannelManager
import jack.com.servicekeep.channel.LongLinkClient
import jack.com.servicekeep.compat.KeepAliveCompatPolicy
import jack.com.servicekeep.lifecycle.ProcessForegroundMonitor
import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.policy.AdaptiveBackoffPolicy
import jack.com.servicekeep.scheduler.MultiJobScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests verifying v3.0 fused architecture:
 * adaptive exponential backoff, 50% deduplication window, thread-safe multi-job registry,
 * foreground lifecycle signal bridge, long-link SPI routing, and atomic telemetry metrics.
 */
class KeepAliveV3ArchitectureTest {

    @Before
    fun setUp() {
        KeepAliveMetrics.reset()
        MultiJobScheduler.clearAllForTest()
        ProcessForegroundMonitor.resetForTest()
        LongLinkChannelManager.instance.clearAllSubscriptions()
        LongLinkChannelManager.instance.detachClient()
    }

    @After
    fun tearDown() {
        MultiJobScheduler.clearAllForTest()
        ProcessForegroundMonitor.resetForTest()
        LongLinkChannelManager.instance.clearAllSubscriptions()
        LongLinkChannelManager.instance.detachClient()
    }

    @Test
    fun adaptiveBackoffComputesForegroundAndBackgroundIntervalsAccurately() {
        val config = KeepAliveConfig(
            minForegroundIntervalMs = 5_000L,
            minBackgroundIntervalMs = 15_000L,
            backgroundBackoffMultiplier = 2.0,
            maxBackgroundIntervalMs = 120_000L
        )

        // Foreground: max(T_req, T_min_fg), no backoff
        assertEquals(
            5_000L,
            AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(3_000L, isForeground = true, consecutiveBgTicks = 5, config = config)
        )
        assertEquals(
            8_000L,
            AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(8_000L, isForeground = true, consecutiveBgTicks = 5, config = config)
        )

        // Background: exponential backoff capped at maxBackgroundIntervalMs
        assertEquals(
            15_000L,
            AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(5_000L, isForeground = false, consecutiveBgTicks = 0, config = config)
        )
        assertEquals(
            30_000L,
            AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(5_000L, isForeground = false, consecutiveBgTicks = 1, config = config)
        )
        assertEquals(
            60_000L,
            AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(5_000L, isForeground = false, consecutiveBgTicks = 2, config = config)
        )
        assertEquals(
            120_000L,
            AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(5_000L, isForeground = false, consecutiveBgTicks = 10, config = config)
        )

        // Adaptive disabled: stays at max(T_req, T_min_fg)
        assertEquals(
            5_000L,
            AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(
                3_000L,
                isForeground = false,
                consecutiveBgTicks = 5,
                config = config,
                adaptiveEnabled = false
            )
        )
    }

    @Test
    fun deduplicationWindowBlocksDuplicateMultiChannelFiring() {
        assertTrue(AdaptiveBackoffPolicy.shouldDispatchInDedupWindow(0L, 10_000L, 1_000L))
        assertFalse(AdaptiveBackoffPolicy.shouldDispatchInDedupWindow(1_000L, 10_000L, 5_999L))
        assertTrue(AdaptiveBackoffPolicy.shouldDispatchInDedupWindow(1_000L, 10_000L, 6_000L))
    }

    @Test
    fun multiJobRegistrySupportsConcurrentRegistrationAndSnapshotClear() {
        for (id in 0 until 20) {
            MultiJobScheduler.registerSpecForTest(id, 5_000L + id * 1_000L)
        }
        assertEquals(20, MultiJobScheduler.getActiveJobIds().size)
        assertEquals(Constant.POLLING_JOB_ID_BASE + 5, MultiJobScheduler.toSystemJobId(5))

        MultiJobScheduler.clearAllForTest()
        assertTrue(MultiJobScheduler.getActiveJobIds().isEmpty())
    }

    @Test
    fun foregroundMonitorNotifiesListenersOnExternalSignal() {
        val transitions = mutableListOf<Boolean>()
        ProcessForegroundMonitor.registerListener { transitions.add(it) }

        ProcessForegroundMonitor.onExternalForegroundSignal(true)
        ProcessForegroundMonitor.onExternalForegroundSignal(true) // idempotent
        ProcessForegroundMonitor.onExternalForegroundSignal(false)

        assertEquals(listOf(true, false), transitions)
        assertFalse(ProcessForegroundMonitor.isForeground())
    }

    @Test
    fun longLinkChannelManagerRoutesCommandsAndTracksForegroundState() {
        var connected = false
        var heartbeatCount = 0
        val fgTransitions = mutableListOf<Boolean>()
        val received = mutableListOf<String>()

        val fakeClient = object : LongLinkClient {
            override fun connect() { connected = true }
            override fun disconnect() { connected = false }
            override fun onAppForegroundChanged(isForeground: Boolean) { fgTransitions.add(isForeground) }
            override fun sendHeartbeat(): Boolean {
                heartbeatCount++
                return connected
            }
            override fun isConnected(): Boolean = connected
        }

        val manager = LongLinkChannelManager.instance
        manager.attachClient(fakeClient)
        assertTrue(manager.isConnected())
        assertTrue(manager.sendHeartbeatIfConnected())
        assertEquals(1, heartbeatCount)

        ProcessForegroundMonitor.onExternalForegroundSignal(true)
        assertTrue(fgTransitions.last())

        val reqId = manager.registerPushHandler(listOf("order_sync", "ping")) { cmd, payload ->
            received.add("$cmd:${String(payload)}")
        }
        manager.dispatchCommand("order_sync", "ok".toByteArray())
        manager.dispatchCommand("ignored", "x".toByteArray())
        assertEquals(listOf("order_sync:ok"), received)

        manager.unregisterPushHandler(reqId)
        manager.dispatchCommand("ping", "2".toByteArray())
        assertEquals(1, received.size)
    }

    @Test
    fun metricsAtomicSnapshotTracksAllChannelsConsistently() {
        KeepAliveMetrics.markInitialized(123456L)
        KeepAliveMetrics.recordTrigger(KeepAliveMetrics.SOURCE_COROUTINE)
        KeepAliveMetrics.recordTrigger(KeepAliveMetrics.SOURCE_JOB_SCHEDULER)
        KeepAliveMetrics.recordTrigger(KeepAliveMetrics.SOURCE_ALARM)
        KeepAliveMetrics.recordTrigger(KeepAliveMetrics.SOURCE_FOREGROUND_LOOP)
        KeepAliveMetrics.recordTrigger(KeepAliveMetrics.SOURCE_BACKGROUND_FALLBACK)
        KeepAliveMetrics.recordDeduplicatedTrigger()
        KeepAliveMetrics.recordFgsStart()
        KeepAliveMetrics.recordFgsDeferred()
        KeepAliveMetrics.recordFgsTimeout()
        KeepAliveMetrics.recordIpcError()

        val snap = KeepAliveMetrics.snapshot()
        assertEquals(123456L, snap.initTimestampMillis)
        assertEquals(5L, snap.totalTriggers)
        assertEquals(1L, snap.tickerTriggers)
        assertEquals(1L, snap.jobSchedulerTriggers)
        assertEquals(1L, snap.alarmTriggers)
        assertEquals(1L, snap.foregroundLoopTriggers)
        assertEquals(1L, snap.backgroundFallbackTriggers)
        assertEquals(1L, snap.deduplicatedTriggers)
        assertEquals(1L, snap.foregroundServiceStarts)
        assertEquals(1L, snap.foregroundServiceDeferred)
        assertEquals(1L, snap.foregroundServiceTimeouts)
        assertEquals(1L, snap.ipcErrorsIntercepted)
    }

    @Test
    fun compatPolicyCoversBalAndExactAlarmBoundaries() {
        assertFalse(KeepAliveCompatPolicy.restrictsBackgroundActivityLaunch(28))
        assertTrue(KeepAliveCompatPolicy.restrictsBackgroundActivityLaunch(29))
        assertFalse(KeepAliveCompatPolicy.requiresExactAlarmPermissionCheck(30))
        assertTrue(KeepAliveCompatPolicy.requiresExactAlarmPermissionCheck(31))
    }

    @Test(expected = IllegalArgumentException::class)
    fun configRejectsInvalidBackoffMultiplier() {
        KeepAliveConfig(backgroundBackoffMultiplier = 0.8)
    }
}
