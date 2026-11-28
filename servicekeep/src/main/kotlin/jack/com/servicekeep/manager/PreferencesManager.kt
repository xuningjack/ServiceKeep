/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.manager

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import jack.com.servicekeep.Constant

/**
 * Direct-Boot-aware preference store for keep-alive state.
 *
 * On Android 7.0+ (API 24+), uses Device Protected Storage so locked-boot broadcasts
 * and persisted jobs can read the switch before user unlock without crashing.
 */
object PreferencesManager {

    @JvmStatic
    fun getInstance(): PreferencesManager = this

    fun getSafeStorageContext(context: Context): Context {
        val app = context.applicationContext ?: context
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !app.isDeviceProtectedStorage) {
            app.createDeviceProtectedStorageContext()
        } else {
            app
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        getSafeStorageContext(context).getSharedPreferences(Constant.PREFERENCE_DATA, Context.MODE_PRIVATE)

    fun isKeepAliveEnabled(context: Context): Boolean =
        prefs(context).getBoolean(Constant.PREFERENCE_KEY_KEEP_ALIVE_ENABLED, false)

    fun setKeepAliveEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(Constant.PREFERENCE_KEY_KEEP_ALIVE_ENABLED, enabled).apply()
    }

    fun getHostAppPackageName(context: Context): String =
        prefs(context).getString(Constant.PREFERENCE_KEY_HOST_APP_PACKAGE_NAME, "") ?: ""

    fun setHostAppPackageName(context: Context, packageName: String) {
        prefs(context).edit().putString(Constant.PREFERENCE_KEY_HOST_APP_PACKAGE_NAME, packageName).apply()
    }
}
