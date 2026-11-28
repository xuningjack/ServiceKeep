# ServiceKeep

[![Android CI](https://github.com/xuningjack/ServiceKeep/actions/workflows/ci.yml/badge.svg)](https://github.com/xuningjack/ServiceKeep/actions/workflows/ci.yml)
[![API](https://img.shields.io/badge/API-21%E2%80%9336-brightgreen.svg)](https://android-arsenal.com/api?level=21)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF.svg?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![JitPack](https://jitpack.io/v/xuningjack/ServiceKeep.svg)](https://jitpack.io/#xuningjack/ServiceKeep)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

[简体中文](README.zh-CN.md) | **English**

A modular, system-compliant Android service resilience & adaptive background scheduling framework (**v3.0**) for **Android 5.0 through Android 16 (API 21–36)**.

Built on a **zero-dependency microkernel (`:servicekeep`) + optional Jetpack/Coroutines extension (`:servicekeep-ktx`) + physically isolated legacy module (`:servicekeep-legacy`)**, ServiceKeep v3.0 fuses:
- **Direct Boot persistence & system lifecycle recovery** (`BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / `USER_PRESENT` + `DeviceProtectedStorage`)
- **Multi-channel adaptive scheduling** (L1 in-process/Coroutines ticker + L2 `JobScheduler` + L3 `AlarmManager` Doze fallback + L4 `WorkService` FGS) with **foreground/background exponential backoff** and a **50% cross-channel deduplication window**
- **Android 12–16 zero-crash protection**: API 31+ `bindService` fallback + deferred FGS auto-resume on foreground return, exact-alarm auto-degradation, and API 35/36 `onTimeout` 6-hour quota handover
- **IPC-isolated Binder execution** (dedicated `HandlerThread` preventing main-thread ANR), **atomic telemetry (`KeepAliveMetrics`)**, and **zero-closed-source SPIs** (`LongLinkClient`, `LocationKeepAliveProvider`)

### Module Overview (Physical Dependency & Compliance Isolation)

| Module | Runtime Dependencies | Google Play Compliance | Purpose |
| :--- | :--- | :---: | :--- |
| **`:servicekeep`** *(required core)* | **Zero third-party dependencies** (Android SDK + Kotlin stdlib only) | 100% Compliant | Microkernel: `KeepAliveManager`, Direct Boot storage, lifecycle broadcasts, `WorkService` (`specialUse` + `onTimeout`), `MultiJobScheduler`, `AdaptiveBackoffPolicy`, `IpcGuardExecutor`, `KeepAliveMetrics`, `LongLinkClient` & `SystemLocationProvider` SPIs |
| **`:servicekeep-ktx`** *(optional, recommended)* | `:servicekeep` + `lifecycle-process` + `kotlinx-coroutines-android` | 100% Compliant | Upgrades L1 ticker to structured Kotlin Coroutines, bridges Jetpack `ProcessLifecycleOwner` into `ProcessForegroundMonitor`, and exposes `StateFlow` / `Flow` telemetry streams |
| **`:servicekeep-legacy`** *(optional, non-Play only)* | `:servicekeep` only | **Non-Play / Legacy Only** | Physically isolates API `< 29` 1-pixel `OnePixelKeepAliveActivity` (auto circuit-broken on API 29+) and `KeepAliveNotificationListenerService` so Google Play builds never merge sensitive Manifest declarations |
| **`:app`** *(sample console)* | `:servicekeep-ktx` + Jetpack Compose (`Material3`) | Demo Host | Interactive diagnostic console showing live `KeepAliveMetrics`, multi-job controls, mock `LongLinkClient` SPI, and Android 12–16 permission shortcuts |

- **SDK baseline**: `minSdk 21` (Android 5.0) · `compileSdk / targetSdk 36` (Android 16) · 16KB ELF page-size safe.
- **Toolchain**: Gradle 8.9 · AGP 8.7.0 · Kotlin 2.0.21 · JDK 17+ (JVM 11 bytecode target for broad host compatibility).

> Legacy v1.x used a C `fork()` dual-process daemon on Android below 5.0. Since Android 5.0+ cleans up entire process groups via cgroups and Android 15+ enforces 16KB page alignment, `.so` packaging was removed since v2.0 (historical C sources remain under `app/jni/` for reference only).

---

## 1. Production Background & Real-World Adoption

Maintaining reliable persistent connections (such as IM sockets, real-time order dispatch channels, or MQTT push links) across fragmented Android OS generations requires working *with* platform execution limits rather than fighting them.

This layered architectural pattern—combining **tiered foreground service promotion, deduplicated `JobScheduler` + `AlarmManager` adaptive scheduling, Direct-Boot-aware lifecycle receivers, IPC-isolated Binder governance, and non-crashing `bindService` degradation + deferred FGS resumption under Android 12–16**—reflects production practices proven across high-DAU Android apps (such as **Meituan**, **Momo**, **Meta**, and **ByteDance**) to keep critical real-time channels resilient while respecting system battery and quota policies.

---

## 2. Installation & Module Selection

### Step 1: Add the JitPack repository

In your root `settings.gradle` / `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

### Step 2: Pick the module combination that fits your app

```kotlin
dependencies {
    // Option A: Minimalist / Java / strict zero-dependency hosts
    implementation("com.github.xuningjack.ServiceKeep:servicekeep:3.0.0")

    // Option B (Recommended for modern Kotlin / Compose / Google Play apps):
    // Pulls in :servicekeep transitively via `api` + Coroutines L1 ticker + ProcessLifecycleOwner + Flows
    implementation("com.github.xuningjack.ServiceKeep:servicekeep-ktx:3.0.0")

    // Option C (Non-Play domestic channels supporting legacy Android 5–9 ONLY):
    // Isolate via Gradle productFlavors so Play builds never merge legacy Manifest entries
    // cnImplementation("com.github.xuningjack.ServiceKeep:servicekeep-legacy:3.0.0")
}
```

*(When building from source, depend on `project(":servicekeep")`, `project(":servicekeep-ktx")`, or `project(":servicekeep-legacy")` directly.)*

### Step 3: Quick Start

All required permissions, `WorkService`, `KeepAliveJobSchedulerService`, and `KeepAliveReceiver` are **merged automatically** via Android's Manifest Merger.

#### Modern v3.0 Setup (`:servicekeep` + `:servicekeep-ktx`)

```kotlin
// 1. Optional (:servicekeep-ktx): enable ProcessLifecycleOwner bridge + Coroutines L1 ticker
KeepAliveKtx.install(application)

// 2. Initialize config, layered strategy, and runtime event callback
KeepAliveManager.initialize(
    context = applicationContext,
    config = KeepAliveConfig(
        heartbeatIntervalMs = 15_000L,
        notificationTitle = "Push Channel Active",
        notificationText = "Real-time messaging service is running",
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
            KeepAliveManager.getLongLinkManager().sendHeartbeatIfConnected()
        }

        override fun onForegroundServiceTimeout(fgsType: Int) {
            // Handed off to JobScheduler automatically
        }
    }
)

// 3. Optional: attach your protocol-agnostic WebSocket / MQTT / TCP LongLinkClient SPI
KeepAliveManager.registerLongLinkClient(myLongLinkClient)

// 4. Start foreground guard + individual adaptive multi-channel jobs
KeepAliveManager.startKeepAliveService(context)
KeepAliveManager.startJob(context, jobId = 101, intervalMillis = 5_000L)

// 5. Stop everything cleanly
KeepAliveManager.stopKeepAliveService(context)
```

#### Backwards-Compatible v2.0 Setup (Pure `:servicekeep`, Zero Dependencies)

```kotlin
KeepAliveManager.configure(KeepAliveConfig(heartbeatIntervalMs = 15_000L))
KeepAliveManager.setWorkListener { triggerSource, heartbeatCount ->
    // Idempotent heartbeat work
}
KeepAliveManager.startKeepAliveService(context)
```

> **Google Play `specialUse` Note**: `:servicekeep` declares `android:foregroundServiceType="specialUse"` by default as a general-purpose library. Before publishing to Google Play, override `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` in your app's `AndroidManifest.xml` (using `tools:replace="android:value"`) with your exact use case, or replace it with a standard FGS type (`remoteMessaging`, `connectedDevice`, `location`, etc.). Never include `:servicekeep-legacy` in Google Play flavors.

---

## 3. Version Baseline & Mathematical Models

### 3.1 2026 Android Market Share Baseline

Based on 2026 Google Play / Android Studio active device distribution (approximate):

| Android | API | Share | Android | API | Share |
| :--- | :---: | :---: | :--- | :---: | :---: |
| 16 | 36 | ~25.4% | 12 / 12L | 31–32 | ~9.6% |
| 14 | 34 | ~15.3% | 10 | 29 | ~5.7% |
| 15 | 35 | ~14.7% | 9 | 28 | ~4.0% |
| 13 | 33 | ~11.8% | 5.0 – 8.1 | 21–27 | ~2.9% |
| 11 | 30 | ~10.5% | below 5.0 | <21 | <0.05% |

`minSdk 21` covers **>99.9%** of active Android devices while `targetSdk 36` guarantees full compliance with Android 15/16 execution policies.

### 3.2 Core Architectural Models

1. **Multi-Channel Parallel Reliability**:
   For complementary channels $\mathcal{S} = \{\text{Ticker/Coroutine}, \text{JobScheduler}, \text{Alarm}, \text{FGS}\}$ with delivery probability $R_i(t \mid \text{API}, S_{\text{app}})$:
   $$R_{\text{sys}}(t) = 1 - \prod_{i \in \mathcal{S}} \Big(1 - R_i(t \mid \text{API}, S_{\text{app}})\Big)$$
2. **Adaptive Exponential Backoff Throttling (`AdaptiveBackoffPolicy`)**:
   Given requested interval $T_{\text{req}}$, foreground floor $T_{\min}^{\text{fg}}$, background floor $T_{\min}^{\text{bg}}$, consecutive background ticks $k \ge 0$, multiplier $\beta \ge 1.0$, and cap $T_{\max}^{\text{bg}}$:
   $$T_{\text{poll}}(k, S_{\text{app}}) = \begin{cases} \max(T_{\text{req}},\ T_{\min}^{\text{fg}}), & S_{\text{app}} = \text{FG} \\ \min\big(T_{\max}^{\text{bg}},\ \max(T_{\text{req}},\ T_{\min}^{\text{bg}}) \cdot \beta^{k}\big), & S_{\text{app}} = \text{BG} \end{cases}$$
   Returning to foreground immediately resets $k \leftarrow 0$ and resumes any deferred FGS start.
3. **50% Cross-Channel Deduplication Window**:
   A channel firing is dispatched iff $\Delta t_{\text{trigger}} = t_{\text{now}} - t_{\text{last}}(j) \ge 0.5 \cdot T_{\text{poll}}(k, S_{\text{app}})$; duplicate triggers within the window are absorbed and counted in `KeepAliveMetrics.deduplicatedTriggers`.

---

## 4. Architecture

### 4.1 Three-Module Microkernel Architecture

```mermaid
flowchart TD
    subgraph Sample [":app (Compose Diagnostic Console)"]
        UI["MainActivity / KeepAliveScreen<br/>Live Metrics · Multi-Job · LongLink Demo"]
    end

    subgraph Ktx [":servicekeep-ktx (Optional Jetpack + Coroutines)"]
        KTX["KeepAliveKtx<br/>ProcessLifecycleOwner Bridge · StateFlow / Metrics Flow"]
        CTK["CoroutineJobTickerFactory (L1 Coroutine Ticker)"]
    end

    subgraph Core [":servicekeep (Zero-Dependency Microkernel)"]
        KAM["KeepAliveManager<br/>Unified Public Facade & Diagnostics"]
        CFG["KeepAliveConfig · KeepAliveStrategy · KeepAliveCallback"]
        MON["ProcessForegroundMonitor<br/>Atomic Activity Lifecycle Counting"]
        IPC["IpcGuardExecutor<br/>Single-Thread Binder Isolator"]
        MJS["MultiJobScheduler + AdaptiveBackoffPolicy<br/>ConcurrentHashMap · Backoff · 50% Dedup · Alarm"]
        SM["ServiceManager<br/>API 21–36 Launch · bindService Fallback · Deferred FGS"]
        WS["WorkService<br/>Foreground Service · onTimeout Handover · Location SPI"]
        JS["KeepAliveJobSchedulerService<br/>Guard Jobs + Multi-Job Wake-up"]
        RCV["KeepAliveReceiver<br/>Boot / Direct Boot / Update / Unlock"]
        PREF["PreferencesManager (DeviceProtectedStorage)"]
        LL["LongLinkChannelManager (LongLinkClient SPI)"]
        MET["KeepAliveMetrics (Atomic Telemetry Center)"]
    end

    subgraph Legacy [":servicekeep-legacy (Optional Non-Play Isolated)"]
        LEG["LegacyKeepAlive · OnePixelKeepAliveActivity (API<29)<br/>KeepAliveNotificationListenerService"]
    end

    UI --> KTX
    UI --> KAM
    KTX --> MON
    KTX --> CTK
    CTK --> MJS
    KAM --> CFG
    KAM --> MON
    KAM --> MJS
    KAM --> SM
    KAM --> IPC
    KAM --> LL
    KAM --> MET
    MON -->|"FG Resume"| SM
    MON -->|"Reset k=0"| MJS
    MON --> LL
    RCV --> KAM
    RCV --> SM
    MJS --> IPC
    MJS --> JS
    MJS --> WS
    JS --> MJS
    JS --> SM
    SM --> WS
    WS --> PREF
    WS --> MET
    WS -->|"onTimeout / onTaskRemoved"| KAM
    LEG --> MON
```

### 4.2 Startup, Background Degradation & Foreground Resume Sequence

```mermaid
sequenceDiagram
    participant App as Host App / Compose UI
    participant KTX as KeepAliveKtx (Optional)
    participant KAM as KeepAliveManager
    participant MJS as MultiJobScheduler
    participant SM as ServiceManager
    participant WS as WorkService
    participant Sys as Android System (API 21–36)

    App->>KTX: install(application)
    KTX->>MJS: setTickerFactory(CoroutineJobTickerFactory)
    App->>KAM: initialize() + startKeepAliveService() + startJob(101, 5000ms)
    KAM->>Sys: schedule persisted periodic Job (via IpcGuardExecutor)
    KAM->>SM: needKeepAlive(explicitForeground=true)
    alt API 26–30, or API 31+ in FG / Battery-Exempt
        SM->>WS: startForegroundService -> startForeground(specialUse @34+)
    else API 31+ Background Restricted
        SM->>SM: mark pendingForegroundStart = true (Metrics.recordFgsDeferred)
        SM->>WS: bindService + single heartbeat fallback (zero crash)
    end
    Note over App,MJS: App enters background -> backoff k increments (T_poll * beta^k)
    Sys-->>WS: onTimeout(startId, fgsType) @ API 35/36
    WS->>KAM: schedule deduplicated recovery Job + callback
    WS->>WS: stopForeground + stopSelf
    Note over App,SM: App returns to foreground -> reset k=0 & resume deferred FGS
    App-->>SM: ProcessForegroundMonitor(FG=true) -> resumePendingForegroundStartIfNeeded()
```

---

## 5. Per-Version Android Compatibility Matrix

| Android | API | Key Platform Restriction | ServiceKeep v3.0 Implementation |
| :--- | :---: | :--- | :--- |
| < 5.0 | <21 | Legacy C `fork()` daemon | Dropped (`minSdk 21`); historical C source kept for reference only |
| 5.0 – 5.1 | 21–22 | `killProcessGroup` kills forked children | Persisted `JobScheduler` + `startService` + Alarm |
| 6.0 | 23 | Doze & App Standby | Battery-optimization helpers; `PendingIntent.FLAG_IMMUTABLE` |
| 7.0 – 7.1 | 24–25 | Periodic jobs ≥ 15 min; Direct Boot | 15-min period floor; `DeviceProtectedStorage` |
| 8.0 – 8.1 | 26–27 | Background service limits; Notification channels | `startForegroundService` + silent `NotificationChannel` within 5s |
| 9 | 28 | `FOREGROUND_SERVICE`; Standby Buckets | Declared in `:servicekeep`; guaranteed `jobFinished` release |
| 10 – 11 | 29–30 | Background Activity Launch (BAL); background location | 1px activity isolated in `:servicekeep-legacy` and circuit-broken at API 29+; strict `ACCESS_BACKGROUND_LOCATION` check |
| 12 / 12L | 31–32 | Background FGS ban; exact alarm permission | `bindService` fallback + deferred FGS auto-resume on FG return; `canScheduleExactAlarms` degradation; `setExpedited(true)` |
| 13 | 33 | `POST_NOTIFICATIONS`; receiver export flags | Non-blocking permission check; `RECEIVER_NOT_EXPORTED` |
| 14 | 34 | Mandatory `foregroundServiceType` | `specialUse` + `FOREGROUND_SERVICE_SPECIAL_USE` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` |
| 15 | 35 | FGS 6-hour `onTimeout`; boot FGS limits; 16KB pages; Edge-to-Edge | `onTimeout(int, int)` handover + telemetry + callback; zero `.so`; Compose `safeDrawingPadding()` |
| 16 | 36 | Strict FGS-spawned background job quotas | Exponential backoff throttling + 50% cross-channel deduplication + deduplicated recovery job |

### Operational Boundaries

- **Force Stop**: Keep-alive does **not** bypass explicit user intent. If a user taps "Force Stop" in system settings, Android halts all jobs, alarms, and broadcasts until the user relaunches the app.
- **OEM ROMs**: Aggressive vendor power managers (Xiaomi, Huawei, OPPO, vivo, etc.) require users to enable "Auto-start" or exempt the app from battery optimization.

---

## 6. Build & Verification

```bash
./gradlew clean testDebugUnitTest :servicekeep:assembleRelease :servicekeep-ktx:assembleRelease :servicekeep-legacy:assembleRelease assembleDebug lintDebug
```

Build outputs:
- `:servicekeep` AAR: `servicekeep/build/outputs/aar/servicekeep-release.aar`
- `:servicekeep-ktx` AAR: `servicekeep-ktx/build/outputs/aar/servicekeep-ktx-release.aar`
- `:servicekeep-legacy` AAR: `servicekeep-legacy/build/outputs/aar/servicekeep-legacy-release.aar`
- Sample Debug APK: `app/build/outputs/apk/debug/app-debug.apk`

Unit tests:
- `servicekeep/src/test/`: `KeepAliveCompatPolicyTest` (API 19–36 rules) & `KeepAliveV3ArchitectureTest` (backoff math, 50% dedup window, multi-job concurrency, foreground signal bridge, `LongLinkClient` SPI routing, atomic metrics)
- `servicekeep-ktx/src/test/`: `KeepAliveKtxTest` (coroutine ticker cancellation & reactive `metricsFlow`)
- `servicekeep-legacy/src/test/`: `LegacyCircuitBreakerTest` (API 29+ BAL circuit-breaker)

---

## 7. License

```text
Copyright 2017-2026 Jack Xu (xuningjack)

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0
```

See [LICENSE](LICENSE) for full details.
