# ServiceKeep

[![Android CI](https://github.com/xuningjack/ServiceKeep/actions/workflows/ci.yml/badge.svg)](https://github.com/xuningjack/ServiceKeep/actions/workflows/ci.yml)
[![API](https://img.shields.io/badge/API-21%E2%80%9336-brightgreen.svg)](https://android-arsenal.com/api?level=21)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF.svg?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![JitPack](https://jitpack.io/v/xuningjack/ServiceKeep.svg)](https://jitpack.io/#xuningjack/ServiceKeep)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

**简体中文** | [English](README.md)

面向 **Android 5.0 ~ Android 16（API 21–36）** 的模块化、系统合规 Android 服务驻留与自适应多通道调度框架（**v3.0**）。

项目采用 **“真·零依赖微内核（`:servicekeep`）+ 可选 Jetpack/协程扩展（`:servicekeep-ktx`）+ 物理隔离旧设备兼容层（`:servicekeep-legacy`）”** 三模块架构，核心融合：
- **Direct Boot 安全持久化与系统生命周期自恢复**：`DeviceProtectedStorage` + `BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / `USER_PRESENT` 广播闭环；
- **多通道并联自适应调度**：L1 进程内/协程节拍器 + L2 `JobScheduler` + L3 `AlarmManager` Doze 补偿 + L4 `WorkService` 前台服务，内置**前后台指数退避节流**与 **50% 跨通道幂等去重时间窗**；
- **Android 12–16 零崩溃兜底**：API 31+ 后台受限态 **`bindService` 单次心跳降级 + 挂起标记回前台自动补拉 FGS**、精确闹钟权限自动检测与降级、API 35/36 `onTimeout` 6 小时配额无损移交；
- **企业级稳定性与可扩展性**：独立单线程 `HandlerThread` Binder IPC 隔离（防主线程 ANR）、原子健康度遥测中心（`KeepAliveMetrics`）、零闭源依赖的通用长连接 SPI（`LongLinkClient`）与原生定位 SPI（`SystemLocationProvider`）。

### 模块划分与合规物理隔离

| 模块 | 运行时依赖 | Google Play 合规 | 核心职责 |
| :--- | :--- | :---: | :--- |
| **`:servicekeep`** *（必选微内核）* | **零第三方运行时依赖**（仅 Android SDK + Kotlin 标准库） | 100% 合规 | 统一门面 `KeepAliveManager`、Direct Boot 持久化、开机/更新/解锁广播、`WorkService`（`specialUse` + `onTimeout`）、多任务 `MultiJobScheduler`、`AdaptiveBackoffPolicy`、`IpcGuardExecutor`、`KeepAliveMetrics`、`LongLinkClient` & `SystemLocationProvider` SPI |
| **`:servicekeep-ktx`** *（可选·推荐标配）* | `:servicekeep` + `lifecycle-process` + `kotlinx-coroutines-android` | 100% 合规 | 桥接 Jetpack `ProcessLifecycleOwner` 补全前后台感知、将 L1 节拍器无缝升级为结构化协程、提供 `StateFlow` / `Flow` 响应式遥测与状态流 |
| **`:servicekeep-legacy`** *（可选·仅非 Play 渠道）* | 仅 `:servicekeep` | **仅限非 Play / 老旧渠道** | 物理隔离 API `< 29` 的 1 像素 `OnePixelKeepAliveActivity`（API 29+ 强熔断）与 `KeepAliveNotificationListenerService`，避免污染 Google Play 宿主的合并 Manifest |
| **`:app`** *（诊断控制台）* | `:servicekeep-ktx` + Jetpack Compose（`Material3`） | 演示宿主 | 实时展示 `KeepAliveMetrics` 遥测面板、多路任务启停、模拟 `LongLinkClient` SPI 联动及通知/电池/精确闹钟权限跳转 |

- **版本基线**：`minSdk 21`（Android 5.0）· `compileSdk / targetSdk 36`（Android 16）· 满足 16KB 内存页对齐。
- **构建环境**：Gradle 8.9 · AGP 8.7.0 · Kotlin 2.0.21 · JDK 17+（JVM 11 字节码目标，最大化兼容各类存量宿主）。

> 历史版本（v1.x）在 Android 5.0 以下采用 C `fork()` 双进程守护。由于 Android 5.0+ 按进程组（cgroup）整体清理子进程且 Android 15+ 强制要求 16KB ELF 页对齐，v2.0 起已移除 `.so` 打包（`app/jni/` 仅保留作历史参考）。

---

## 一、工业界背景与高 DAU 架构实践

在碎片化的 Android 生态中维护高可靠长连接（如 IM 即时通讯通道、实时订单履约推送、MQTT 状态同步），核心在于**顺应各代 Android 系统的后台配额与生命周期规范做分级协同**，而非与系统硬对抗。

本项目融合了高 DAU 生产级 Android 应用（**美团**本地生活实时履约推送、**陌陌**高并发 IM 长连接、**Meta** 前后台自适应能耗退避与解耦 SPI、**字节跳动** IPC 防 ANR 异步治理与 OS 分层策略矩阵）的工程范式，在严格遵守各代系统电量与配额红线的前提下，保障关键业务通道稳定在线。

---

## 二、安装与模块选配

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

### 第 2 步：按宿主场景选择模块组合

```kotlin
dependencies {
    // 场景 A：极简 / Java / 严控包体积 / 零第三方依赖宿主
    implementation("com.github.xuningjack.ServiceKeep:servicekeep:3.0.0")

    // 场景 B（主流推荐）：现代 Kotlin / Jetpack / Compose / Google Play 全球发布宿主
    // （通过 api 自动传递依赖 :servicekeep，一行即获得协程节拍器 + ProcessLifecycleOwner + Flow）
    implementation("com.github.xuningjack.ServiceKeep:servicekeep-ktx:3.0.0")

    // 场景 C（仅限国内非 Google Play 渠道兼容 Android 5–9 老旧设备）：通过多渠道 Flavor 物理隔离
    // cnImplementation("com.github.xuningjack.ServiceKeep:servicekeep-legacy:3.0.0")
}
```

*（源码集成可直接依赖 `project(":servicekeep")`、`project(":servicekeep-ktx")` 或 `project(":servicekeep-legacy")`。）*

### 第 3 步：快速接入

库所需的权限、`WorkService`、`KeepAliveJobSchedulerService` 与 `KeepAliveReceiver` 已通过 **Manifest Merger 自动合并**。

#### v3.0 推荐接入方式（`:servicekeep` + `:servicekeep-ktx`）

```kotlin
// 1. 可选（:servicekeep-ktx）：挂载 ProcessLifecycleOwner + 升级 L1 协程高精度节拍器
KeepAliveKtx.install(application)

// 2. 初始化运行时配置、分层策略与事件回调
KeepAliveManager.initialize(
    context = applicationContext,
    config = KeepAliveConfig(
        heartbeatIntervalMs = 15_000L,
        notificationTitle = "实时消息服务运行中",
        notificationText = "保持后台连接畅通，点击打开应用",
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
            // 系统触发 6 小时配额超时，已自动停机并移交 JobScheduler 续接
        }
    }
)

// 3. 可选：注入协议无关的长连接 SPI（WebSocket / MQTT / gRPC / 自研 TCP）
KeepAliveManager.registerLongLinkClient(myLongLinkClient)

// 4. 启动常驻保活守护 + 按 jobId 启动多路自适应轮询任务
KeepAliveManager.startKeepAliveService(context)
KeepAliveManager.startJob(context, jobId = 101, intervalMillis = 5_000L)

// 5. 彻底停止保活、多路任务与全部系统调度
KeepAliveManager.stopKeepAliveService(context)
```

#### v2.0 极简零依赖接入方式（100% 向后兼容）

```kotlin
KeepAliveManager.configure(KeepAliveConfig(heartbeatIntervalMs = 15_000L))
KeepAliveManager.setWorkListener { triggerSource, heartbeatCount ->
    // 幂等心跳业务逻辑
}
KeepAliveManager.startKeepAliveService(context)
```

> **Google Play 上架合规提示**：
> 1. 作为通用库，`:servicekeep` 默认声明 `android:foregroundServiceType="specialUse"`。上架 Google Play 前，请在宿主 `AndroidManifest.xml` 中通过 `tools:replace="android:value"` 将 `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` 替换为具体业务用途，或改为标准类型（`remoteMessaging`、`connectedDevice`、`location` 等）。
> 2. **切勿在 Google Play 渠道引入 `:servicekeep-legacy`**，以保持合并后的 Manifest 零 1 像素 Activity 与零通知监听声明。

---

## 三、版本基线与核心数理模型

### 3.1 2026 Android 市场占有率基线

依据 2026 年 Google Play / Android Studio 活跃设备统计（近似值）：

| Android | API | 占比 | Android | API | 占比 |
| :--- | :---: | :---: | :--- | :---: | :---: |
| 16 | 36 | ~25.4% | 12 / 12L | 31–32 | ~9.6% |
| 14 | 34 | ~15.3% | 10 | 29 | ~5.7% |
| 15 | 35 | ~14.7% | 9 | 28 | ~4.0% |
| 13 | 33 | ~11.8% | 5.0 ~ 8.1 | 21–27 | ~2.9% |
| 11 | 30 | ~10.5% | 5.0 以下 | <21 | <0.05% |

`minSdk 21` 覆盖 **>99.9%** 活跃设备，`targetSdk 36` 满足 Android 15/16 最新合规要求。

### 3.2 核心调度数理模型

1. **多通道并联冗余可靠性模型**：
   将调度拆解为 4 个互补层级 $\mathcal{S} = \{\text{Ticker/Coroutine}, \text{JobScheduler}, \text{Alarm}, \text{FGS}\}$，综合触达可靠性为：
   $$R_{\text{sys}}(t) = 1 - \prod_{i \in \mathcal{S}} \Big(1 - R_i(t \mid \text{API}, S_{\text{app}})\Big)$$
2. **前后台自适应指数退避节流（`AdaptiveBackoffPolicy`）**：
   设请求周期 $T_{\text{req}}$、前台下界 $T_{\min}^{\text{fg}}$、后台下界 $T_{\min}^{\text{bg}}$、后台连续触发次数 $k \ge 0$、退避因子 $\beta \ge 1.0$、后台上界 $T_{\max}^{\text{bg}}$：
   $$T_{\text{poll}}(k, S_{\text{app}}) = \begin{cases} \max(T_{\text{req}},\ T_{\min}^{\text{fg}}), & S_{\text{app}} = \text{FG} \\ \min\big(T_{\max}^{\text{bg}},\ \max(T_{\text{req}},\ T_{\min}^{\text{bg}}) \cdot \beta^{k}\big), & S_{\text{app}} = \text{BG} \end{cases}$$
   应用切回前台时立即复位 $k \leftarrow 0$，并自动补拉起挂起的前台服务。
3. **50% 跨通道幂等去重时间窗**：
   仅当 $\Delta t_{\text{trigger}} = t_{\text{now}} - t_{\text{last}}(j) \ge 0.5 \cdot T_{\text{poll}}(k, S_{\text{app}})$ 时放行回调；窗口内的并发重复唤醒自动吸收并计入 `KeepAliveMetrics.deduplicatedTriggers`。

---

## 四、三模块微内核架构

### 4.1 模块组件拓扑图

```mermaid
flowchart TD
    subgraph Sample [":app (Compose 诊断控制台)"]
        UI["MainActivity / KeepAliveScreen<br/>实时遥测 · 多任务启停 · 长连接 SPI 演示"]
    end

    subgraph Ktx [":servicekeep-ktx (可选 Jetpack + 协程扩展)"]
        KTX["KeepAliveKtx<br/>ProcessLifecycleOwner 桥接 · StateFlow / Metrics Flow"]
        CTK["CoroutineJobTickerFactory (L1 协程节拍器)"]
    end

    subgraph Core [":servicekeep (零第三方依赖微内核)"]
        KAM["KeepAliveManager<br/>统一对外门面与诊断报告"]
        CFG["KeepAliveConfig · KeepAliveStrategy · KeepAliveCallback"]
        MON["ProcessForegroundMonitor<br/>原子计数前后台监控"]
        IPC["IpcGuardExecutor<br/>单线程 Binder 防 ANR 隔离"]
        MJS["MultiJobScheduler + AdaptiveBackoffPolicy<br/>多 jobId · 指数退避 · 50% 去重 · Alarm"]
        SM["ServiceManager<br/>API 21–36 安全拉起 · bindService 降级 · 挂起补拉"]
        WS["WorkService<br/>前台服务 · onTimeout 移交 · 定位 SPI"]
        JS["KeepAliveJobSchedulerService<br/>守护 Job + 多路轮询 Job"]
        RCV["KeepAliveReceiver<br/>开机 / Direct Boot / 覆盖安装 / 解锁"]
        PREF["PreferencesManager (DeviceProtectedStorage)"]
        LL["LongLinkChannelManager (LongLinkClient SPI)"]
        MET["KeepAliveMetrics (原子遥测中心)"]
    end

    subgraph Legacy [":servicekeep-legacy (可选·非 Play 隔离模块)"]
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
    MON -->|"回前台补拉"| SM
    MON -->|"复位 k=0"| MJS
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

### 4.2 启动、后台受限降级与回前台补拉时序

```mermaid
sequenceDiagram
    participant App as 宿主应用 / Compose UI
    participant KTX as KeepAliveKtx (可选)
    participant KAM as KeepAliveManager
    participant MJS as MultiJobScheduler
    participant SM as ServiceManager
    participant WS as WorkService
    participant Sys as Android System (API 21–36)

    App->>KTX: install(application)
    KTX->>MJS: setTickerFactory(CoroutineJobTickerFactory)
    App->>KAM: initialize() + startKeepAliveService() + startJob(101, 5000ms)
    KAM->>Sys: 经 IpcGuardExecutor 异步注册持久化周期 Job
    KAM->>SM: needKeepAlive(explicitForeground=true)
    alt API 26–30，或 API 31+ 处于前台 / 电池白名单
        SM->>WS: startForegroundService -> startForeground(specialUse @34+)
    else API 31+ 后台受限态
        SM->>SM: 标记 pendingForegroundStart=true (记录延迟指标)
        SM->>WS: bindService + 单次心跳救急（零崩溃）
    end
    Note over App,MJS: 应用退至后台 -> k 递增触发指数退避 T_poll * beta^k
    Sys-->>WS: onTimeout(startId, fgsType) @ API 35/36
    WS->>KAM: 预约去重恢复 Job + 触发超时回调
    WS->>WS: stopForeground + stopSelf 释放配额
    Note over App,SM: 应用切回前台 -> 复位 k=0 并自动补拉起挂起的前台服务
    App-->>SM: ProcessForegroundMonitor(FG=true) -> resumePendingForegroundStartIfNeeded()
```

---

## 五、各 Android 版本兼容矩阵（API 21–36）

| 系统 | API | 关键平台限制 | ServiceKeep v3.0 适配实现 |
| :--- | :---: | :--- | :--- |
| < 5.0 | <21 | Native `fork()` 双进程 | 不再支持（`minSdk 21`），历史 C 源码仅保留参考 |
| 5.0 ~ 5.1 | 21–22 | `killProcessGroup` 连坐清理 | 持久化 `JobScheduler` + `startService` + Alarm |
| 6.0 | 23 | Doze / App Standby | 电池优化白名单检测与设置页跳转；`PendingIntent.FLAG_IMMUTABLE` |
| 7.0 ~ 7.1 | 24–25 | 周期 Job ≥ 15 分钟；Direct Boot | 周期下限对齐 15 分钟；`DeviceProtectedStorage` 锁屏可读 |
| 8.0 ~ 8.1 | 26–27 | 后台服务限制；强制通知渠道 | `startForegroundService` + 静默 `NotificationChannel`，5 秒内晋升 |
| 9 | 28 | `FOREGROUND_SERVICE`；待机群组 | `:servicekeep` 预置声明；`finally` 保证 `jobFinished` 保护配额 |
| 10 ~ 11 | 29–30 | 后台启动 Activity（BAL）；后台定位独立权限 | 1 像素独立隔离在 `:servicekeep-legacy` 且 API 29+ 自动熔断；定位严格校验 `ACCESS_BACKGROUND_LOCATION` |
| 12 / 12L | 31–32 | 后台禁止拉起 FGS；精确闹钟授权 | 后台降级 `bindService` + 挂起标记回前台自动补拉；`canScheduleExactAlarms` 自动降级；支持 `setExpedited(true)` |
| 13 | 33 | `POST_NOTIFICATIONS`；动态广播导出标志 | 非阻塞通知权限检测；`RECEIVER_NOT_EXPORTED` |
| 14 | 34 | 强制声明 `foregroundServiceType` | `specialUse` + `FOREGROUND_SERVICE_SPECIAL_USE` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` |
| 15 | 35 | FGS 6 小时 `onTimeout`；开机 FGS 限制；16KB 页；Edge-to-Edge | `onTimeout(int, int)` 主动停机 + 遥测回调 + Job 接力；零 `.so`；Compose `safeDrawingPadding()` |
| 16 | 36 | FGS 派生后台 Job 纳入常规配额 | 前后台指数退避 + 50% 跨通道去重 + 恢复 Job 去重退避 |

### 能力边界说明

- **强行停止（Force Stop）**：保活**不等于**绕过用户显式意愿。用户在系统设置点击“强行停止”后，Android 会冻结所有 Job、Alarm 与广播，直至用户再次手动打开应用。
- **国产定制 ROM**：小米、华为、OPPO、vivo 等存在额外自启动与后台省电限制，需引导用户开启“自启动”并关闭电池优化限制。

---

## 六、构建与验证

```bash
./gradlew clean testDebugUnitTest :servicekeep:assembleRelease :servicekeep-ktx:assembleRelease :servicekeep-legacy:assembleRelease assembleDebug lintDebug
```

构建产物：
- `:servicekeep` AAR：`servicekeep/build/outputs/aar/servicekeep-release.aar`
- `:servicekeep-ktx` AAR：`servicekeep-ktx/build/outputs/aar/servicekeep-ktx-release.aar`
- `:servicekeep-legacy` AAR：`servicekeep-legacy/build/outputs/aar/servicekeep-legacy-release.aar`
- 示例 Debug APK：`app/build/outputs/apk/debug/app-debug.apk`

单元测试覆盖：
- `servicekeep/src/test/`：`KeepAliveCompatPolicyTest`（API 19–36 版本规则）与 `KeepAliveV3ArchitectureTest`（退避模型、50% 去重窗口、多路并发、前后台信号桥接、长连接 SPI 路由、原子遥测）
- `servicekeep-ktx/src/test/`：`KeepAliveKtxTest`（协程节拍器取消安全性与响应式 `metricsFlow`）
- `servicekeep-legacy/src/test/`：`LegacyCircuitBreakerTest`（API 29+ BAL 自动熔断校验）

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
