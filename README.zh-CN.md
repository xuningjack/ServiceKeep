# ServiceKeep

[![Android CI](https://github.com/xuningjack/ServiceKeep/actions/workflows/ci.yml/badge.svg)](https://github.com/xuningjack/ServiceKeep/actions/workflows/ci.yml)
[![API](https://img.shields.io/badge/API-21%E2%80%9336-brightgreen.svg)](https://android-arsenal.com/api?level=21)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF.svg?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![JitPack](https://jitpack.io/v/xuningjack/ServiceKeep.svg)](https://jitpack.io/#xuningjack/ServiceKeep)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

**简体中文** | [English](README.md)

轻量级、零第三方依赖的 Android 原生 Service 保活库（`:servicekeep`，v2.0）。面向 **Android 5.0 ~ Android 16（API 21–36）** 提供系统合规的统一驻留架构：**`JobScheduler` 周期与退避守护 + 前台服务（`WorkService`）+ 系统生命周期广播恢复（开机 / Direct Boot / 覆盖安装 / 用户解锁）+ 后台受限优雅降级**。

- **独立库模块（`:servicekeep`）**：纯 Kotlin 实现，**零第三方运行时依赖**（仅使用 Android 原生 SDK + Kotlin 标准库），内置消费者混淆规则与 Manifest 自动合并。
- **示例应用（`:app`）**：基于 **Jetpack Compose**（`Material3` + Edge-to-Edge）构建的实时状态控制台。
- **版本基线**：`minSdk 21`（Android 5.0）· `compileSdk / targetSdk 36`（Android 16）· 满足 16KB 内存页对齐。
- **构建环境**：Gradle 8.9 · AGP 8.7.0 · Kotlin 2.0.21 · JDK 17+。

> 历史版本（v1.x）在 Android 5.0 以下采用 C `fork()` 双进程守护。由于 Android 5.0+ 按进程组（cgroup）整体清理子进程，且遗留 `.so` 不满足 Android 15+ 的 16KB 页对齐要求，v2.0 不再打包它们（`app/jni/` 源码仅保留作历史参考）。

---

## 一、工业界背景与高 DAU 应用实践

在碎片化的 Android 生态中维护高可靠长连接（如 IM 即时通讯通道、实时订单派发推送、MQTT 状态同步），核心在于**顺应各代 Android 系统的后台配额与生命周期规范做分级协同**，而非与系统硬对抗。

本项目所实现的**“分级前台服务提升 + `JobScheduler` 双通道去重守护 + Direct Boot 安全的系统广播恢复 + Android 12–16 后台受限态 `bindService` 无崩溃降级”**架构范式，已在 **美团 App（Meituan，本地生活实时履约与订单配送状态推送）**、**陌陌 App（Momo，高并发 IM 即时通讯长连接与实时消息触达）** 等千万至亿级高 DAU 生产级 Android 应用中被广泛采用与验证，用于在严格遵守各版本系统后台限制与电量策略的前提下，保障核心实时业务通道的持续稳定运行。

---

## 二、安装与快速接入

### 第 1 步：配置 JitPack 仓库

在根项目的 `settings.gradle` / `settings.gradle.kts` 中添加：

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

### 第 2 步：添加依赖

```kotlin
dependencies {
    implementation("com.github.xuningjack:ServiceKeep:2.0.0")
}
```

*（源码集成可直接依赖 `implementation(project(":servicekeep"))`。）*

### 第 3 步：注册业务回调并启动保活

库所需的权限、`WorkService`、`KeepAliveJobSchedulerService` 与 `KeepAliveReceiver` 已在 `:servicekeep` 中声明，会通过 **Manifest Merger 自动合并**，无需手抄大段 XML。

```kotlin
// 1. 可选：自定义心跳周期、前台通知文案及点击跳转 Activity
KeepAliveManager.configure(
    KeepAliveConfig(
        heartbeatIntervalMs = 15_000L,
        notificationTitle = "实时消息服务运行中",
        notificationText = "保持后台连接畅通，点击打开应用",
        contentActivityClass = MainActivity::class.java
    )
)

// 2. 注册需要保活执行的幂等业务逻辑（如长连接心跳检测 / 状态同步）
KeepAliveManager.setWorkListener { triggerSource, heartbeatCount ->
    // 耗时网络/IO 操作请分发至业务自身的协程或线程池
}

// 3. 启动保活（Android 13+ 如需展示前台通知，建议先在界面动态请求 POST_NOTIFICATIONS 权限）
KeepAliveManager.startKeepAliveService(context)

// 4. 停止保活（自动取消全部 Job、注销广播并停止 WorkService）
KeepAliveManager.stopKeepAliveService(context)
```

Java 调用方依然完全兼容：`KeepAliveManager.INSTANCE.startKeepAliveService(context);`。

> **Google Play `specialUse` 上架提示**：作为通用保活基础库，`:servicekeep` 默认声明 `android:foregroundServiceType="specialUse"`。上架 Google Play 前，请在宿主 `AndroidManifest.xml` 中使用 `tools:replace="android:value"` 将 `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 替换为你的真实业务说明；若你的业务属于标准前台服务类型（如 `remoteMessaging`、`connectedDevice`、`location` 等），建议替换为对应标准类型。

---

## 三、版本基线选型（市场占有率）

依据 2026 年 Google Play / Android Studio 平台版本分布（近似值）：

| Android | API | 占比 | Android | API | 占比 |
|---|---|---|---|---|---|
| 16 | 36 | ~25.4% | 12 / 12L | 31/32 | ~9.6% |
| 14 | 34 | ~15.3% | 10 | 29 | ~5.7% |
| 15 | 35 | ~14.7% | 9 | 28 | ~4.0% |
| 13 | 33 | ~11.8% | 5.0 ~ 8.1 | 21~27 | ~2.9% |
| 11 | 30 | ~10.5% | 5.0 以下 | <21 | <0.05% |

结论：`minSdk 21` 覆盖 **>99.9%** 的活跃设备，`targetSdk 36` 确保在最新 Android 15/16 原生设备上行为符合官方最新规范。

---

## 四、项目架构

### 4.1 模块划分与职责

```mermaid
flowchart TD
    subgraph Sample [":app (Jetpack Compose 示例应用)"]
        UI["MainActivity / KeepAliveScreen<br/>Compose 控制台 · 通知权限 · Edge-to-Edge"]
    end
    subgraph Lib [":servicekeep (零依赖核心保活库)"]
        CFG["KeepAliveConfig & KeepAliveWorkListener"]
        RCV["KeepAliveReceiver<br/>开机 / Direct Boot / 覆盖安装 / 解锁"]
        KAM["KeepAliveManager<br/>对外门面 · Job 调度 · 状态报告"]
        POL["KeepAliveCompatPolicy<br/>API 21–36 策略判定引擎"]
        JOB["KeepAliveJobSchedulerService"]
        SM["ServiceManager<br/>分版本安全拉起 · 后台降级 · Bind"]
        WS["WorkService<br/>前台服务 · 单线程心跳执行器"]
        PREF["PreferencesManager<br/>Direct Boot 安全存储"]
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

| 模块 / 文件 | 职责 |
|---|---|
| `servicekeep/.../KeepAliveConfig.kt` | 运行时配置（`KeepAliveConfig`）与函数式业务心跳回调（`KeepAliveWorkListener`），解耦库与宿主业务 |
| `servicekeep/.../manager/KeepAliveManager.kt` | 对外门面：`configure`、`setWorkListener`、`startKeepAliveService`、`stopKeepAliveService`；管理周期/恢复/加急 Job、动态 `USER_PRESENT` 广播、电池优化辅助及 `getStatusReport` |
| `servicekeep/.../manager/ServiceManager.kt` | 按系统版本选择安全启动方式；Android 12+ 后台受限时捕获异常并降级为 `bindService` + 单次心跳 |
| `servicekeep/.../service/WorkService.kt` | 前台服务（通知渠道、`specialUse` 类型）、单线程 `scheduleWithFixedDelay` 心跳循环、`onTimeout` / `onTaskRemoved` 接力 |
| `servicekeep/.../service/KeepAliveJobSchedulerService.kt` | Job 触发后调用 `ServiceManager.needKeepAlive`，并在 `finally` 中保证 `jobFinished` 释放配额 |
| `servicekeep/.../receiver/KeepAliveReceiver.kt` | 处理 `BOOT_COMPLETED`、`LOCKED_BOOT_COMPLETED`、`MY_PACKAGE_REPLACED` 与动态 `USER_PRESENT` |
| `servicekeep/.../compat/KeepAliveCompatPolicy.kt` | 纯静态版本兼容规则判定，覆盖 API 19–36 单元测试 |
| `servicekeep/.../manager/PreferencesManager.kt` | 保活状态持久化；API 24+ 走 `DeviceProtectedStorage`，锁屏开机（Direct Boot）阶段安全可读 |
| `app/.../MainActivity.kt` | Jetpack Compose 示例控制台，演示实时状态巡检、Android 13+ 通知权限引导与电池优化快捷跳转 |

### 4.2 启动与恢复时序

```mermaid
sequenceDiagram
    participant App as 宿主业务 / Compose UI
    participant KAM as KeepAliveManager
    participant SM as ServiceManager
    participant WS as WorkService
    participant JS as JobScheduler
    App->>KAM: configure() + setWorkListener() + startKeepAliveService()
    KAM->>KAM: 持久化开关 + 注册 USER_PRESENT
    KAM->>JS: 调度持久化周期 Job
    KAM->>SM: needKeepAlive(explicitForeground=true)
    alt API < 26
        SM->>WS: startService
    else API 26~30，或 API 31+ 处于前台 / 开机豁免上下文
        SM->>WS: startForegroundService
        WS->>WS: startForeground(specialUse @34+)
    else API 31+ 后台受限 / 被系统拒绝
        SM->>WS: bindService + 单次心跳（优雅降级）
    end
    JS-->>SM: 周期 / 恢复 Job 触发 needKeepAlive
    WS-->>KAM: onTimeout / onTaskRemoved -> 预约去重恢复 Job
```

---

## 五、各 Android 版本兼容方案

| 系统 | API | 关键限制 | 本项目处理 |
|---|---|---|---|
| < 5.0 | <21 | Native `fork()` 可用 | 不再支持（`minSdk 21`），历史 C 源码仅保留参考 |
| 5.0 ~ 5.1 | 21–22 | `killProcessGroup` 连坐清理，fork 失效 | `JobScheduler` 周期持久化守护 + `startService` |
| 6.0 | 23 | Doze / App Standby | 电池优化白名单检测与设置页跳转；`PendingIntent.FLAG_IMMUTABLE` |
| 7.0 ~ 7.1 | 24–25 | 周期 Job ≥15 分钟；Direct Boot | 周期自动对齐 15 分钟且不设冲突 backoff；`DeviceProtectedStorage` |
| 8.0 ~ 8.1 | 26–27 | 后台服务限制；强制通知渠道 | `startForegroundService` + `NotificationChannel`，5 秒内 `startForeground`，失败安全 `stopSelf` |
| 9 | 28 | 需 `FOREGROUND_SERVICE` 权限；待机群组 | 库 Manifest 预置声明；Job 保证 `jobFinished` 保护群组配额 |
| 10 ~ 11 | 29–30 | 分区存储、包可见性 | 显式内部 `ComponentName` 路由，不依赖外部存储 |
| 12 / 12L | 31–32 | 后台禁止启动前台服务；显式 `exported` | 前台判定 + 异常捕获降级 `bindService`；`FOREGROUND_SERVICE_IMMEDIATE`；支持加急 Job |
| 13 | 33 | `POST_NOTIFICATIONS` 运行时权限；广播导出标志 | 启动前请求权限，拒绝仍正常启动服务；`RECEIVER_NOT_EXPORTED` |
| 14 | 34 | 强制声明前台服务类型 | `specialUse` + `FOREGROUND_SERVICE_SPECIAL_USE` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` |
| 15 | 35 | FGS 6 小时超时回调；开机禁启部分 FGS；16KB 页；强制 Edge-to-Edge | 实现 `onTimeout(int,int)` 接力退出防崩溃；零未对齐 `.so`；Compose `safeDrawingPadding()` |
| 16 | 36 | FGS 派生的后台 Job 纳入常规配额管制 | 恢复 Job 去重 + 指数退避，杜绝高频轮询冲刷配额 |

### 能力边界说明

- **强行停止（Force Stop）**：保活**不等于**绕过系统。用户在系统设置中手动“强行停止”应用后，系统会撤销所有 Job、广播与服务，直至用户再次主动打开应用。
- **国产定制 ROM**：小米、华为、OPPO、vivo 等系统存在额外的自启动与后台省电限制，需引导用户开启“自启动”并关闭电池优化限制。

---

## 六、构建与验证

```bash
./gradlew clean testDebugUnitTest :servicekeep:assembleRelease assembleDebug lintDebug
```

- `servicekeep/src/test/` 下的 `KeepAliveCompatPolicyTest` 覆盖 API 19–36 的全部版本判定与配置校验。

---

## 七、开源协议（License）

```text
Copyright 2017-2026 Jack Xu (xuningjack)

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0
```

详见 [LICENSE](LICENSE)。
