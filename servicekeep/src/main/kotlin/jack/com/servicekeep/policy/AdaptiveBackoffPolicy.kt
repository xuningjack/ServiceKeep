/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.policy

import jack.com.servicekeep.KeepAliveConfig
import kotlin.math.min
import kotlin.math.pow

/**
 * Pure, side-effect-free adaptive throttling & multi-channel deduplication policy.
 *
 * - Foreground: `max(T_req, T_min_fg)`
 * - Background (adaptive): `min(T_max_bg, max(T_req, T_min_bg) * beta^k)`
 * - Deduplication window: allows firing iff `now - last >= 0.5 * T_poll`
 */
object AdaptiveBackoffPolicy {

    const val DEDUP_WINDOW_RATIO = 0.5
    private const val MAX_BACKOFF_EXPONENT = 20

    @JvmStatic
    fun computeEffectiveIntervalMillis(
        requestedIntervalMillis: Long,
        isForeground: Boolean,
        consecutiveBgTicks: Int,
        config: KeepAliveConfig = KeepAliveConfig(),
        adaptiveEnabled: Boolean = true
    ): Long {
        val safeRequested = requestedIntervalMillis.coerceAtLeast(1_000L)
        if (!adaptiveEnabled) {
            return safeRequested.coerceAtLeast(config.minForegroundIntervalMs)
        }
        return if (isForeground) {
            safeRequested.coerceAtLeast(config.minForegroundIntervalMs)
        } else {
            val baseBg = safeRequested.coerceAtLeast(config.minBackgroundIntervalMs)
            val beta = config.backgroundBackoffMultiplier.coerceAtLeast(1.0)
            val exponent = consecutiveBgTicks.coerceIn(0, MAX_BACKOFF_EXPONENT)
            val scaled = (baseBg.toDouble() * beta.pow(exponent.toDouble())).toLong()
            val bounded = if (scaled <= 0L) config.maxBackgroundIntervalMs else scaled
            min(config.maxBackgroundIntervalMs, bounded)
        }
    }

    @JvmStatic
    fun shouldDispatchInDedupWindow(
        lastDispatchElapsedMillis: Long,
        effectiveIntervalMillis: Long,
        nowElapsedMillis: Long
    ): Boolean {
        if (lastDispatchElapsedMillis <= 0L) {
            return true
        }
        val minGap = (effectiveIntervalMillis * DEDUP_WINDOW_RATIO).toLong().coerceAtLeast(1_000L)
        return (nowElapsedMillis - lastDispatchElapsedMillis) >= minGap
    }
}
