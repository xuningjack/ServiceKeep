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
 * Runtime configuration for ServiceKeep.
 */
data class KeepAliveConfig(
    val heartbeatIntervalMs: Long = Constant.DEFAULT_HEARTBEAT_INTERVAL_MS,
    val notificationChannelName: String? = null,
    val notificationTitle: String? = null,
    val notificationText: String? = null,
    val notificationSmallIconRes: Int = R.drawable.ic_stat_keep,
    val contentActivityClass: Class<out Activity>? = null,
    val enableDebugLogging: Boolean = true
) {
    init {
        require(heartbeatIntervalMs >= 1_000L) {
            "heartbeatIntervalMs must be >= 1000ms to avoid excessive battery drain"
        }
    }
}
