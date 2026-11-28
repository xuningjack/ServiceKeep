/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.compat

/**
 * Pure, side-effect-free compatibility policy engine across Android API 21 – 36.
 */
object KeepAliveCompatPolicy {

    /** Legacy native fork only applied below Android 5.0; API 21+ kills entire process groups. */
    @JvmStatic
    fun isLegacyNativeForkSupported(sdkInt: Int): Boolean = sdkInt < 21

    /** Android 8.0+: background service launch requires startForegroundService + startForeground within 5s. */
    @JvmStatic
    fun requiresStartForegroundService(sdkInt: Int): Boolean = sdkInt >= 26

    /** Android 8.0+: notifications must be bound to a NotificationChannel. */
    @JvmStatic
    fun requiresNotificationChannel(sdkInt: Int): Boolean = sdkInt >= 26

    /** Android 9.0+: FOREGROUND_SERVICE permission required. */
    @JvmStatic
    fun requiresForegroundServicePermission(sdkInt: Int): Boolean = sdkInt >= 28

    /** Android 10+: background location requires ACCESS_BACKGROUND_LOCATION and BAL restricts 1px activities. */
    @JvmStatic
    fun restrictsBackgroundActivityLaunch(sdkInt: Int): Boolean = sdkInt >= 29

    /** Android 12+: exact alarms require SCHEDULE_EXACT_ALARM / USE_EXACT_ALARM verification. */
    @JvmStatic
    fun requiresExactAlarmPermissionCheck(sdkInt: Int): Boolean = sdkInt >= 31

    /** Android 12+: starting foreground services from background throws ForegroundServiceStartNotAllowedException. */
    @JvmStatic
    fun hasBackgroundFgsStartRestriction(sdkInt: Int): Boolean = sdkInt >= 31

    /** Android 12+: JobInfo.Builder.setExpedited(true) is supported. */
    @JvmStatic
    fun supportsExpeditedJob(sdkInt: Int): Boolean = sdkInt >= 31

    /** PendingIntent explicit immutability flag (available API 23+, mandatory API 31+). */
    @JvmStatic
    fun requiresImmutablePendingIntentFlag(sdkInt: Int): Boolean = sdkInt >= 23

    /** Android 13+: POST_NOTIFICATIONS requires runtime grant. */
    @JvmStatic
    fun requiresPostNotificationsRuntimePermission(sdkInt: Int): Boolean = sdkInt >= 33

    /** Android 13+: dynamic receivers require RECEIVER_EXPORTED / RECEIVER_NOT_EXPORTED. */
    @JvmStatic
    fun requiresReceiverExportFlags(sdkInt: Int): Boolean = sdkInt >= 33

    /** Android 14+: foreground services must declare an explicit foregroundServiceType. */
    @JvmStatic
    fun requiresExplicitForegroundServiceType(sdkInt: Int): Boolean = sdkInt >= 34

    /** Android 15+: BOOT_COMPLETED receivers cannot launch certain FGS types, and 6-hour timeouts apply to dataSync. */
    @JvmStatic
    fun hasBootCompletedFgsTypeRestrictions(sdkInt: Int): Boolean = sdkInt >= 35

    /** Android 16+: background jobs spawned from foreground services follow standard JobScheduler quotas. */
    @JvmStatic
    fun enforcesStrictBackgroundJobQuotasFromFgs(sdkInt: Int): Boolean = sdkInt >= 36

    /** Android 7.0+ enforces a 15-minute minimum period for periodic jobs; 5 minutes below API 24. */
    @JvmStatic
    fun resolvePeriodicJobIntervalMillis(sdkInt: Int): Long =
        if (sdkInt >= 24) 15 * 60 * 1000L else 5 * 60 * 1000L

    /** Human-readable summary of the active keep-alive strategy for the given SDK level. */
    @JvmStatic
    fun describeActiveStrategy(sdkInt: Int): String {
        if (sdkInt < 21) {
            return "Native fork 双进程守护（本项目已不再支持 Android 5.0 以下）"
        }
        return buildString {
            append("JobScheduler 周期守护")
            when {
                sdkInt < 26 -> append(" + startService/bindService 拉起")
                sdkInt < 31 -> append(" + startForegroundService 前台通知服务")
                else -> {
                    append(" + 前台时 startForegroundService，后台受限降级为 bindService + 单次心跳")
                    if (supportsExpeditedJob(sdkInt)) {
                        append("，支持加急任务")
                    }
                }
            }
            if (requiresExplicitForegroundServiceType(sdkInt)) {
                append("，specialUse 前台服务类型")
            }
            if (hasBootCompletedFgsTypeRestrictions(sdkInt)) {
                append("，onTimeout 超时接力，开机恢复交由 Job 兜底")
            }
            if (enforcesStrictBackgroundJobQuotasFromFgs(sdkInt)) {
                append("，严格遵守后台任务配额")
            }
        }
    }
}
