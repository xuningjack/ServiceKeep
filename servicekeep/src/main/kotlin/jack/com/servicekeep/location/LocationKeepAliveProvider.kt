/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.location

import android.content.Context
import android.location.Location

/**
 * Zero-dependency SPI for optional low-power location keep-alive providers.
 */
interface LocationKeepAliveProvider {
    fun startLocationUpdates(context: Context, minIntervalMillis: Long, listener: (Location) -> Unit)

    fun stopLocationUpdates()

    fun isRunning(): Boolean
}
