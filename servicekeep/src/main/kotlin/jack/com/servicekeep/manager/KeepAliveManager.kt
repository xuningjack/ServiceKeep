/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.manager

import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import jack.com.servicekeep.Constant
import jack.com.servicekeep.KeepAliveConfig
import jack.com.servicekeep.KeepAliveWorkListener
import jack.com.servicekeep.compat.KeepAliveCompatPolicy
import jack.com.servicekeep.receiver.KeepAliveReceiver
import jack.com.servicekeep.service.KeepAliveJobSchedulerService
import jack.com.servicekeep.service.WorkService
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.TimeUnit

/**
 * Public entry point for ServiceKeep.
 *
 * Unified strategy across Android 5.0 – Android 16 (API 21 – 36):
 * periodic [JobScheduler] guard + foreground [WorkService] + lifecycle broadcast recovery,
 * with per-version adaptations handled by [KeepAliveCompatPolicy] and [ServiceManager].
 */
object KeepAliveManager {

    private const val TAG = "KeepAliveManager"

    @Volatile
    private var config: KeepAliveConfig = KeepAliveConfig()

    @Volatile
    private var workListener: KeepAliveWorkListener? = null

    private var userPresentReceiver: KeepAliveReceiver? = null

    /**
     * Updates runtime configuration (notification texts, icon, heartbeat interval, click target).
     */
    @JvmStatic
    fun configure(newConfig: KeepAliveConfig) {
        config = newConfig
        LogUtils.setLOG(null, newConfig.enableDebugLogging)
    }

    @JvmStatic
    fun currentConfig(): KeepAliveConfig = config

    /**
     * Registers or clears the business heartbeat callback executed by [WorkService].
     */
    @JvmStatic
    fun setWorkListener(listener: KeepAliveWorkListener?) {
        workListener = listener
    }

    @JvmStatic
    fun getWorkListener(): KeepAliveWorkListener? = workListener

    @Deprecated("Use stopKeepAliveService(context)", ReplaceWith("stopKeepAliveService(context)"))
    fun stopKeepAliveSerice(context: Context?) {
        stopKeepAliveService(context)
    }

    /**
     * Stops keep-alive, cancels all scheduled jobs, unregisters receivers, and stops [WorkService].
     */
    fun stopKeepAliveService(context: Context?) {
        if (context == null) return
        val app = appContext(context)
        PreferencesManager.setKeepAliveEnabled(app, false)
        unregisterUserPresentReceiver(app)
        cancelAllJobs(app)
        ServiceManager.stopAndUnbindWorkService(app)
    }

    /**
     * Enables and starts the keep-alive service and periodic [JobScheduler] guard.
     */
    fun startKeepAliveService(context: Context?) {
        if (context == null) {
            LogUtils.e(TAG, "initService context is null")
            return
        }
        val app = appContext(context)
        LogUtils.d(
            TAG,
            "startKeepAliveService sdk=${Build.VERSION.SDK_INT} : ${KeepAliveCompatPolicy.describeActiveStrategy(Build.VERSION.SDK_INT)}"
        )
        PreferencesManager.setKeepAliveEnabled(app, true)
        registerUserPresentReceiver(app)
        ensureJobsScheduled(app)
        ServiceManager.needKeepAlive(app, explicitForegroundContext = true)
    }

    /**
     * Idempotently ensures the periodic persisted guard job is scheduled.
     */
    fun ensureJobsScheduled(context: Context) {
        val app = appContext(context)
        val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        if (findPendingJob(js, Constant.JOB_ID_PERIODIC) != null) return
        try {
            val jobService = ComponentName(app.packageName, KeepAliveJobSchedulerService::class.java.name)
            val jobInfo = JobInfo.Builder(Constant.JOB_ID_PERIODIC, jobService)
                .setPeriodic(KeepAliveCompatPolicy.resolvePeriodicJobIntervalMillis(Build.VERSION.SDK_INT))
                .setPersisted(true)
                .build()
            val result = js.schedule(jobInfo)
            LogUtils.d(
                TAG,
                "schedule periodic job ${if (result == JobScheduler.RESULT_SUCCESS) "success" else "fail"}"
            )
        } catch (e: Exception) {
            LogUtils.e(TAG, "ensureJobsScheduled error: $e", e)
        }
    }

    /**
     * Schedules a deduplicated one-shot recovery job with exponential backoff.
     */
    fun scheduleRecoveryJob(context: Context, delayMillis: Long) {
        val app = appContext(context)
        val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        if (findPendingJob(js, Constant.JOB_ID_RECOVERY) != null) {
            return
        }
        try {
            val jobService = ComponentName(app.packageName, KeepAliveJobSchedulerService::class.java.name)
            val jobInfo = JobInfo.Builder(Constant.JOB_ID_RECOVERY, jobService)
                .setMinimumLatency(maxOf(5_000L, delayMillis))
                .setPersisted(true)
                .setBackoffCriteria(TimeUnit.MINUTES.toMillis(1), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            js.schedule(jobInfo)
        } catch (e: Exception) {
            LogUtils.e(TAG, "scheduleRecoveryJob error: $e", e)
        }
    }

    /**
     * Schedules an expedited immediate check on Android 12+ (no-op on lower versions).
     */
    fun scheduleExpeditedCheck(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return
        }
        val app = appContext(context)
        val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        try {
            val jobService = ComponentName(app.packageName, KeepAliveJobSchedulerService::class.java.name)
            val jobInfo = JobInfo.Builder(Constant.JOB_ID_EXPEDITED, jobService)
                .setExpedited(true)
                .build()
            js.schedule(jobInfo)
        } catch (e: Exception) {
            LogUtils.e(TAG, "scheduleExpeditedCheck error: $e", e)
        }
    }

    private fun cancelAllJobs(app: Context) {
        val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        js.cancel(Constant.JOB_ID_PERIODIC)
        js.cancel(Constant.JOB_ID_RECOVERY)
        js.cancel(Constant.JOB_ID_EXPEDITED)
    }

    private fun findPendingJob(js: JobScheduler, jobId: Int): JobInfo? =
        js.allPendingJobs.firstOrNull { it.id == jobId }

    @Synchronized
    private fun registerUserPresentReceiver(app: Context) {
        if (userPresentReceiver != null) return
        try {
            val receiver = KeepAliveReceiver()
            val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(receiver, filter)
            }
            userPresentReceiver = receiver
        } catch (e: Exception) {
            userPresentReceiver = null
            LogUtils.e(TAG, "registerUserPresentReceiver error: $e", e)
        }
    }

    @Synchronized
    private fun unregisterUserPresentReceiver(app: Context) {
        val receiver = userPresentReceiver ?: return
        try {
            app.unregisterReceiver(receiver)
        } catch (e: IllegalArgumentException) {
            LogUtils.e(TAG, "unregisterUserPresentReceiver error: $e", e)
        }
        userPresentReceiver = null
    }

    private fun appContext(context: Context): Context = context.applicationContext ?: context

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    fun openBatteryOptimizationSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            try {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (ignore: Exception) {
                LogUtils.e(TAG, "openBatteryOptimizationSettings error: $ignore", ignore)
            }
        }
    }

    fun getStatusReport(context: Context): String {
        val app = appContext(context)
        val sdk = Build.VERSION.SDK_INT
        val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        val periodic = js != null && findPendingJob(js, Constant.JOB_ID_PERIODIC) != null
        val notifyEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.areNotificationsEnabled() == true
        } else {
            true
        }
        return buildString {
            appendLine("系统版本：Android ${Build.VERSION.RELEASE} (API $sdk)")
            appendLine("兼容策略：${KeepAliveCompatPolicy.describeActiveStrategy(sdk)}")
            appendLine("保活开关：${if (PreferencesManager.isKeepAliveEnabled(app)) "已开启" else "未开启"}")
            append("服务存活：${if (WorkService.isRunning()) "是" else "否"}")
            appendLine("（前台服务：${if (WorkService.isForeground()) "是" else "否"}）")
            appendLine("心跳计数：${WorkService.getHeartbeatCount()}")
            appendLine("周期 Job：${if (periodic) "已挂载" else "未挂载"}")
            appendLine("通知权限：${if (notifyEnabled) "已授权" else "未授权（服务仍运行，通知被隐藏）"}")
            append("忽略电池优化：${if (isIgnoringBatteryOptimizations(app)) "是" else "否"}")
        }
    }
}
