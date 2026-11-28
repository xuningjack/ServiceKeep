# ServiceKeep

[![Android CI](https://github.com/xuningjack/ServiceKeep/actions/workflows/ci.yml/badge.svg)](https://github.com/xuningjack/ServiceKeep/actions/workflows/ci.yml)
[![API](https://img.shields.io/badge/API-21%E2%80%9336-brightgreen.svg)](https://android-arsenal.com/api?level=21)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF.svg?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![JitPack](https://jitpack.io/v/xuningjack/ServiceKeep.svg)](https://jitpack.io/#xuningjack/ServiceKeep)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

[简体中文](README.zh-CN.md) | **English**

A lightweight, zero-dependency Android library (`:servicekeep`) for keeping critical long-running services alive across **Android 5.0 through Android 16 (API 21–36)** using a system-compliant architecture: **periodic `JobScheduler` guard + foreground service (`WorkService`) + lifecycle broadcast recovery (boot / Direct Boot / app update / user unlock) + graceful background degradation**.

- **Library module (`:servicekeep`)**: Pure Kotlin, **zero third-party runtime dependencies** (Android SDK + Kotlin stdlib only), R8 consumer rules & Manifest Merger ready.
- **Sample app (`:app`)**: Interactive status console built with **Jetpack Compose** (`Material3` + Edge-to-Edge).
- **SDK baseline**: `minSdk 21` (Android 5.0) · `compileSdk / targetSdk 36` (Android 16) · 16KB page-size safe.
- **Toolchain**: Gradle 8.9 · AGP 8.7.0 · Kotlin 2.0.21 · JDK 17+.

> Legacy v1.x used a C `fork()` dual-process daemon on Android below 5.0. Since Android 5.0+ cleans up entire process groups via cgroups and Android 15+ enforces 16KB ELF page alignment, v2.0 removes legacy `.so` packaging (historical C sources remain under `app/jni/` for reference only).

---

## 1. Production Background & Real-World Adoption

Maintaining reliable persistent connections (such as IM sockets, real-time order dispatch channels, or MQTT push links) across fragmented Android OS generations requires working *with* platform execution limits rather than fighting them.

This layered architectural pattern—combining **tiered foreground service promotion, deduplicated `JobScheduler` periodic/backoff recovery, Direct-Boot-aware lifecycle receivers, and non-crashing `bindService` degradation under Android 12–16 background restrictions**—is widely adopted in high-DAU production Android applications such as **Meituan** (on-demand delivery & real-time order fulfillment push) and **Momo** (high-concurrency instant messaging & live social connectivity) to keep user-critical real-time channels resilient while respecting system battery and quota policies.

---

## 2. Installation & Quick Start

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

### Step 2: Add the dependency

```kotlin
dependencies {
    implementation("com.github.xuningjack:ServiceKeep:2.0.0")
}
```

*(Or depend on `project(":servicekeep")` directly when building from source.)*

### Step 3: Configure & Start in Kotlin / Java

All required permissions, `WorkService`, `KeepAliveJobSchedulerService`, and `KeepAliveReceiver` are **merged automatically** via Android's Manifest Merger.

```kotlin
// 1. Optional: customize heartbeat interval, notification copy, and tap target Activity
KeepAliveManager.configure(
    KeepAliveConfig(
        heartbeatIntervalMs = 15_000L,
        notificationTitle = "Push Channel Active",
        notificationText = "Real-time messaging service is running",
        contentActivityClass = MainActivity::class.java
    )
)

// 2. Register your idempotent keep-alive work (e.g., socket ping / health check)
KeepAliveManager.setWorkListener { triggerSource, heartbeatCount ->
    // Offload heavy I/O to your own coroutine / thread pool
}

// 3. Start keep-alive (on Android 13+, request POST_NOTIFICATIONS from UI first if notification visibility is desired)
KeepAliveManager.startKeepAliveService(context)

// 4. Stop keep-alive completely (cancels jobs, unregisters receivers, and stops WorkService)
KeepAliveManager.stopKeepAliveService(context)
```

Java callers remain fully supported via `KeepAliveManager.INSTANCE.startKeepAliveService(context);`.

> **Google Play `specialUse` Note**: `:servicekeep` declares `android:foregroundServiceType="specialUse"` by default because it is a general-purpose library. Before publishing to Google Play, override the `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` `<property>` in your app's `AndroidManifest.xml` (using `tools:replace="android:value"`) with your concrete use case, or switch `WorkService` to a standard FGS type (`remoteMessaging`, `connectedDevice`, `location`, etc.) matching your feature.

---

## 3. Version Baseline (Market Share)

Based on the 2026 Google Play / Android Studio platform distribution (approximate):

| Android | API | Share | Android | API | Share |
|---|---|---|---|---|---|
| 16 | 36 | ~25.4% | 12 / 12L | 31/32 | ~9.6% |
| 14 | 34 | ~15.3% | 10 | 29 | ~5.7% |
| 15 | 35 | ~14.7% | 9 | 28 | ~4.0% |
| 13 | 33 | ~11.8% | 5.0 – 8.1 | 21–27 | ~2.9% |
| 11 | 30 | ~10.5% | below 5.0 | <21 | <0.05% |

`minSdk 21` covers **>99.9%** of active Android devices while `targetSdk 36` ensures full compliance with modern Android 15/16 execution rules.

---

## 4. Architecture

### 4.1 Modules & Component Responsibilities

```mermaid
flowchart TD
    subgraph Sample [":app (Jetpack Compose Sample)"]
        UI["MainActivity / KeepAliveScreen<br/>Compose Console · Permission · Edge-to-Edge"]
    end
    subgraph Lib [":servicekeep (Zero-Dependency Library)"]
        CFG["KeepAliveConfig & KeepAliveWorkListener"]
        RCV["KeepAliveReceiver<br/>Boot / Direct Boot / App Update / Unlock"]
        KAM["KeepAliveManager<br/>Public Facade · Job Scheduling · Status Report"]
        POL["KeepAliveCompatPolicy<br/>Pure API 21–36 Strategy Rules"]
        JOB["KeepAliveJobSchedulerService"]
        SM["ServiceManager<br/>Version-Aware Start · Background Fallback · Bind"]
        WS["WorkService<br/>Foreground Service · Heartbeat Executor"]
        PREF["PreferencesManager<br/>Device-Protected Storage"]
    end
    UI --> CFG
    UI --> KAM
    RCV --> KAM
    RCV --> SM
    KAM --> POL
    KAM --> JOB
    KAM --> SM
    JOB --> SM
    SM --> WS
    WS --> CFG
    WS --> PREF
    WS -->|"onTimeout / onTaskRemoved"| KAM
```

| Module / File | Responsibility |
|---|---|
| `servicekeep/.../KeepAliveConfig.kt` | Immutable runtime config (`KeepAliveConfig`) and functional callback (`KeepAliveWorkListener`) decoupling host logic from library internals |
| `servicekeep/.../manager/KeepAliveManager.kt` | Public entry point: `configure`, `setWorkListener`, `startKeepAliveService`, `stopKeepAliveService`; manages periodic, recovery, and expedited jobs, dynamic `USER_PRESENT` receiver, battery-optimization helpers, and `getStatusReport` |
| `servicekeep/.../manager/ServiceManager.kt` | Selects safe launch strategy per OS level; catches background restrictions on Android 12+ and degrades to `bindService` + single heartbeat |
| `servicekeep/.../service/WorkService.kt` | Foreground service (`NotificationChannel`, `specialUse` FGS type), single-thread `scheduleWithFixedDelay` loop, `onTimeout` / `onTaskRemoved` handover |
| `servicekeep/.../service/KeepAliveJobSchedulerService.kt` | Triggers `ServiceManager.needKeepAlive` and guarantees `jobFinished` in `finally` to preserve Standby Bucket quota |
| `servicekeep/.../receiver/KeepAliveReceiver.kt` | Handles `BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, and dynamic `USER_PRESENT` |
| `servicekeep/.../compat/KeepAliveCompatPolicy.kt` | Pure static per-API compatibility rules (unit-tested across API 19–36) |
| `servicekeep/.../manager/PreferencesManager.kt` | Persists the keep-alive switch using `DeviceProtectedStorage` on API 24+ for Direct Boot safety |
| `app/.../MainActivity.kt` | Jetpack Compose console app demonstrating live status inspection, runtime notification permission, and battery settings shortcut |

### 4.2 Start and Recovery Sequence

```mermaid
sequenceDiagram
    participant App as Host App / Compose UI
    participant KAM as KeepAliveManager
    participant SM as ServiceManager
    participant WS as WorkService
    participant JS as JobScheduler
    App->>KAM: configure() + setWorkListener() + startKeepAliveService()
    KAM->>KAM: persist switch + register USER_PRESENT
    KAM->>JS: schedule periodic job (persisted)
    KAM->>SM: needKeepAlive(explicitForeground=true)
    alt API < 26
        SM->>WS: startService
    else API 26-30, or API 31+ in foreground / exempted boot
        SM->>WS: startForegroundService
        WS->>WS: startForeground(specialUse @34+)
    else API 31+ background-restricted / rejected by system
        SM->>WS: bindService + single heartbeat (graceful fallback)
    end
    JS-->>SM: periodic / recovery job triggers needKeepAlive
    WS-->>KAM: onTimeout / onTaskRemoved -> schedule deduplicated recovery job
```

---

## 5. Per-Version Android Compatibility Matrix

| Android | API | Key Platform Restriction | ServiceKeep Implementation |
|---|---|---|---|
| < 5.0 | <21 | Native `fork()` daemon | Dropped (`minSdk 21`); historical C source kept for reference only |
| 5.0 – 5.1 | 21–22 | `killProcessGroup` kills forked children | Periodic persisted `JobScheduler` + `startService` |
| 6.0 | 23 | Doze & App Standby | Battery-optimization check & settings shortcut; `PendingIntent.FLAG_IMMUTABLE` |
| 7.0 – 7.1 | 24–25 | Periodic jobs ≥ 15 min; Direct Boot | 15-min period floor (no illegal backoff on periodic jobs); `DeviceProtectedStorage` |
| 8.0 – 8.1 | 26–27 | Background service limits; Notification channels | `startForegroundService` + `NotificationChannel` within 5s; safe `stopSelf` fallback |
| 9 | 28 | `FOREGROUND_SERVICE` permission; Standby Buckets | Declared in library manifest; guaranteed `jobFinished` release |
| 10 – 11 | 29–30 | Scoped storage & package visibility | Explicit internal `ComponentName` routing; zero external storage dependency |
| 12 / 12L | 31–32 | Background FGS launch ban; explicit `exported` | Foreground check + `RuntimeException` catch -> `bindService` fallback; `FOREGROUND_SERVICE_IMMEDIATE`; expedited job support |
| 13 | 33 | `POST_NOTIFICATIONS`; receiver export flags | Non-blocking runtime permission flow; `RECEIVER_NOT_EXPORTED` |
| 14 | 34 | Mandatory `foregroundServiceType` | `specialUse` + `FOREGROUND_SERVICE_SPECIAL_USE` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` |
| 15 | 35 | FGS 6-hour timeout callbacks; boot FGS limits; 16KB pages; Edge-to-Edge | `onTimeout(int, int)` handover before `RemoteServiceException`; zero unaligned `.so`; Compose `safeDrawingPadding()` |
| 16 | 36 | FGS-spawned background jobs subject to standard quotas | Deduplicated recovery job with exponential backoff; no sub-minute job polling |

### Operational Boundaries

- **Force Stop**: Keep-alive does **not** bypass user intent. If a user explicitly taps "Force Stop" in system settings, Android halts all jobs, alarms, and broadcasts until the user launches the app again.
- **OEM ROMs**: Devices with aggressive vendor power managers (Xiaomi, Huawei, OPPO, vivo, etc.) require users to enable "Auto-start" or unrestrict battery usage in system settings.

---

## 6. Build & Verification

```bash
./gradlew clean testDebugUnitTest :servicekeep:assembleRelease assembleDebug lintDebug
```

- `servicekeep/src/test/` contains unit tests verifying every compatibility rule and configuration constraint across API 19–36.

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
