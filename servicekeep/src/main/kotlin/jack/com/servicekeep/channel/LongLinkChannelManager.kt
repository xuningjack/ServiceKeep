/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.channel

import jack.com.servicekeep.lifecycle.ProcessForegroundMonitor
import jack.com.servicekeep.utils.LogUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Thread-safe long-link coordinator synchronizing foreground/background transitions
 * and routing push commands across [LongLinkClient] SPI implementations.
 */
class LongLinkChannelManager private constructor() {

    fun interface PushCommandCallback {
        fun onCommandReceived(command: String, payload: ByteArray)
    }

    private data class Subscription(
        val id: Int,
        val commands: Set<String>,
        val callback: PushCommandCallback
    )

    @Volatile
    private var client: LongLinkClient? = null

    private val lifecycleAttached = AtomicBoolean(false)
    private val nextRequestId = AtomicInteger(1)
    private val subscriptions = ConcurrentHashMap<Int, Subscription>()

    private val lifecycleListener = ProcessForegroundMonitor.LifecycleListener { isForeground ->
        LogUtils.d(TAG, "onAppForegroundChanged: isForeground=$isForeground")
        try {
            client?.onAppForegroundChanged(isForeground)
        } catch (t: Throwable) {
            LogUtils.e(TAG, "LongLinkClient.onAppForegroundChanged error: $t", t)
        }
    }

    fun attachClient(longLinkClient: LongLinkClient) {
        client = longLinkClient
        if (lifecycleAttached.compareAndSet(false, true)) {
            ProcessForegroundMonitor.registerListener(lifecycleListener)
        }
        try {
            longLinkClient.connect()
            longLinkClient.onAppForegroundChanged(ProcessForegroundMonitor.isForeground())
        } catch (t: Throwable) {
            LogUtils.e(TAG, "attachClient error: $t", t)
        }
    }

    fun detachClient() {
        try {
            client?.disconnect()
        } catch (t: Throwable) {
            LogUtils.e(TAG, "detachClient error: $t", t)
        } finally {
            client = null
        }
    }

    fun registerPushHandler(command: String, callback: PushCommandCallback): Int =
        registerPushHandler(listOf(command), callback)

    fun registerPushHandler(commands: List<String>, callback: PushCommandCallback): Int {
        val validCommands = commands.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val requestId = nextRequestId.getAndIncrement()
        subscriptions[requestId] = Subscription(requestId, validCommands, callback)
        return requestId
    }

    fun unregisterPushHandler(requestId: Int) {
        subscriptions.remove(requestId)
    }

    fun dispatchCommand(command: String, payload: ByteArray) {
        for (subscription in subscriptions.values) {
            if (subscription.commands.contains(command)) {
                try {
                    subscription.callback.onCommandReceived(command, payload)
                } catch (t: Throwable) {
                    LogUtils.e(TAG, "dispatchCommand error: $t", t)
                }
            }
        }
    }

    fun sendHeartbeatIfConnected(): Boolean {
        val currentClient = client ?: return false
        return try {
            if (!currentClient.isConnected()) {
                currentClient.connect()
            }
            currentClient.sendHeartbeat()
        } catch (t: Throwable) {
            LogUtils.e(TAG, "sendHeartbeatIfConnected error: $t", t)
            false
        }
    }

    fun isConnected(): Boolean = try {
        client?.isConnected() == true
    } catch (_: Throwable) {
        false
    }

    fun getDiagnosisInfo(): String = try {
        client?.getDiagnosisInfo() ?: "NO_CLIENT_ATTACHED"
    } catch (t: Throwable) {
        "ERROR: ${t.message}"
    }

    fun clearAllSubscriptions() {
        subscriptions.clear()
    }

    companion object {
        private const val TAG = "LongLinkChannelManager"

        @JvmStatic
        val instance: LongLinkChannelManager by lazy { LongLinkChannelManager() }
    }
}
