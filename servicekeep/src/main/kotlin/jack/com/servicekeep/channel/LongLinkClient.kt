/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep.channel

/**
 * Protocol-agnostic long-link SPI for WebSocket, MQTT, gRPC, or custom TCP transports.
 */
interface LongLinkClient {
    fun connect()

    fun disconnect()

    fun onAppForegroundChanged(isForeground: Boolean)

    fun sendHeartbeat(): Boolean

    fun isConnected(): Boolean

    fun getDiagnosisInfo(): String = if (isConnected()) "CONNECTED" else "DISCONNECTED"
}
