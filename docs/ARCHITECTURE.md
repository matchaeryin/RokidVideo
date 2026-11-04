# 架构说明

本文描述 RokidVideo 的分层、录制链路、状态机与关键设计决策。改代码前先读这里，能避免破坏眼镜端的时序与文件归档约定。

## 1. 分层

```mermaid
flowchart TB
    subgraph Entry[入口层]
        MA[MainActivity<br/>全屏 / 亮度 / 按键分发]
        APP[VideoApp]
    end

    subgraph UI[UI 层]
        RS[RecordScreen<br/>权限 / 状态 / 手势]
        DS[design/*<br/>480×640 裸屏组件]
        TH[theme/*<br/>黑底 + 荧光绿]
    end

    subgraph Control[控制层]
        VR[VideoRecorder<br/>录制状态机]
        VS[VideoState<br/>Idle/Preparing/Recording/Saved/Error]
    end

    subgraph Infra[基础设施]
        ST[VideoStorage<br/>会话目录 / meta.json]
        IMU[ImuRecorder<br/>IMU CSV]
        WL[WakeLockManager]
        BM[BatteryMonitor]
        IN[BareGlassesInputDispatcher]
        PM[BarePermissions]
    end

    subgraph Platform[平台]
        CX[CameraX<br/>VideoCapture + Recorder]
        C2[Camera2Interop<br/>AE FPS Range]
        SN[SensorManager<br/>加速度/陀螺仪/旋转矢量]
        FS[(Pictures/bare_video)]
    end

    MA --> RS
    MA --> IN
    RS --> VR
    RS --> BM
    RS --> PM
    VR --> VS
    VR --> ST
    VR --> IMU
    VR --> WL
    VR --> CX
    VR --> C2
    IMU --> SN
    ST --> FS
    IMU --> FS
    IN --> RS
```

职责边界：

| 组件 | 职责 | 不负责 |
| --- | --- | --- |
| `MainActivity` | 窗口全屏、亮度、系统按键转成语义事件 | 录制、权限、业务 UI |
| `RecordScreen` | 权限申请、状态文案、手势响应、低电量停止 | 相机绑定、文件命名 |
| `VideoRecorder` | 绑定相机、启动/停止录制、状态机、错误映射 | UI 文案布局、权限弹窗 |
| `VideoStorage` | 选可写目录、创建会话目录、临时文件、最终命名、meta.json、清理 | 编码、相机、IMU 采样 |
| `ImuRecorder` | 注册传感器、写 IMU CSV、提供样本数与传感器列表 | 视频编码、会话目录选择 |
| `BareGlassesInputDispatcher` | TouchPad/镜腿事件统一分发、拦截系统默认行为 | 业务动作 |
| `BatteryMonitor` | 粘性广播读取电量/充电状态 | 自动停止策略（在 UI 层） |
| `WakeLockManager` | 录制期间 PARTIAL_WAKE_LOCK | 屏幕常亮（由 Activity 负责） |

## 2. 录制时序

```mermaid
sequenceDiagram
    participant U as 用户
    participant A as MainActivity
    participant R as RecordScreen
    participant V as VideoRecorder
    participant C as CameraX
    participant S as VideoStorage
    participant I as ImuRecorder
    participant F as 文件系统

    U->>A: TouchPad 单击（KEYCODE_ENTER up）
    A->>R: BareKeyEvent.Click
    R->>R: 检查 CAMERA / RECORD_AUDIO / MANAGE_EXTERNAL_STORAGE
    R->>V: start()
    V->>C: ProcessCameraProvider.getInstance()
    V->>C: QualitySelector.getSupportedQualities(cameraInfo)
    V->>C: bindToLifecycle(VideoCapture(FHD, AE 30fps))
    V->>S: newSession()
    S->>F: session_yyyyMMdd_HHmmss/ + meta.json(status=recording)
    V->>I: start(imuFile)
    I->>F: imu_yyyyMMdd_HHmmss.csv
    V->>C: prepareRecording().withAudioEnabled().start()
    C-->>V: VideoRecordEvent.Start
    V-->>R: VideoState.Recording(startedAtMs)
    R-->>U: 红点 + 录制中 mm:ss

    U->>A: 再次单击
    A->>R: BareKeyEvent.Click
    R->>V: stop()
    V->>I: stop()（关闭 CSV）
    V->>C: Recording.stop()
    C-->>V: VideoRecordEvent.Finalize
    V->>S: finalize(session, endMs)
    S->>F: rename → video_yyyyMMdd_HHmmss_HHmmss.mp4
    V->>S: writeMeta(complete, duration, imu)
    S->>F: meta.json(status=complete)
    V-->>R: VideoState.Saved(file)
    R-->>U: “已保存”提示
```

## 3. 状态机

`VideoState` 是 UI 的唯一事实来源，`VideoRecorder.state` 为 `StateFlow`。

```mermaid
stateDiagram-v2
    [*] --> Idle
    Idle --> Preparing: start()
    Preparing --> Recording: Recorder Start
    Preparing --> Error: 相机绑定/启动失败
    Recording --> Preparing: stop() / release()
    Preparing --> Saved: Finalize 无错误
    Preparing --> Saved: Finalize 有错误但已有数据
    Preparing --> Error: Finalize 有错误且无数据
    Saved --> Preparing: start()
    Error --> Preparing: start()
```

要点：

- `Preparing` 同时表示「启动相机」和「保存中」，用 `message` 区分；UI 在 `Preparing` 期间忽略单击，避免状态竞争。
- `Saved.complete=false` 表示录制被中断（如系统回收、源失活），但已有数据被保留。
- `Finalize` 是正常结束路径上唯一把状态落到 `Saved/Error` 的地方；`start()` 绑定/启动失败、`stop()` 调用失败会直接落到 `Error`。

## 4. 关键设计决策

### 4.1 固定 1080p30，不做回退

- `QualitySelector.from(Quality.FHD)` 只请求 FHD；CameraX 默认 `FallbackStrategy.none()`，设备不支持时绑定失败。
- 启动前用 `QualitySelector.getSupportedQualities(cameraInfo)` 预检，失败直接提示，避免录出低分辨率却不知情。
- 为什么不用 `QualitySelector.fromOrderedList([FHD, HD])`：需求是固定 1080p30，静默降级会让归档数据规格不一致。

### 4.2 用 Camera2 互操作钉住 30fps

CameraX 1.3 没有直接设置录像帧率的 API。通过：

```kotlin
Camera2Interop.Extender(VideoCapture.Builder(recorder))
    .setCaptureRequestOption(
        CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
        Range(30, 30)
    )
```

把 AE 目标帧率范围固定为 `[30,30]`，让传感器稳定输出 30fps。注意：

- 设备必须支持该 FPS 范围，否则绑定/启动可能失败。
- 这是「目标范围」，极端暗光下仍可能因曝光时间变长而掉帧；需要严格恒定帧率时应改用 `CONTROL_AE_MODE_OFF` + 手动曝光，但会牺牲自动曝光。

### 4.3 会话目录 + 临时文件 + Finalize 重命名

每次录制创建一个 `session_yyyyMMdd_HHmmss/` 目录，录制开始时写入初始 `meta.json`（`status=recording`），即使进程崩溃也能知道会话与文件对应关系。视频先写临时文件：

1. `newSession()` 创建 `session_.../`、`video_yyyyMMdd_HHmmss.pending.mp4`、`imu_yyyyMMdd_HHmmss.csv`、`meta.json`；
2. `VideoRecordEvent.Finalize` 后用开始/结束时间重命名为 `video_yyyyMMdd_HHmmss_HHmmss.mp4`；
3. 同秒重名追加 `_2`、`_3`，避免覆盖；
4. 有错误但文件有数据时保留文件（`complete=false`），避免长时间录制因中断全部丢失；
5. 有错误且无数据时删除整个会话目录。

### 4.4 IMU 同步

`ImuRecorder` 注册加速度计、陀螺仪、旋转矢量，输出 `imu_yyyyMMdd_HHmmss.csv`：

- 采样率名义 50Hz（`SENSOR_DELAY_GAME`），实际频率随设备/负载浮动；
- `timestamp_ns` 使用 `SensorEvent.timestamp`，与 `SystemClock.elapsedRealtimeNanos()` 同基准；
- `wallclock_ms` = 录制开始时的墙钟偏移 + `timestamp_ns`，便于与视频 PTS 对齐；
- 对齐锚点：`meta.json` 的 `video.started_at_ms`；CSV 的 `wallclock_ms` 是绝对墙钟；
- 传感器回调在主线程，CSV 写入在单线程 executor，避免阻塞；
- `stop()` 会等待写盘线程关闭文件（最多 2 秒），然后才写最终 `meta.json`；
- IMU 在 `stop()` 时关闭，视频 Finalize 可能略晚；末尾少量帧可能没有 IMU 样本；
- 无可用传感器时录制继续，`meta.json` 中 `imu.file=null`。

### 4.5 存储目录优先级

`VideoStorage.rootDir()` 每次录制前重新探测，授权后无需重启：

1. `/sdcard/Pictures/bare_video/`（硬编码路径，便于 `adb pull`）
2. 公共 `Pictures/bare_video/`
3. 应用专属外部目录 `Android/data/<pkg>/files/Pictures/bare_video/`
4. 应用内部目录 `files/Pictures/bare_video/`

用探针文件真实写入验证，而不是只信 `File.canWrite()`。

### 4.6 WakeLock 生命周期

- `start()` 在启动录制前获取 `PARTIAL_WAKE_LOCK`，防止 CPU 休眠导致丢帧/文件损坏。
- `Finalize` 时释放；`stop()` 失败、`start()` 异常、Activity 销毁且无录制时也会释放。
- 屏幕常亮由 `FLAG_KEEP_SCREEN_ON` 负责，与 WakeLock 分离。

### 4.7 眼镜输入

`MainActivity` 把系统事件转成语义事件：

| 来源 | 系统事件 | 语义 |
| --- | --- | --- |
| TouchPad 单击 | `KEYCODE_ENTER`（onKeyUp，repeatCount=0） | `Click` |
| TouchPad 双击 | `KEYCODE_BACK`（onKeyDown） | `DoubleClick` |
| 镜腿单击 | 有序广播 `ACTION_SPRITE_BUTTON_CLICK` | `Click` |
| 镜腿双击 | 有序广播 `ACTION_SPRITE_BUTTON_DOUBLE_CLICK` | `DoubleClick` |
| TouchPad 长按 | `KEYCODE_PROG_BLUE` / `ACTION_AI_START` | `LongPress`（当前未使用） |

`BareGlassesInputDispatcher` 注册高优先级有序广播，并在 `onReceive` 中 `abortBroadcast()`，避免触发系统 AI、设置、关机等默认行为。

### 4.8 UI 约束

- 物理屏 480×640，`GlassesDisplayFrame` 强制 `density=1`，dp/sp 与像素 1:1。
- 安全区 y=80~560，顶部状态栏、底部按键指引，中央保持空白视野。
- 以黑色背景 + 荧光绿为主；电量指示按等级使用红/橙/黄/绿，其余元素保持单绿。
- 不画装饰框，避免遮挡视线。
- 中央提示是瞬时的（默认 3 秒淡出），不常驻。

## 5. 线程模型

- 所有 `VideoRecorder` 公开方法与 CameraX 回调都在主线程；`StateFlow` 更新无需加锁。
- `start()` 是 `suspend`，只在等待 `ProcessCameraProvider` 时挂起；恢复后仍在主线程。
- `starting/stopping/released` 用于防止重入与 Activity 销毁后的竞态。
- `ImuRecorder` 的传感器回调在主线程，CSV 写入在单线程 executor；`stop()` 最多等待 2 秒关闭文件。
- `VideoStorage` 的写探针、重命名与 meta.json 写入是短时文件操作，在主线程执行；不要在这里加大文件拷贝。

## 6. 错误处理

| 场景 | 行为 |
| --- | --- |
| 缺少相机/麦克风权限 | `Error("缺少相机/麦克风权限")`，UI 引导授权 |
| 设备不支持 FHD | `Error("设备不支持 1080p 录制或相机绑定失败")` |
| 启动异常 | 释放 WakeLock、删除会话目录、`Error("录像启动失败：…")` |
| 停止异常 | 释放 WakeLock、删除会话目录、`Error("停止录制失败：…")` |
| IMU 不可用 | 录制继续，`meta.json` 中 `imu.file=null` |
| IMU 写盘失败 | 记录日志，录制继续；已写入的样本保留 |
| 会话目录创建失败 | `Error("录像启动失败：无法创建会话目录…")` |
| Finalize 错误且有数据 | 保留文件，`Saved(complete=false)` |
| Finalize 错误且无数据 | 删除临时文件，按错误码映射中文提示 |
| 存储空间不足 | `Error("存储空间不足")` |

## 7. 扩展点

| 需求 | 改动位置 |
| --- | --- |
| 改 720p30 | `VideoRecorder.bindCamera()` 的质量检查与 `QualitySelector`；`CONSTANT` 宽高；README/文档 |
| 改帧率 | `CONSTANT.VIDEO_FPS`；确认设备支持对应 `CONTROL_AE_TARGET_FPS_RANGE` |
| 改输出目录 | `CONSTANT.VIDEO_DIR_NAME`；`VideoStorage.rootDir()` |
| 改会话命名 | `VideoStorage.newSession()` 的 `session_...` 前缀 |
| 改文件命名 | `VideoStorage` 的 `dateFmt/timeFmt/dateTimeFmt` 与 `finalize()` |
| 改 IMU 采样率 | `ImuRecorder.SAMPLE_RATE_US` 与 `SENSOR_DELAY`（需确认设备支持） |
| 改 meta 字段 | `VideoStorage.writeMeta()` / `writeInitialMeta()` |
| 改手势 | `MainActivity` 按键映射；`BareGlassesInputDispatcher.actionToEvent()`；`RecordScreen` 的 handler |
| 改 UI | `ui/design/BareScreen.kt`、`BareTokens.kt`、`ui/theme/*` |
| 加暂停/续录 | 需要引入多段文件或 MediaMuxer 层，CameraX `Recorder` 不直接支持暂停 |