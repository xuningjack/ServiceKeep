/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep

import android.app.Activity

/**
 * Callback invoked on each keep-alive heartbeat (either from the foreground service loop
 * or from a background fallback job window on Android 12+).
 *
 * Implementations should be idempotent and lightweight; offload blocking I/O to your own worker pool.
 */
fun interface KeepAliveWorkListener {
    fun onHeartbeat(triggerSource: String, heartbeatCount: Long)
}

/**
 * Runtime configuration for ServiceKeep v3.0.
 *
 * All v3.0 adaptive throttling properties carry safe defaults for full v2.0 backwards compatibility.
 */
data class KeepAliveConfig(
    val heartbeatIntervalMs: Long = Constant.DEFAULT_HEARTBEAT_INTERVAL_MS,
    val notificationChannelName: String? = null,
    val notificationTitle: String? = null,
    val notificationText: String? = null,
    val notificationSmallIconRes: Int = R.drawable.ic_stat_keep,
    val contentActivityClass: Class<out Activity>? = null,
    val enableDebugLogging: Boolean = true,
    val minForegroundIntervalMs: Long = Constant.DEFAULT_MIN_FOREGROUND_INTERVAL_MS,
    val minBackgroundIntervalMs: Long = Constant.DEFAULT_MIN_BACKGROUND_INTERVAL_MS,
    val backgroundBackoffMultiplier: Double = Constant.DEFAULT_BACKGROUND_BACKOFF_MULTIPLIER,
    val maxBackgroundIntervalMs: Long = Constant.DEFAULT_MAX_BACKGROUND_INTERVAL_MS
) {
    init {
        require(heartbeatIntervalMs >= 1_000L) {
            "heartbeatIntervalMs must be >= 1000ms to avoid excessive battery drain"
        }
        require(minForegroundIntervalMs >= 1_000L) {
            "minForegroundIntervalMs must be >= 1000ms"
        }
        require(minBackgroundIntervalMs >= 1_000L) {
            "minBackgroundIntervalMs must be >= 1000ms"
        }
        require(backgroundBackoffMultiplier >= 1.0) {
            "backgroundBackoffMultiplier must be >= 1.0"
        }
        require(maxBackgroundIntervalMs >= minBackgroundIntervalMs) {
            "maxBackgroundIntervalMs must be >= minBackgroundIntervalMs"
        }
    }
}
