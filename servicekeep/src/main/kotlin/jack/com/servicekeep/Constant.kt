/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep

/**
 * Core constants for ServiceKeep.
 */
object Constant {

    /** Target service process name (legacy compatibility). */
    const val KEEP_ALIVE_SERVICE_PROCESS_NAME = "com.jack.service"

    /** Service intent action suffix (legacy compatibility). */
    const val PUSH_HOST_SERVICE_INTENT_ACTION_FLAG = ".intent.action.JACK_SERVICE"

    const val PREFERENCE_DATA = "push_preference_data"
    const val PREFERENCE_KEY_HOST_APP_PACKAGE_NAME = "push_preference_host_package_name"

    /** Persisted switch storing whether the user/app enabled keep-alive. */
    const val PREFERENCE_KEY_KEEP_ALIVE_ENABLED = "keep_alive_enabled"

    object ResponseCode {
        const val PUSH_OPEN_FAIL_CODE = 101
    }

    const val MQTT_CLIENT_NAME = "jackPush"
    const val ACTION_START = "$MQTT_CLIENT_NAME.START"
    const val ACTION_STOP = "$MQTT_CLIENT_NAME.STOP"
    const val ACTION_RECONNECT = "$MQTT_CLIENT_NAME.RECONNECT"

    /** Foreground service notification channel ID (Android 8.0+). */
    const val NOTIFICATION_CHANNEL_ID = "service_keep_channel"

    /** Foreground service notification ID. */
    const val NOTIFICATION_ID = 1001

    /** Periodic persisted JobScheduler ID. */
    const val JOB_ID_PERIODIC = 1001

    /** One-shot exponential-backoff recovery JobScheduler ID. */
    const val JOB_ID_RECOVERY = 1002

    /** Expedited immediate JobScheduler ID (Android 12+). */
    const val JOB_ID_EXPEDITED = 1003

    /** Base offset for user-defined multi-job JobScheduler IDs to prevent collisions with guard jobs. */
    const val POLLING_JOB_ID_BASE = 20_000

    /** Base offset for AlarmManager PendingIntent request codes. */
    const val ALARM_REQUEST_CODE_BASE = 30_000

    /** PersistableBundle / Intent extra key for logical polling job ID. */
    const val EXTRA_POLLING_JOB_ID = "sk_polling_job_id"

    /** PersistableBundle / Intent extra key for polling interval in milliseconds. */
    const val EXTRA_POLLING_JOB_INTERVAL = "sk_polling_job_interval"

    /** Default in-service heartbeat interval (15 seconds). */
    const val DEFAULT_HEARTBEAT_INTERVAL_MS = 15_000L

    /** Default minimum foreground polling interval for adaptive throttling (5 seconds). */
    const val DEFAULT_MIN_FOREGROUND_INTERVAL_MS = 5_000L

    /** Default minimum background polling interval for adaptive throttling (15 seconds). */
    const val DEFAULT_MIN_BACKGROUND_INTERVAL_MS = 15_000L

    /** Default exponential backoff multiplier in background. */
    const val DEFAULT_BACKGROUND_BACKOFF_MULTIPLIER = 1.5

    /** Default maximum background polling interval cap (15 minutes). */
    const val DEFAULT_MAX_BACKGROUND_INTERVAL_MS = 15 * 60 * 1_000L
}
