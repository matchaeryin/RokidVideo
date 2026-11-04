# 开发指南

面向需要修改、构建、调试 RokidVideo 的开发者。架构与设计动机见 [ARCHITECTURE.md](ARCHITECTURE.md)。

## 1. 环境

| 工具 | 版本 |
| --- | --- |
| JDK | 17 |
| Android SDK | Platform 34 / Build-Tools 34 |
| Gradle | 8.9（仓库未内置 wrapper） |
| Kotlin | 2.0.20（由版本目录管理） |
| AGP | 8.5.2 |
| Compose BOM | 2024.09.02 |
| CameraX | 1.3.4 |

设备：Rokid Glasses（YodaOS-Sprite，Android 12 / API 31），屏幕 480×640。

## 2. 构建

### 2.1 本地

```bash
# 1. 配置 SDK 路径（不要提交）
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

# 2. 构建 debug APK
gradle assembleDebug

# 3. 产物
# app/build/outputs/apk/debug/app-debug.apk
```

> 仓库没有 `gradlew`。若本机没有 Gradle 8.9，可安装 Gradle 或用 Android Studio 打开工程（Studio 会使用自带 Gradle）。

### 2.2 CI

`.github/workflows/build.yml`：

1. `actions/checkout@v5`
2. `actions/setup-java@v5`（Temurin 17）
3. `gradle/actions/setup-gradle@v6`（Gradle 8.9）
4. `gradle assembleDebug --no-daemon --stacktrace`
5. 重命名 `out/RokidVideo-<sha7>.apk`
6. 创建/更新 Release `v<sha7>`

同一分支的新推送会取消旧构建（`concurrency`）。重跑同一提交时，Release 已存在则用 `gh release upload --clobber` 覆盖 APK。

## 3. 安装与调试

```bash
# 安装
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 启动
adb shell am start -n com.rokid.video/.MainActivity

# 强制停止
adb shell am force-stop com.rokid.video

# 日志（录制核心 + IMU + 输入分发）
adb logcat -s VideoRecorder ImuRecorder BareInputDispatcher AndroidRuntime

# 查看会话
adb shell ls -l /sdcard/Pictures/bare_video
adb shell ls -l /sdcard/Pictures/bare_video/session_*
adb pull /sdcard/Pictures/bare_video/ ./bare_video/

# 查看 meta 与 IMU 前几行
adb shell cat /sdcard/Pictures/bare_video/session_*/meta.json
adb shell head -n 5 /sdcard/Pictures/bare_video/session_*/imu_*.csv

# 校验规格（本机 ffprobe）
ffprobe -v error -show_entries stream=codec_type,width,height,r_frame_rate,avg_frame_rate \
  -of default=noprint_wrappers=1 video_xxx.mp4
```

用 adb 直接授权（调试用）：

```bash
adb shell pm grant com.rokid.video android.permission.CAMERA
adb shell pm grant com.rokid.video android.permission.RECORD_AUDIO
adb shell appops set com.rokid.video MANAGE_EXTERNAL_STORAGE allow
```

## 4. 常见改动

### 4.1 改为 720p30

1. `app/src/main/java/com/rokid/video/app/CONSTANT.kt`
   ```kotlin
   const val VIDEO_WIDTH_PX = 1280
   const val VIDEO_HEIGHT_PX = 720
   ```
2. `record/VideoRecorder.kt` 的 `bindCamera()`：
   ```kotlin
   if (!qualities.contains(Quality.HD)) { ... }
   .setQualitySelector(QualitySelector.from(Quality.HD))
   ```
3. 更新日志字符串与 README/文档中的规格描述。

### 4.2 1080p 优先、720p 回退

```kotlin
val target = when {
    qualities.contains(Quality.FHD) -> Quality.FHD
    qualities.contains(Quality.HD) -> Quality.HD
    else -> return false
}
.setQualitySelector(QualitySelector.fromOrderedList(listOf(target)))
```

注意：这会改变「固定 1080p30」的产品约定，需同步更新文档与验收标准。

### 4.3 改帧率

`CONSTANT.VIDEO_FPS` 同时用于 Camera2 `CONTROL_AE_TARGET_FPS_RANGE`。改成 24/25/60 前，先确认设备支持该范围（可通过 `CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES` 查询）。不支持时绑定/启动会失败。

### 4.4 改输出目录 / 会话命名

- 根目录名：`CONSTANT.VIDEO_DIR_NAME`
- 目录优先级与探针逻辑：`VideoStorage.rootDir()` / `ensureWritable()`
- 会话目录前缀：`VideoStorage.newSession()` 的 `session_...`
- 文件名格式：`VideoStorage` 的 `dateFmt/timeFmt/dateTimeFmt` 与 `finalize()`
- meta 字段：`VideoStorage.writeMeta()` / `writeInitialMeta()`

### 4.5 改 IMU 采样率

- 名义采样间隔：`ImuRecorder.SAMPLE_RATE_US`（默认 20000，即 50Hz）
- 实际注册延迟：`ImuRecorder.SENSOR_DELAY`（默认 `SENSOR_DELAY_GAME`）
- 改成 100Hz 可把 `SENSOR_DELAY` 改为 `SENSOR_DELAY_FASTEST`，并同步 `SAMPLE_RATE_US = 10_000`；注意功耗与写盘压力。
- 超过 200Hz 在 Android 12+ 需要 `HIGH_SAMPLING_RATE_SENSORS` 权限。

### 4.6 改手势

| 层 | 文件 | 说明 |
| --- | --- | --- |
| 系统按键 → 语义 | `MainActivity.onKeyDown/onKeyUp` | `KEYCODE_ENTER/BACK/PROG_BLUE` |
| 广播 → 语义 | `BareGlassesInputDispatcher.actionToEvent()` | 镜腿单击/双击/长按 |
| 语义 → 业务 | `ui/RecordScreen.kt` 的 `RegisterBareKeyHandler` | 开始/停止/退出 |

### 4.7 改 UI

- 布局骨架：`ui/design/BareScreen.kt`（`BareScreenLayout`）
- 字号/间距：`ui/design/BareTokens.kt`
- 颜色：`ui/theme/Color.kt`（仅黑 + 荧光绿）
- 屏幕适配：`ui/design/GlassesViewport.kt`（强制 480×640、density=1）

## 5. 排障

| 现象 | 排查 |
| --- | --- |
| 编译报 `Unresolved reference: getCameraInfo` | CameraX 1.3.4 没有该方法；用 `CameraSelector.filter(provider.getAvailableCameraInfos())` 取 `CameraInfo` |
| 编译报 `Unresolved reference: none` | 1.3.4 的 `FallbackStrategy` 没有 `none()`；`QualitySelector.from(Quality.FHD)` 默认即不回退 |
| 编译报 `LocalLifecycleOwner` 找不到 | 需要 `androidx.lifecycle:lifecycle-runtime-compose`（已在依赖中） |
| 点击无反应 | 确认 `adb logcat -s BareInputDispatcher` 有事件；确认权限状态；确认不在 `Preparing` 状态 |
| 提示「设备不支持 1080p 录制」 | 设备/固件不支持 FHD 录像；用 `QualitySelector.getSupportedQualities` 打印实际能力，或改 720p |
| 文件不在 `/sdcard/Pictures/bare_video` | 未授予「所有文件访问权限」，文件在应用专属目录；用 `adb shell ls` 查找 |
| 录像没有声音 | 未授予 `RECORD_AUDIO`；检查 `withAudioEnabled()` 是否抛异常 |
| `meta.json` 里 `imu.file` 为 null | 设备没有可用 IMU 传感器，或 `ImuRecorder.start()` 打开文件失败；看 `adb logcat -s ImuRecorder` |
| IMU CSV 只有表头 | 传感器注册失败或录制时间过短；确认 `registeredSensors` 日志 |
| IMU 与视频对不齐 | 用 `meta.json` 的 `started_at_ms` + CSV 的 `wallclock_ms` 对齐；确认设备时区/时钟稳定 |
| 会话目录为空或缺失 | 录制启动失败后会被清理；看 `VideoRecorder` 的 `start recording failed` 日志 |
| 视频方向不对 | CameraX 按显示旋转写入方向；在 `VideoCapture.Builder` 上设置 `targetRotation`，或锁定 Activity 方向 |
| 录制几秒后自动停止 | 电量 <5%、存储不足、CameraX `ERROR_SOURCE_INACTIVE`；看 `VideoRecorder` 日志 |
| CI Release 失败 | 同一 tag 已存在；工作流已用 `gh release upload --clobber` 覆盖，检查 `contents: write` 权限 |
| `adb pull` 应用专属目录失败 | 该目录受 scoped storage 限制；优先授予 MANAGE 后用公共目录，或 `adb shell run-as com.rokid.video` |

## 6. 代码规范

- Kotlin 官方风格，4 空格缩进；不引入新框架，保持单 Activity + Compose。
- 业务状态只在主线程变更；`VideoRecorder` 的公开方法与 CameraX 回调都应在主线程。
- `ImuRecorder` 的传感器回调在主线程，CSV 写入在单线程 executor；不要在回调里做重活。
- 领域规则（文件命名、帧率、权限、电量阈值、IMU 采样率）写在注释里，避免后续改错。
- 新增常量放 `app/CONSTANT.kt`；新增 UI 尺寸放 `BareTokens`。
- 面向眼镜屏：黑底、荧光绿、无装饰框、中央视野尽量留空。
- 文案用简短中文；避免 emoji（眼镜字体可能缺字形）。

## 7. 验收清单

- [ ] `gradle assembleDebug` 通过（或 CI 绿）
- [ ] 安装后首次点击能依次完成相机/麦克风、文件权限授权
- [ ] 录制 10 秒后单击停止，`/sdcard/Pictures/bare_video/session_*` 出现视频、IMU CSV、`meta.json`
- [ ] `meta.json` 的 `status=complete`，`video.duration_ms` 与视频时长接近
- [ ] IMU CSV 行数 > 0，`wallclock_ms` 单调递增，包含 `accelerometer`/`gyroscope`/`rotation_vector`
- [ ] `ffprobe` 显示 1920×1080、约 30fps、含音频流
- [ ] 录制中双击：先保存再退出，文件可播放
- [ ] 拒绝文件权限时会停留在引导页，授予后返回应用能自动开始录制
- [ ] 电量 <5% 自动停止（可用日志/代码审查验证）
- [ ] `adb logcat -s VideoRecorder` 无异常堆栈