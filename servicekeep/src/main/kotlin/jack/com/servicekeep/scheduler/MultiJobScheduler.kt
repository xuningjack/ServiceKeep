/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.scheduler

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import jack.com.servicekeep.Constant
import jack.com.servicekeep.engine.IpcGuardExecutor
import jack.com.servicekeep.lifecycle.ProcessForegroundMonitor
import jack.com.servicekeep.manager.KeepAliveManager
import jack.com.servicekeep.manager.ServiceManager
import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.policy.AdaptiveBackoffPolicy
import jack.com.servicekeep.service.KeepAliveJobSchedulerService
import jack.com.servicekeep.service.WorkService
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe multi-job adaptive scheduler combining:
 * - L1 in-process ticker (pluggable via [JobTickerFactory]; defaults to zero-dependency daemon executor,
 *   upgradable to coroutines via `:servicekeep-ktx`)
 * - L2 JobScheduler per-job elastic wake-up
 * - L3 AlarmManager Doze fallback with automatic exact-alarm permission degradation
 * - Adaptive exponential backoff & 50% cross-channel deduplication window
 */
object MultiJobScheduler {

    private const val TAG = "MultiJobScheduler"
    private const val MAX_DEADLINE_EXTRA_MILLIS = 30_000L

    /** Cancellable handle returned by [JobTickerFactory]. */
    fun interface CancellableTicker {
        fun cancel()
    }

    /**
     * Pluggable L1 ticker factory so `:servicekeep` remains zero-dependency while
     * `:servicekeep-ktx` can upgrade L1 ticking to structured Kotlin Coroutines.
     */
    fun interface JobTickerFactory {
        fun startTicker(
            jobId: Int,
            nextDelayProvider: () -> Long,
            onTick: (source: String) -> Unit
        ): CancellableTicker
    }

    internal data class ScheduledJobSpec(
        val jobId: Int,
        val requestedIntervalMillis: Long,
        @Volatile var consecutiveBgTicks: Int = 0,
        @Volatile var lastDispatchElapsedMillis: Long = 0L,
        @Volatile var activeTicker: CancellableTicker? = null
    )

    private val jobs: ConcurrentMap<Int, ScheduledJobSpec> = ConcurrentHashMap()

    private val defaultExecutor by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "servicekeep-ticker").apply { isDaemon = true }
        }
    }

    private val defaultTickerFactory = JobTickerFactory { jobId, nextDelayProvider, onTick ->
        val cancelled = AtomicBoolean(false)
        var currentFuture: ScheduledFuture<*>? = null

        fun scheduleNext() {
            if (cancelled.get() || !jobs.containsKey(jobId)) return
            val delayMs = nextDelayProvider().coerceAtLeast(1_000L)
            try {
                currentFuture = defaultExecutor.schedule({
                    if (!cancelled.get() && jobs.containsKey(jobId)) {
                        try {
                            onTick(KeepAliveMetrics.SOURCE_TICKER)
                        } finally {
                            scheduleNext()
                        }
                    }
                }, delayMs, TimeUnit.MILLISECONDS)
            } catch (t: Throwable) {
                LogUtils.e(TAG, "defaultTicker schedule error: $t", t)
            }
        }

        scheduleNext()
        CancellableTicker {
            cancelled.set(true)
            currentFuture?.cancel(false)
        }
    }

    @Volatile
    private var tickerFactory: JobTickerFactory = defaultTickerFactory

    @JvmStatic
    fun setTickerFactory(factory: JobTickerFactory) {
        tickerFactory = factory
    }

    @JvmStatic
    fun resetDefaultTickerFactory() {
        tickerFactory = defaultTickerFactory
    }

    @JvmStatic
    fun startJob(context: Context, jobId: Int, intervalMillis: Long) {
        require(jobId >= 0) { "jobId must be >= 0, got $jobId" }
        require(intervalMillis >= 1_000L) { "intervalMillis must be >= 1000ms, got $intervalMillis" }

        val appContext = context.applicationContext ?: context
        stopJob(appContext, jobId)

        val spec = ScheduledJobSpec(
            jobId = jobId,
            requestedIntervalMillis = intervalMillis
        )
        jobs[jobId] = spec

        val strategy = KeepAliveManager.currentStrategy()
        if (strategy.enableForegroundService) {
            ServiceManager.needKeepAlive(appContext)
        }

        scheduleAllChannels(appContext, spec)
        LogUtils.d(TAG, "startJob id=$jobId requestedInterval=$intervalMillis")
    }

    @JvmStatic
    fun stopJob(context: Context, jobId: Int) {
        val appContext = context.applicationContext ?: context
        val removed = jobs.remove(jobId)
        removed?.activeTicker?.cancel()
        cancelSystemJob(appContext, jobId)
        cancelAlarm(appContext, jobId)
    }

    @JvmStatic
    fun stopAllJobs(context: Context) {
        val appContext = context.applicationContext ?: context
        val snapshotIds = jobs.keys.toList()
        for (jobId in snapshotIds) {
            stopJob(appContext, jobId)
        }
        LogUtils.d(TAG, "stopAllJobs count=${snapshotIds.size}")
    }

    @JvmStatic
    fun getActiveJobIds(): Set<Int> = jobs.keys.toSet()

    internal fun onForegroundChanged(context: Context, isForeground: Boolean) {
        val appContext = context.applicationContext ?: context
        for (spec in jobs.values) {
            if (isForeground) {
                spec.consecutiveBgTicks = 0
                startInProcessTicker(appContext, spec)
            }
        }
    }

    internal fun onChannelTriggered(
        context: Context,
        jobId: Int,
        fallbackIntervalMillis: Long,
        source: String
    ) {
        val appContext = context.applicationContext ?: context
        val spec = jobs[jobId] ?: ScheduledJobSpec(
            jobId = jobId,
            requestedIntervalMillis = fallbackIntervalMillis.coerceAtLeast(1_000L)
        ).also { jobs.putIfAbsent(jobId, it) }

        val isForeground = ProcessForegroundMonitor.isForeground()
        val config = KeepAliveManager.currentConfig()
        val strategy = KeepAliveManager.currentStrategy()
        val effectiveInterval = AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(
            requestedIntervalMillis = spec.requestedIntervalMillis,
            isForeground = isForeground,
            consecutiveBgTicks = spec.consecutiveBgTicks,
            config = config,
            adaptiveEnabled = strategy.enableAdaptiveThrottling
        )

        val nowElapsed = try {
            SystemClock.elapsedRealtime()
        } catch (_: Throwable) {
            System.currentTimeMillis()
        }

        val allowed = synchronized(spec) {
            if (AdaptiveBackoffPolicy.shouldDispatchInDedupWindow(
                    spec.lastDispatchElapsedMillis,
                    effectiveInterval,
                    nowElapsed
                )
            ) {
                spec.lastDispatchElapsedMillis = nowElapsed
                true
            } else {
                false
            }
        }

        if (!allowed) {
            KeepAliveMetrics.recordDeduplicatedTrigger()
            return
        }

        if (!isForeground && strategy.enableAdaptiveThrottling) {
            spec.consecutiveBgTicks = (spec.consecutiveBgTicks + 1).coerceAtMost(20)
        } else if (isForeground) {
            spec.consecutiveBgTicks = 0
        }

        KeepAliveMetrics.recordTrigger(source)
        try {
            KeepAliveManager.getCallback()?.onPollingJob(jobId, effectiveInterval, source)
        } catch (t: Throwable) {
            LogUtils.e(TAG, "KeepAliveCallback.onPollingJob error: $t", t)
        }
        try {
            KeepAliveManager.getWorkListener()?.onHeartbeat("job:$jobId:$source", KeepAliveMetrics.snapshot().totalTriggers)
        } catch (t: Throwable) {
            LogUtils.e(TAG, "KeepAliveWorkListener error: $t", t)
        }

        // Chain system channels when woken from JobScheduler or AlarmManager
        if (source != KeepAliveMetrics.SOURCE_TICKER && source != KeepAliveMetrics.SOURCE_COROUTINE) {
            scheduleSystemChannels(appContext, spec, effectiveInterval)
        }
    }

    private fun scheduleAllChannels(context: Context, spec: ScheduledJobSpec) {
        val config = KeepAliveManager.currentConfig()
        val strategy = KeepAliveManager.currentStrategy()
        val effectiveInterval = AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(
            requestedIntervalMillis = spec.requestedIntervalMillis,
            isForeground = ProcessForegroundMonitor.isForeground(),
            consecutiveBgTicks = spec.consecutiveBgTicks,
            config = config,
            adaptiveEnabled = strategy.enableAdaptiveThrottling
        )
        startInProcessTicker(context, spec)
        scheduleSystemChannels(context, spec, effectiveInterval)
    }

    private fun startInProcessTicker(context: Context, spec: ScheduledJobSpec) {
        spec.activeTicker?.cancel()
        spec.activeTicker = tickerFactory.startTicker(
            jobId = spec.jobId,
            nextDelayProvider = {
                val cfg = KeepAliveManager.currentConfig()
                val strat = KeepAliveManager.currentStrategy()
                AdaptiveBackoffPolicy.computeEffectiveIntervalMillis(
                    requestedIntervalMillis = spec.requestedIntervalMillis,
                    isForeground = ProcessForegroundMonitor.isForeground(),
                    consecutiveBgTicks = spec.consecutiveBgTicks,
                    config = cfg,
                    adaptiveEnabled = strat.enableAdaptiveThrottling
                )
            },
            onTick = { source ->
                if (jobs.containsKey(spec.jobId)) {
                    onChannelTriggered(context, spec.jobId, spec.requestedIntervalMillis, source)
                }
            }
        )
    }

    private fun scheduleSystemChannels(context: Context, spec: ScheduledJobSpec, effectiveIntervalMillis: Long) {
        val strategy = KeepAliveManager.currentStrategy()
        if (strategy.enableJobSchedulerWakeUp) {
            scheduleSystemJob(context, spec.jobId, effectiveIntervalMillis, strategy.enablePollingJobDeadline)
        }
        if (strategy.enableAlarmWakeUp) {
            scheduleAlarm(context, spec.jobId, effectiveIntervalMillis)
        }
    }

    private fun scheduleSystemJob(
        context: Context,
        jobId: Int,
        intervalMillis: Long,
        enableDeadline: Boolean
    ) {
        IpcGuardExecutor.post {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return@post
            val systemJobId = toSystemJobId(jobId)
            val extras = PersistableBundle().apply {
                putInt(Constant.EXTRA_POLLING_JOB_ID, jobId)
                putLong(Constant.EXTRA_POLLING_JOB_INTERVAL, intervalMillis)
            }
            val builder = JobInfo.Builder(
                systemJobId,
                ComponentName(context.packageName, KeepAliveJobSchedulerService::class.java.name)
            )
                .setMinimumLatency(intervalMillis)
                .setExtras(extras)
            if (enableDeadline) {
                builder.setOverrideDeadline(intervalMillis + MAX_DEADLINE_EXTRA_MILLIS)
            }
            js.schedule(builder.build())
        }
    }

    private fun cancelSystemJob(context: Context, jobId: Int) {
        IpcGuardExecutor.post {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return@post
            js.cancel(toSystemJobId(jobId))
        }
    }

    private fun scheduleAlarm(context: Context, jobId: Int, intervalMillis: Long) {
        IpcGuardExecutor.post {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return@post
            val pendingIntent = buildAlarmPendingIntent(context, jobId, intervalMillis)
            am.cancel(pendingIntent)

            val triggerAtMillis = SystemClock.elapsedRealtime() + intervalMillis
            val canExact = KeepAliveManager.canScheduleExactAlarms(context)
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && canExact -> {
                    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtMillis, pendingIntent)
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtMillis, pendingIntent)
                }
                else -> {
                    am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtMillis, pendingIntent)
                }
            }
        }
    }

    private fun cancelAlarm(context: Context, jobId: Int) {
        IpcGuardExecutor.post {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return@post
            am.cancel(buildAlarmPendingIntent(context, jobId, 0L))
        }
    }

    private fun buildAlarmPendingIntent(context: Context, jobId: Int, intervalMillis: Long): PendingIntent {
        val intent = Intent(context, WorkService::class.java).apply {
            action = WorkService.ACTION_DO_ALARM_JOB
            putExtra(Constant.EXTRA_POLLING_JOB_ID, jobId)
            putExtra(Constant.EXTRA_POLLING_JOB_INTERVAL, intervalMillis)
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags = flags or PendingIntent.FLAG_IMMUTABLE
        }
        return PendingIntent.getService(context, Constant.ALARM_REQUEST_CODE_BASE + jobId, intent, flags)
    }

    internal fun toSystemJobId(jobId: Int): Int = Constant.POLLING_JOB_ID_BASE + jobId

    internal fun registerSpecForTest(jobId: Int, intervalMillis: Long) {
        jobs[jobId] = ScheduledJobSpec(jobId = jobId, requestedIntervalMillis = intervalMillis)
    }

    internal fun clearAllForTest() {
        val ids = jobs.keys.toList()
        for (id in ids) {
            jobs.remove(id)?.activeTicker?.cancel()
        }
    }
}
