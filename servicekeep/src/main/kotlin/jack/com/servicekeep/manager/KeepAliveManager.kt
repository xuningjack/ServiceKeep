/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.manager

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import jack.com.servicekeep.Constant
import jack.com.servicekeep.KeepAliveCallback
import jack.com.servicekeep.KeepAliveConfig
import jack.com.servicekeep.KeepAliveStrategy
import jack.com.servicekeep.KeepAliveWorkListener
import jack.com.servicekeep.channel.LongLinkChannelManager
import jack.com.servicekeep.channel.LongLinkClient
import jack.com.servicekeep.compat.KeepAliveCompatPolicy
import jack.com.servicekeep.engine.IpcGuardExecutor
import jack.com.servicekeep.lifecycle.ProcessForegroundMonitor
import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.receiver.KeepAliveReceiver
import jack.com.servicekeep.scheduler.MultiJobScheduler
import jack.com.servicekeep.service.KeepAliveJobSchedulerService
import jack.com.servicekeep.service.WorkService
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified public facade for ServiceKeep v3.0.
 *
 * Combines zero-dependency Android 5.0–16 (API 21–36) compliance:
 * - Direct Boot persistence + lifecycle broadcast recovery
 * - Foreground [WorkService] (`specialUse` + `onTimeout` handover) + `bindService` fallback + deferred FGS resume
 * - Multi-job adaptive exponential backoff + 50% cross-channel deduplication ([MultiJobScheduler])
 * - IPC-isolated Binder execution ([IpcGuardExecutor]) + atomic telemetry ([KeepAliveMetrics]) + [LongLinkClient] SPI
 */
object KeepAliveManager {

    private const val TAG = "KeepAliveManager"

    @Volatile
    private var config: KeepAliveConfig = KeepAliveConfig()

    @Volatile
    private var strategy: KeepAliveStrategy = KeepAliveStrategy()

    @Volatile
    private var workListener: KeepAliveWorkListener? = null

    @Volatile
    private var callback: KeepAliveCallback? = null

    @Volatile
    private var appContextRef: Context? = null

    private var userPresentReceiver: KeepAliveReceiver? = null
    private val lifecycleListenerRegistered = AtomicBoolean(false)

    private val foregroundListener = ProcessForegroundMonitor.LifecycleListener { isForeground ->
        val ctx = appContextRef ?: return@LifecycleListener
        MultiJobScheduler.onForegroundChanged(ctx, isForeground)
        if (isForeground) {
            ServiceManager.resumePendingForegroundStartIfNeeded(ctx)
        }
    }

    /**
     * One-stop v3.0 initialization (optional; v2.0 callers using [configure] + [startKeepAliveService]
     * continue to work identically).
     */
    @JvmStatic
    @JvmOverloads
    fun initialize(
        context: Context,
        config: KeepAliveConfig = KeepAliveConfig(),
        strategy: KeepAliveStrategy = KeepAliveStrategy(),
        callback: KeepAliveCallback? = null
    ) {
        val app = appContext(context)
        appContextRef = app
        configure(config)
        configureStrategy(strategy)
        setCallback(callback)
        attachLifecycleMonitor(app)
        KeepAliveMetrics.markInitialized()
    }

    /** Updates runtime configuration (notification texts, icon, heartbeat interval, backoff limits). */
    @JvmStatic
    fun configure(newConfig: KeepAliveConfig) {
        config = newConfig
        LogUtils.setLOG(null, newConfig.enableDebugLogging)
    }

    @JvmStatic
    fun currentConfig(): KeepAliveConfig = config

    /** Updates layered compliance strategy switches and optional SPIs. */
    @JvmStatic
    fun configureStrategy(newStrategy: KeepAliveStrategy) {
        strategy = newStrategy
    }

    @JvmStatic
    fun currentStrategy(): KeepAliveStrategy = strategy

    /** Registers or clears the business heartbeat callback executed by [WorkService] and [MultiJobScheduler]. */
    @JvmStatic
    fun setWorkListener(listener: KeepAliveWorkListener?) {
        workListener = listener
    }

    @JvmStatic
    fun getWorkListener(): KeepAliveWorkListener? = workListener

    /** Registers or clears the v3.0 structured runtime event callback. */
    @JvmStatic
    fun setCallback(keepAliveCallback: KeepAliveCallback?) {
        callback = keepAliveCallback
    }

    @JvmStatic
    fun getCallback(): KeepAliveCallback? = callback

    /** Starts an individual adaptive multi-channel polling job by logical [jobId]. */
    @JvmStatic
    fun startJob(context: Context, jobId: Int, intervalMillis: Long) {
        val app = appContext(context)
        appContextRef = app
        attachLifecycleMonitor(app)
        KeepAliveMetrics.markInitialized()
        MultiJobScheduler.startJob(app, jobId, intervalMillis)
    }

    /** Stops a single multi-channel polling job by logical [jobId]. */
    @JvmStatic
    fun stopJob(context: Context, jobId: Int) {
        MultiJobScheduler.stopJob(appContext(context), jobId)
    }

    /** Stops all active multi-channel polling jobs. */
    @JvmStatic
    fun stopAllJobs(context: Context) {
        MultiJobScheduler.stopAllJobs(appContext(context))
    }

    /** Returns the currently active multi-job logical IDs. */
    @JvmStatic
    fun getActiveJobIds(): Set<Int> = MultiJobScheduler.getActiveJobIds()

    /** Attaches a protocol-agnostic [LongLinkClient] SPI synchronized with foreground/background state. */
    @JvmStatic
    fun registerLongLinkClient(client: LongLinkClient) {
        LongLinkChannelManager.instance.attachClient(client)
    }

    @JvmStatic
    fun getLongLinkManager(): LongLinkChannelManager = LongLinkChannelManager.instance

    /** Returns an atomic snapshot of all scheduling & health telemetry counters. */
    @JvmStatic
    fun getMetricsSnapshot(): KeepAliveMetrics.MetricsSnapshot = KeepAliveMetrics.snapshot()

    @JvmStatic
    fun isAppForeground(): Boolean = ProcessForegroundMonitor.isForeground()

    @Deprecated("Use stopKeepAliveService(context)", ReplaceWith("stopKeepAliveService(context)"))
    fun stopKeepAliveSerice(context: Context?) {
        stopKeepAliveService(context)
    }

    /**
     * Stops keep-alive, cancels all scheduled jobs (guard + multi-jobs), unregisters receivers,
     * and stops [WorkService].
     */
    @JvmStatic
    fun stopKeepAliveService(context: Context?) {
        if (context == null) return
        val app = appContext(context)
        PreferencesManager.setKeepAliveEnabled(app, false)
        unregisterUserPresentReceiver(app)
        MultiJobScheduler.stopAllJobs(app)
        cancelAllGuardJobs(app)
        ServiceManager.stopAndUnbindWorkService(app)
    }

    /**
     * Enables and starts the keep-alive service and periodic [JobScheduler] guard.
     */
    @JvmStatic
    fun startKeepAliveService(context: Context?) {
        if (context == null) {
            LogUtils.e(TAG, "initService context is null")
            return
        }
        val app = appContext(context)
        appContextRef = app
        attachLifecycleMonitor(app)
        KeepAliveMetrics.markInitialized()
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
     * Idempotently ensures the periodic persisted guard job is scheduled (offloaded to IPC thread).
     */
    @JvmStatic
    fun ensureJobsScheduled(context: Context) {
        if (!strategy.enableJobSchedulerWakeUp) return
        val app = appContext(context)
        IpcGuardExecutor.post {
            val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return@post
            if (findPendingJob(js, Constant.JOB_ID_PERIODIC) != null) return@post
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
        }
    }

    /**
     * Schedules a deduplicated one-shot recovery job with exponential backoff.
     */
    @JvmStatic
    fun scheduleRecoveryJob(context: Context, delayMillis: Long) {
        if (!strategy.enableJobSchedulerWakeUp) return
        val app = appContext(context)
        IpcGuardExecutor.post {
            val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return@post
            if (findPendingJob(js, Constant.JOB_ID_RECOVERY) != null) return@post
            val jobService = ComponentName(app.packageName, KeepAliveJobSchedulerService::class.java.name)
            val jobInfo = JobInfo.Builder(Constant.JOB_ID_RECOVERY, jobService)
                .setMinimumLatency(maxOf(5_000L, delayMillis))
                .setPersisted(true)
                .setBackoffCriteria(TimeUnit.MINUTES.toMillis(1), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            js.schedule(jobInfo)
        }
    }

    /**
     * Schedules an expedited immediate check on Android 12+ (no-op on lower versions).
     */
    @JvmStatic
    fun scheduleExpeditedCheck(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !strategy.enableJobSchedulerWakeUp) {
            return
        }
        val app = appContext(context)
        IpcGuardExecutor.post {
            val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return@post
            val jobService = ComponentName(app.packageName, KeepAliveJobSchedulerService::class.java.name)
            val jobInfo = JobInfo.Builder(Constant.JOB_ID_EXPEDITED, jobService)
                .setExpedited(true)
                .build()
            js.schedule(jobInfo)
        }
    }

    private fun attachLifecycleMonitor(app: Context) {
        (app as? Application)?.let { ProcessForegroundMonitor.register(it) }
        if (lifecycleListenerRegistered.compareAndSet(false, true)) {
            ProcessForegroundMonitor.registerListener(foregroundListener)
        }
    }

    private fun cancelAllGuardJobs(app: Context) {
        IpcGuardExecutor.post {
            val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return@post
            js.cancel(Constant.JOB_ID_PERIODIC)
            js.cancel(Constant.JOB_ID_RECOVERY)
            js.cancel(Constant.JOB_ID_EXPEDITED)
        }
    }

    private fun findPendingJob(js: JobScheduler, jobId: Int): JobInfo? = try {
        js.allPendingJobs.firstOrNull { it.id == jobId }
    } catch (_: Throwable) {
        null
    }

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
            KeepAliveMetrics.recordIpcError()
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

    @JvmStatic
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true
        }
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun hasPostNotificationsPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true
        }
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    @JvmStatic
    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true
        }
        return try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.canScheduleExactAlarms() == true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic
    fun openBatteryOptimizationSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            openAppDetailsSettings(context)
        }
    }

    @JvmStatic
    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        openAppDetailsSettings(context)
    }

    private fun openAppDetailsSettings(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (ignore: Exception) {
            LogUtils.e(TAG, "openAppDetailsSettings error: $ignore", ignore)
        }
    }

    @JvmStatic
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
        val metrics = KeepAliveMetrics.snapshot()
        val activeJobs = MultiJobScheduler.getActiveJobIds()
        val longLinkInfo = LongLinkChannelManager.instance.getDiagnosisInfo()

        return buildString {
            appendLine("系统版本：Android ${Build.VERSION.RELEASE} (API $sdk)")
            appendLine("兼容策略：${KeepAliveCompatPolicy.describeActiveStrategy(sdk)}")
            appendLine("前后台态：${if (ProcessForegroundMonitor.isForeground()) "前台 (FG)" else "后台 (BG)"}")
            appendLine("保活开关：${if (PreferencesManager.isKeepAliveEnabled(app)) "已开启" else "未开启"}")
            append("服务存活：${if (WorkService.isRunning()) "是" else "否"}")
            appendLine("（前台服务：${if (WorkService.isForeground()) "是" else "否"}，挂起待补拉：${if (ServiceManager.hasPendingForegroundStart()) "是" else "否"}）")
            appendLine("心跳计数：${WorkService.getHeartbeatCount()} | 活跃多路任务：${if (activeJobs.isEmpty()) "无" else activeJobs.sorted().joinToString()}")
            appendLine("长连接 SPI：$longLinkInfo")
            appendLine("周期 Job：${if (periodic) "已挂载" else "未挂载"} | 精确闹钟：${if (canScheduleExactAlarms(app)) "已授权" else "自动降级"}")
            appendLine("通知权限：${if (notifyEnabled && hasPostNotificationsPermission(app)) "已授权" else "未授权（服务仍运行，通知被隐藏）"}")
            appendLine("忽略电池优化：${if (isIgnoringBatteryOptimizations(app)) "是" else "否"}")
            append(
                "遥测统计：总触发=${metrics.totalTriggers} (节拍=${metrics.tickerTriggers}, Job=${metrics.jobSchedulerTriggers}, Alarm=${metrics.alarmTriggers}, FGS循环=${metrics.foregroundLoopTriggers}) | 去重=${metrics.deduplicatedTriggers} | FGS启动=${metrics.foregroundServiceStarts}/延迟=${metrics.foregroundServiceDeferred}/超时=${metrics.foregroundServiceTimeouts} | IPC拦截=${metrics.ipcErrorsIntercepted}"
            )
        }
    }
}
