/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import jack.com.servicekeep.lifecycle.ProcessForegroundMonitor
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure Android SDK passive/network location keep-alive implementation.
 *
 * Strictly verifies runtime location permissions (including API 29+ background location)
 * using native [Context.checkSelfPermission] with zero third-party dependencies.
 */
class SystemLocationProvider : LocationKeepAliveProvider {

    private val running = AtomicBoolean(false)
    private var locationManager: LocationManager? = null
    private var activeListener: LocationListener? = null

    @SuppressLint("MissingPermission")
    override fun startLocationUpdates(
        context: Context,
        minIntervalMillis: Long,
        listener: (Location) -> Unit
    ) {
        if (running.get()) return
        val appContext = context.applicationContext ?: context
        if (!hasRequiredLocationPermission(appContext)) {
            LogUtils.d(TAG, "skip location updates: required location permission not granted")
            return
        }

        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val provider = when {
            lm.isProviderEnabled(LocationManager.PASSIVE_PROVIDER) -> LocationManager.PASSIVE_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> {
                LogUtils.d(TAG, "skip location updates: no passive/network provider enabled")
                return
            }
        }

        val androidListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                listener(location)
            }

            @Deprecated("Deprecated in Android API 29")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

            override fun onProviderEnabled(provider: String) {}

            override fun onProviderDisabled(provider: String) {}
        }

        try {
            lm.requestLocationUpdates(
                provider,
                minIntervalMillis.coerceAtLeast(60_000L),
                100f,
                androidListener,
                Looper.getMainLooper()
            )
            locationManager = lm
            activeListener = androidListener
            running.set(true)
            LogUtils.d(TAG, "started system location updates via provider=$provider")
        } catch (t: Throwable) {
            LogUtils.e(TAG, "startLocationUpdates error: $t", t)
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopLocationUpdates() {
        if (!running.compareAndSet(true, false)) return
        try {
            activeListener?.let { listener ->
                locationManager?.removeUpdates(listener)
            }
        } catch (t: Throwable) {
            LogUtils.e(TAG, "stopLocationUpdates error: $t", t)
        } finally {
            activeListener = null
            locationManager = null
        }
    }

    override fun isRunning(): Boolean = running.get()

    private fun hasRequiredLocationPermission(context: Context): Boolean {
        val hasFine = hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val hasCoarse = hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!hasFine && !hasCoarse) {
            return false
        }
        if (!ProcessForegroundMonitor.isForeground() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (!hasPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
                return false
            }
        }
        return true
    }

    private fun hasPermission(context: Context, permission: String): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        } else {
            context.packageManager.checkPermission(permission, context.packageName) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    companion object {
        private const val TAG = "SystemLocationProvider"
    }
}
