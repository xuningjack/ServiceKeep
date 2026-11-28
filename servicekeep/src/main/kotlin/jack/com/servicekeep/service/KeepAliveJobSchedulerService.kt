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
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Periodic & exponential-backoff recovery [JobService] guarding [WorkService].
 */
class KeepAliveJobSchedulerService : JobService() {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    override fun onStartJob(params: JobParameters): Boolean {
        LogUtils.d(TAG, "KeepAliveJobSchedulerService-----------onStartJob id=${params.jobId}")
        val context = applicationContext
        if (!PreferencesManager.isKeepAliveEnabled(context)) {
            return false
        }
        executor.execute {
            try {
                ServiceManager.needKeepAlive(context, explicitForegroundContext = false)
                if (params.jobId == Constant.JOB_ID_RECOVERY) {
                    KeepAliveManager.ensureJobsScheduled(context)
                }
            } catch (e: Exception) {
                LogUtils.e(TAG, "onStartJob error: $e", e)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        LogUtils.d(TAG, "KeepAliveJobSchedulerService-----------onStopJob")
        return PreferencesManager.isKeepAliveEnabled(applicationContext)
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdown()
    }

    companion object {
        private const val TAG = "KeepAliveJobSchedulerService"
    }
}
