/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.utils

import android.content.Context
import android.util.Log

/**
 * Internal logging helper. Toggle via [KeepAliveConfig.enableDebugLogging] or [setLOG].
 */
object LogUtils {

    @Volatile
    private var showLog = true

    @JvmStatic
    fun v(context: Context?, tag: String, msg: String) {
        if (showLog) Log.v(tag, msg)
    }

    @JvmStatic
    fun d(tag: String, msg: String) {
        if (showLog) Log.d(tag, msg)
    }

    @JvmStatic
    fun d(context: Context?, tag: String, msg: String) {
        if (showLog) Log.d(tag, msg)
    }

    @JvmStatic
    fun i(tag: String, msg: String) {
        if (showLog) Log.i(tag, msg)
    }

    @JvmStatic
    fun i(context: Context?, tag: String, msg: String) {
        if (showLog) Log.i(tag, msg)
    }

    @JvmStatic
    fun e(tag: String, msg: String) {
        if (showLog) Log.e(tag, msg)
    }

    @JvmStatic
    fun e(context: Context?, tag: String, msg: String) {
        if (showLog) Log.e(tag, msg)
    }

    @JvmStatic
    fun e(tag: String, msg: String, tr: Throwable?) {
        if (showLog) Log.e(tag, msg, tr)
    }

    @JvmStatic
    fun e(context: Context?, tag: String, msg: String, tr: Throwable?) {
        if (showLog) Log.e(tag, msg, tr)
    }

    @JvmStatic
    fun setLOG(context: Context?, enabled: Boolean) {
        showLog = enabled
    }
}
