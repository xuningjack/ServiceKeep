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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import jack.com.servicekeep.manager.KeepAliveManager
import jack.com.servicekeep.sample.R
import jack.com.servicekeep.utils.LogUtils
import kotlinx.coroutines.delay

/**
 * Sample console UI built with Jetpack Compose demonstrating `:servicekeep` integration.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        KeepAliveManager.configure(
            KeepAliveConfig(
                heartbeatIntervalMs = Constant.DEFAULT_HEARTBEAT_INTERVAL_MS,
                contentActivityClass = MainActivity::class.java
            )
        )
        KeepAliveManager.setWorkListener { source, count ->
            LogUtils.d("ServiceKeepSample", "Sample business heartbeat #$count (source=$source)")
        }

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    KeepAliveScreen(lifecycleOwner = this)
                }
            }
        }
    }
}

private const val REFRESH_INTERVAL_MS = 2000L

@Composable
fun KeepAliveScreen(lifecycleOwner: LifecycleOwner) {
    val context = LocalContext.current
    var status by remember { mutableStateOf(KeepAliveManager.getStatusReport(context)) }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                status = KeepAliveManager.getStatusReport(context)
                delay(REFRESH_INTERVAL_MS)
            }
        }
    }

    fun startKeepAlive() {
        Toast.makeText(context, R.string.toast_start_service, Toast.LENGTH_SHORT).show()
        KeepAliveManager.startKeepAliveService(context)
        status = KeepAliveManager.getStatusReport(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(context, R.string.toast_notification_denied, Toast.LENGTH_LONG).show()
        }
        startKeepAlive()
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
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineSmall
        )

        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val needPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                if (needPermission) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    startKeepAlive()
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

        Spacer(modifier = Modifier.height(8.dp))
        Text(text = status, style = MaterialTheme.typography.bodyMedium)
    }
}
