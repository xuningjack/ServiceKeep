/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.service

import android.app.job.JobParameters
import android.app.job.JobService
import jack.com.servicekeep.Constant
import jack.com.servicekeep.manager.KeepAliveManager
import jack.com.servicekeep.manager.PreferencesManager
import jack.com.servicekeep.manager.ServiceManager
import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.scheduler.MultiJobScheduler
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Unified [JobService] handling both:
 * 1. Guard jobs (`JOB_ID_PERIODIC`, `JOB_ID_RECOVERY`, `JOB_ID_EXPEDITED`)
 * 2. Per-job multi-channel adaptive polling schedules (`jobId >= POLLING_JOB_ID_BASE`)
 */
class KeepAliveJobSchedulerService : JobService() {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    override fun onStartJob(params: JobParameters): Boolean {
        LogUtils.d(TAG, "KeepAliveJobSchedulerService-----------onStartJob id=${params.jobId}")
        val context = applicationContext
        val isPollingJob = params.jobId >= Constant.POLLING_JOB_ID_BASE
        if (!isPollingJob && !PreferencesManager.isKeepAliveEnabled(context)) {
            return false
        }
        executor.execute {
            try {
                if (isPollingJob) {
                    val logicalJobId = params.extras.getInt(
                        Constant.EXTRA_POLLING_JOB_ID,
                        params.jobId - Constant.POLLING_JOB_ID_BASE
                    )
                    val intervalMs = params.extras.getLong(
                        Constant.EXTRA_POLLING_JOB_INTERVAL,
                        Constant.DEFAULT_HEARTBEAT_INTERVAL_MS
                    )
                    MultiJobScheduler.onChannelTriggered(
                        context = context,
                        jobId = logicalJobId,
                        fallbackIntervalMillis = intervalMs,
                        source = KeepAliveMetrics.SOURCE_JOB_SCHEDULER
                    )
                    if (PreferencesManager.isKeepAliveEnabled(context)) {
                        ServiceManager.needKeepAlive(context, explicitForegroundContext = false)
                    }
                } else {
                    ServiceManager.needKeepAlive(context, explicitForegroundContext = false)
                    if (params.jobId == Constant.JOB_ID_RECOVERY) {
                        KeepAliveManager.ensureJobsScheduled(context)
                    }
                }
            } catch (e: Exception) {
                KeepAliveMetrics.recordIpcError()
                LogUtils.e(TAG, "onStartJob error: $e", e)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        LogUtils.d(TAG, "KeepAliveJobSchedulerService-----------onStopJob id=${params.jobId}")
        return if (params.jobId >= Constant.POLLING_JOB_ID_BASE) {
            false
        } else {
            PreferencesManager.isKeepAliveEnabled(applicationContext)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }

    companion object {
        private const val TAG = "KeepAliveJobSchedulerService"
    }
}
