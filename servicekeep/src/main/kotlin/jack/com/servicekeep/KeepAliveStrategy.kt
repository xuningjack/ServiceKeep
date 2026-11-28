/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep

import jack.com.servicekeep.location.LocationKeepAliveProvider

/**
 * Runtime lifecycle & scheduling callback interface for ServiceKeep v3.0.
 */
interface KeepAliveCallback {
    fun onLogInfo(tag: String, message: String) {}

    fun onLogError(tag: String, throwable: Throwable) {}

    /** Invoked when a multi-job polling task fires across any active channel. */
    fun onPollingJob(jobId: Int, intervalMillis: Long, triggerSource: String) {}

    /**
     * Invoked on Android 14/15/16+ when the system triggers [android.app.Service.onTimeout]
     * before stopping the foreground service and handing over to JobScheduler.
     */
    fun onForegroundServiceTimeout(fgsType: Int) {}
}

/**
 * Layered compliance strategy controlling which channels and optional SPIs are active.
 */
data class KeepAliveStrategy(
    /** Enable system-compliant foreground service ([jack.com.servicekeep.service.WorkService]). */
    val enableForegroundService: Boolean = true,

    /** Enable periodic, recovery, and per-job JobScheduler wake-up channels. */
    val enableJobSchedulerWakeUp: Boolean = true,

    /** Enable AlarmManager Doze wake-up fallback (gracefully degrades without exact alarm permission). */
    val enableAlarmWakeUp: Boolean = true,

    /** Enable foreground/background adaptive exponential backoff throttling. */
    val enableAdaptiveThrottling: Boolean = true,

    /** Enable JobInfo.Builder.setOverrideDeadline on per-job polling schedules. */
    val enablePollingJobDeadline: Boolean = true,

    /** Enable optional passive/network location keep-alive SPI (requires host runtime permission). */
    val enableLocationKeepAlive: Boolean = false,

    /** Pluggable location provider SPI; used only when [enableLocationKeepAlive] is true. */
    val locationProvider: LocationKeepAliveProvider? = null
)
