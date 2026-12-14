# AGENTS.md · 接手速览

给后续 AI / 开发者的最短上手路径。先读本文件，再按需读 [乐奇眼镜开发指南](docs/ROKID_GLASSES_DEV.md)、[README](README.md)、[数据说明](docs/DATA.md)、[架构](docs/ARCHITECTURE.md)、[开发指南](docs/DEVELOPMENT.md)。

## 项目是什么

Rokid Glasses 裸机录像 App（无 Rokid SDK）：CameraX `VideoCapture` + `Recorder`，固定 **1080p30**，含麦克风音轨与 IMU，按会话目录落到 `/sdcard/Pictures/bare_video/session_*/`。

- 包名：`com.rokid.video`
- 技术栈：Kotlin 2.0.20 / Compose / CameraX 1.3.4 / AGP 8.5.2 / Gradle 8.9 / JDK 17
- minSdk 31 / targetSdk 34
- 仓库：`matchaeryin/RokidVideo`（私有）

## 不变量（改代码前先确认不会破坏）

1. **固定 1080p30**：`QualitySelector.from(Quality.FHD)`，不设回退；不支持时失败而不是降级。
2. **30fps 钉住**：`Camera2Interop` 设置 `CONTROL_AE_TARGET_FPS_RANGE = [30,30]`。
3. **会话目录**：每次录制一个 `session_yyyyMMdd_HHmmss/`，内含 `video_yyyyMMdd_HHmmss_HHmmss.mp4`、`imu_yyyyMMdd_HHmmss.csv`、`meta.json`；录制中视频为 `video_yyyyMMdd_HHmmss.pending.mp4`；同秒重名追加 `_2`。
4. **先临时文件、Finalize 后重命名**；有错误但有数据时保留文件（`Saved.complete=false`）。
5. **IMU 先停、meta 后写**：`stop()` 先关闭 IMU CSV，Finalize 后再写最终 `meta.json`；无 IMU 时录制继续，`imu.file=null`。
6. **WakeLock 在 Finalize 释放**；`start()` 异常、`stop()` 失败、无录制销毁时也要释放。
7. **主线程状态机**：`VideoRecorder` 的公开方法与 CameraX 回调都在主线程；IMU 传感器回调在主线程，CSV 写入在单线程 executor。
8. **眼镜输入必须 abort 有序广播**，否则会触发系统 AI/设置/关机。
9. **UI 约束**：480×640、安全区 y=80~560、density=1、黑底 + 荧光绿为主（电量有颜色分级）、无装饰框、中央尽量留空。
10. **不引入 Rokid SDK**；这是裸机 Android 应用。
11. **文案简短中文，避免 emoji**（眼镜字体可能缺字形）。

## 文件地图

```text
app/src/main/java/com/rokid/video/
├─ MainActivity.kt                 # 窗口/亮度/按键 → 语义事件
├─ ui/RecordScreen.kt              # 权限、状态文案、手势、低电量
├─ record/VideoRecorder.kt         # 录制状态机 + CameraX 绑定（核心）
├─ record/VideoStorage.kt          # 会话目录、临时文件、meta.json
├─ record/ImuRecorder.kt           # IMU 采集与 CSV 写入
├─ app/CONSTANT.kt                 # 屏幕/分辨率/帧率/目录常量
├─ input/                          # TouchPad/镜腿事件与广播
├─ power/                          # BatteryMonitor / WakeLockManager
├─ ui/design/                      # 480×640 裸屏组件
├─ ui/theme/                       # 黑底 + 荧光绿
└─ utils/                          # 权限检查、时长格式化
```

## 常用命令

```bash
# 构建（仓库无 gradlew）
gradle assembleDebug
# 产物 app/build/outputs/apk/debug/app-debug.apk

# 安装/启动
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.rokid.video/.MainActivity

# 日志
adb logcat -s VideoRecorder ImuRecorder BareInputDispatcher AndroidRuntime

# 查看/拉取会话
adb shell ls -l /sdcard/Pictures/bare_video/session_*
adb shell cat /sdcard/Pictures/bare_video/session_*/meta.json
adb pull /sdcard/Pictures/bare_video/ ./bare_video/

# 校验规格
ffprobe -v error -show_entries stream=codec_type,width,height,avg_frame_rate \
  -of default=noprint_wrappers=1 video_xxx.mp4
```

CI：推送 `main` → GitHub Actions 构建 → Release `v<sha7>` / `RokidVideo-<sha7>.apk`。

## 常见改动入口

| 需求 | 改哪里 |
| --- | --- |
| 720p30 | `CONSTANT` 宽高 + `VideoRecorder.bindCamera()` 的 `Quality.HD` |
| 改帧率 | `CONSTANT.VIDEO_FPS`（确认设备支持该 FPS range） |
| 改目录/命名 | `CONSTANT.VIDEO_DIR_NAME` / `VideoStorage.newSession()` / `finalize()` |
| 改 IMU 采样率 | `ImuRecorder.SAMPLE_RATE_US` + `SENSOR_DELAY` |
| 改 meta 字段 | `VideoStorage.writeMeta()` / `writeInitialMeta()` |
| 改手势 | `MainActivity` + `BareGlassesInputDispatcher.actionToEvent()` + `RecordScreen` |
| 改 UI | `ui/design/BareScreen.kt` + `BareTokens.kt` + `ui/theme/*` |
| 改权限流程 | `RecordScreen` + `utils/BarePermissions.kt` + Manifest |

## 已知坑

- **CameraX 1.3.4 API**：
  - 没有 `ProcessCameraProvider.getCameraInfo()` → 用 `CameraSelector.filter(provider.getAvailableCameraInfos())`。
  - `FallbackStrategy` 没有 `none()` → `QualitySelector.from(Quality.FHD)` 默认不回退。
- **`LocalLifecycleOwner`** 来自 `lifecycle-runtime-compose`，不是 `lifecycle-runtime-ktx`。
- **`MANAGE_EXTERNAL_STORAGE`** 需要用户在系统设置手动开启；UI 会引导授权，存储层在公共目录不可写时回退应用专属目录，不要假设一定在公共 Pictures。
- **IMU 传感器不一定存在**：`getDefaultSensor()` 可能返回 null；无 IMU 时录制必须继续，meta 中 `imu.file=null`。
- **`SENSOR_DELAY_GAME` 是 1，不是 20000**：它是采样率档位常量；`SAMPLE_RATE_US` 才是名义微秒间隔（20000 ≈ 50Hz）。
- **IMU 时间基准**：`SensorEvent.timestamp` 与 `SystemClock.elapsedRealtimeNanos()` 同基准；`wallclock_ms` 用录制开始时的墙钟偏移换算。
- **`adb pull` 应用专属目录**受 scoped storage 限制；优先用公共目录。
- **视频方向**由 CameraX 按显示旋转决定；方向不对时设置 `VideoCapture.Builder.targetRotation`。
- **Gradle wrapper 缺失**：本地需 Gradle 8.9；CI 用 `setup-gradle` 提供。
- **Release 重跑**：同一 commit 的 tag 已存在时，工作流用 `gh release upload --clobber` 覆盖。
- **推送网络**：若代理不可用，直连 `github.com:443`；仍失败可用 `ssh://git@ssh.github.com:443/<owner>/<repo>.git`。

## 完成定义

- [ ] 改动后 `gradle assembleDebug` 通过（或 CI 绿）
- [ ] 涉及录制/存储的改动，按 [开发指南的验收清单](docs/DEVELOPMENT.md#7-验收清单) 在真机验证
- [ ] 会话目录包含视频、IMU CSV、`meta.json`，且 `meta.json` 的 `status=complete`
- [ ] 同步更新 README / 架构 / 开发文档中受影响的描述
- [ ] 不引入未使用的依赖、不扩大权限、不改变文件命名约定（除非明确要求）