/*
 * Copyright 2017-2026 Jack Xu (xuningjack)
 * Licensed under the Apache License, Version 2.0.
 */
package jack.com.servicekeep

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import jack.com.servicekeep.channel.LongLinkClient
import jack.com.servicekeep.ktx.KeepAliveKtx
import jack.com.servicekeep.manager.KeepAliveManager
import jack.com.servicekeep.metrics.KeepAliveMetrics
import jack.com.servicekeep.sample.R
import jack.com.servicekeep.utils.LogUtils
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Sample diagnostic console built with Jetpack Compose demonstrating `:servicekeep` + `:servicekeep-ktx`.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Upgrade :servicekeep with ProcessLifecycleOwner + Coroutines L1 ticker + reactive Flows
        KeepAliveKtx.install(application)

        KeepAliveManager.initialize(
            context = applicationContext,
            config = KeepAliveConfig(
                heartbeatIntervalMs = Constant.DEFAULT_HEARTBEAT_INTERVAL_MS,
                contentActivityClass = MainActivity::class.java,
                minForegroundIntervalMs = 5_000L,
                minBackgroundIntervalMs = 15_000L,
                backgroundBackoffMultiplier = 1.5,
                maxBackgroundIntervalMs = 15 * 60 * 1_000L
            ),
            strategy = KeepAliveStrategy(
                enableForegroundService = true,
                enableJobSchedulerWakeUp = true,
                enableAlarmWakeUp = true,
                enableAdaptiveThrottling = true
            ),
            callback = object : KeepAliveCallback {
                override fun onPollingJob(jobId: Int, intervalMillis: Long, triggerSource: String) {
                    LogUtils.d(TAG, "MultiJob #$jobId fired via $triggerSource (next=${intervalMillis}ms)")
                    KeepAliveManager.getLongLinkManager().sendHeartbeatIfConnected()
                }

                override fun onForegroundServiceTimeout(fgsType: Int) {
                    LogUtils.d(TAG, "FGS timeout callback received (fgsType=$fgsType), handed off to JobScheduler")
                }
            }
        )

        KeepAliveManager.setWorkListener { source, count ->
            LogUtils.d(TAG, "Sample business heartbeat #$count (source=$source)")
        }

        if (!KeepAliveManager.getLongLinkManager().isConnected()) {
            KeepAliveManager.registerLongLinkClient(DemoLongLinkClient())
        }

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KeepAliveScreen(lifecycleOwner = this)
                }
            }
        }
    }

    companion object {
        private const val TAG = "ServiceKeepSample"
        private const val DEMO_JOB_ID_SOCKET = 101
        private const val DEMO_JOB_ID_SYNC = 102
    }

    /** Sample protocol-agnostic LongLinkClient SPI implementation. */
    private class DemoLongLinkClient : LongLinkClient {
        private val connected = AtomicBoolean(false)
        private val foreground = AtomicBoolean(true)
        private val heartbeats = AtomicLong(0L)

        override fun connect() {
            connected.set(true)
        }

        override fun disconnect() {
            connected.set(false)
        }

        override fun onAppForegroundChanged(isForeground: Boolean) {
            foreground.set(isForeground)
        }

        override fun sendHeartbeat(): Boolean {
            if (!connected.get()) return false
            heartbeats.incrementAndGet()
            return true
        }

        override fun isConnected(): Boolean = connected.get()

        override fun getDiagnosisInfo(): String =
            "CONNECTED(mode=${if (foreground.get()) "FG" else "BG"}, pings=${heartbeats.get()})"
    }
}

private const val REFRESH_INTERVAL_MS = 2000L

@Composable
fun KeepAliveScreen(lifecycleOwner: LifecycleOwner) {
    val context = LocalContext.current
    var status by remember { mutableStateOf(KeepAliveManager.getStatusReport(context)) }
    val isForeground by KeepAliveKtx.foregroundStateFlow().collectAsState()
    val metrics by KeepAliveKtx.metricsFlow(1_000L)
        .collectAsState(initial = KeepAliveMetrics.snapshot())

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                status = KeepAliveManager.getStatusReport(context)
                delay(REFRESH_INTERVAL_MS)
            }
        }
    }

    fun startKeepAliveAndJobs() {
        Toast.makeText(context, R.string.toast_start_service, Toast.LENGTH_SHORT).show()
        KeepAliveManager.startKeepAliveService(context)
        KeepAliveManager.startJob(context, jobId = 101, intervalMillis = 5_000L)
        KeepAliveManager.startJob(context, jobId = 102, intervalMillis = 10_000L)
        status = KeepAliveManager.getStatusReport(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(context, R.string.toast_notification_denied, Toast.LENGTH_LONG).show()
        }
        startKeepAliveAndJobs()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "${stringResource(R.string.app_name)} v3.0",
            style = MaterialTheme.typography.headlineSmall
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "实时遥测面板 (${if (isForeground) "前台模式 FG" else "后台退避 BG"})",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "总触发: ${metrics.totalTriggers} | 节拍/协程: ${metrics.tickerTriggers} | Job: ${metrics.jobSchedulerTriggers} | Alarm: ${metrics.alarmTriggers} | 去重拦截: ${metrics.deduplicatedTriggers}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "FGS 启动: ${metrics.foregroundServiceStarts} | 延迟挂起: ${metrics.foregroundServiceDeferred} | 超时移交: ${metrics.foregroundServiceTimeouts} | IPC 拦截: ${metrics.ipcErrorsIntercepted}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val needPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                if (needPermission) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    startKeepAliveAndJobs()
                }
            }
        ) { Text(stringResource(R.string.btn_start_service)) }

        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                Toast.makeText(context, R.string.toast_stop_service, Toast.LENGTH_SHORT).show()
                KeepAliveManager.stopKeepAliveService(context)
                status = KeepAliveManager.getStatusReport(context)
            }
        ) { Text(stringResource(R.string.btn_stop_service)) }

        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = { status = KeepAliveManager.getStatusReport(context) }
        ) { Text(stringResource(R.string.btn_refresh_status)) }

        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = { KeepAliveManager.openBatteryOptimizationSettings(context) }
        ) { Text(stringResource(R.string.btn_battery_settings)) }

        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = { KeepAliveManager.openExactAlarmSettings(context) }
        ) { Text(stringResource(R.string.btn_exact_alarm_settings)) }

        Spacer(modifier = Modifier.height(8.dp))
        Text(text = status, style = MaterialTheme.typography.bodyMedium)
    }
}
