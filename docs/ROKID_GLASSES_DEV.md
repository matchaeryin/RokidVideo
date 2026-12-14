# 乐奇眼镜（Rokid Glasses）开发指南

面向后续 AI / 开发者的平台级上手文档：设备基线、开发流程、必须注意的坑、官方参考链接，以及本仓库里可直接复用的实现位置。

> 适用：**Rokid Glasses 裸机开发**（YodaOS-Sprite，AOSP Android Go，API 31）。
> 不适用：Glass3 SDK / 手机协同 SDK / Rokid 企业版 Sprite 的另一套接口。三者文档不同，不要混用。

## 0. 给 AI 的阅读顺序

1. 本文：平台约束与坑位
2. [ARCHITECTURE.md](ARCHITECTURE.md)：本项目分层、录制时序、状态机
3. [DEVELOPMENT.md](DEVELOPMENT.md)：构建、调试、常见改动、排障
4. [DATA.md](DATA.md)：采集数据格式与参数
5. [AGENTS.md](../AGENTS.md)：不变量与文件地图

## 1. 设备与系统基线

| 项目 | 值 | 说明 |
| --- | --- | --- |
| 设备 | Rokid Glasses（乐奇 AI 眼镜） | 单绿光波导，双目显示 |
| 系统 | YodaOS-Sprite | AOSP Android Go，API 31（Android 12） |
| 屏幕 | 480×640 px，竖屏坐标系 | 单绿 Micro LED + 衍射光波导，30° FOV，1500 nits |
| 显示颜色 | 单绿 | 只有绿色子像素；黑 = 不发光/近似透明 |
| 摄像头 | 12MP，3024×4032，F2.25 | 应用实际录像常用 1080p30（16:9 为传感器裁剪输出） |
| IMU | 支持 | 具体传感器型号/数量以设备 `dumpsys sensors` 为准 |
| 麦克风 | 4 mic 定向拾音 | 应用通过 `RECORD_AUDIO` 使用 |
| 交互 | 触摸板 ×1 + 拍照键 | 触摸板单击/双击/长按；镜腿功能键有独立广播 |
| 开发方式 | 标准 Android 工程 | 裸机开发**不需要 Rokid SDK**，直接装 APK |

官方硬件页：
- <https://global.rokid.com/products/rokid-glasses>
- <https://glasses.rokid.com/profile>

裸机开发官方入口：
- <https://developerdoc.rokid.com/sdk?lang=zh>
- <https://developerdoc.rokid.com/sprite>

## 2. 开发流程

### 2.1 环境准备

| 工具 | 版本 | 备注 |
| --- | --- | --- |
| JDK | 17 | AGP 8.5.2 + Gradle 8.9 的基线 |
| Android SDK | Platform 34 / Build-Tools 34 | `compileSdk = 34`，`targetSdk = 34` |
| Gradle | 8.9 | 本仓库**没有** `gradlew`，本地需自备 Gradle 或用 Android Studio |
| Kotlin | 2.0.20 | Compose 编译器插件同版本 |
| adb | 任意较新版本 | 安装、日志、拉数据 |

`local.properties` 只放本机 SDK 路径，不要提交：

```properties
sdk.dir=/path/to/Android/Sdk
```

### 2.2 创建工程

- 标准 `com.android.application` 工程即可，**不要**引入 Rokid SDK。
- `minSdk = 31`、`targetSdk = 34`、`compileSdk = 34`。
- 单 Activity + Compose 足够；眼镜上不要做多 Activity/复杂导航。
- 应用图标、名称、包名按项目约定；本项目包名 `com.rokid.video`。

### 2.3 屏幕适配（最容易翻车的地方）

官方屏幕固定 **480×640**，Glass3 FAQ 明确「不支持系统级横竖屏切换」。Rokid Glasses 裸机开发同样按竖屏坐标系处理。

本项目的做法：

- `CONSTANT.SCREEN_WIDTH_PX = 480`、`SCREEN_HEIGHT_PX = 640`
- 安全区 `y = 80 ~ 560`：顶部 80px、底部 80px 不放关键内容
- `GlassesDisplayFrame` 强制 `density = 1f`，让 `dp/sp` 与像素 1:1
- 内容区固定 480×640，更大设备上居中，外侧保持纯黑
- 背景只用 `#000000`，前景主色 `#00FF00`

参考实现：[GlassesViewport.kt](../app/src/main/java/com/rokid/video/ui/design/GlassesViewport.kt)、[CONSTANT.kt](../app/src/main/java/com/rokid/video/app/CONSTANT.kt)

### 2.4 输入接入

眼镜有两套输入来源，必须都处理：

**A. TouchPad 系统按键（Activity 层）**

| 手势 | 系统事件 | 建议语义 |
| --- | --- | --- |
| 单指单击 | `KEYCODE_ENTER`（`onKeyUp`，`repeatCount == 0`） | `Click` |
| 单指双击 | `KEYCODE_BACK`（`onKeyDown`） | `DoubleClick` |
| 单指长按 | `KEYCODE_PROG_BLUE` | `LongPress` |
| 双指长按 | `KEYCODE_SETTINGS` | 拦截，避免拉起系统设置 |

注意：`KEYCODE_ENTER` 要在 `onKeyDown` 直接 `return true` 拦截，在 `onKeyUp` 且 `repeatCount == 0` 时才分发单击，否则长按会重复触发。

**B. 镜腿功能键 / 触摸板有序广播**

| Action | 含义 |
| --- | --- |
| `com.android.action.ACTION_SPRITE_BUTTON_CLICK` | 镜腿单击 |
| `com.android.action.ACTION_SPRITE_BUTTON_DOUBLE_CLICK` | 镜腿双击 |
| `com.android.action.ACTION_SPRITE_BUTTON_LONG_PRESS` | 镜腿长按（系统关机流程），仅拦截 |
| `com.android.action.ACTION_AI_START` | TouchPad 单指长按，默认会启动 AI，必须拦截 |
| `com.android.action.ACTION_TWO_FINGER_SINGLE_TAP` | 双指单击 |
| `com.android.action.ACTION_TWO_FINGER_DOUBLE_TAP` | 双指双击 |
| `com.android.action.ACTION_TWO_FINGER_SWIPE_FORWARD` | 双指前滑 |
| `com.android.action.ACTION_TWO_FINGER_SWIPE_BACK` | 双指后滑 |
| `com.android.action.ACTION_SETTINGS_KEY` | 双指长按（系统设置），仅拦截 |

注册要点：

```kotlin
IntentFilter().apply {
    priority = IntentFilter.SYSTEM_HIGH_PRIORITY
    KeyEventAction.entries.forEach { addAction(it.action) }
}
ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
```

在 `onReceive` 里**先** `abortOrderedBroadcast(receiver)`，再分发业务事件。不 abort 会触发系统 AI / 设置 / 关机等默认行为。

参考实现：[BareGlassesInputDispatcher.kt](../app/src/main/java/com/rokid/video/input/BareGlassesInputDispatcher.kt)、[KeyEventAction.kt](../app/src/main/java/com/rokid/video/input/KeyEventAction.kt)

### 2.5 权限

| 权限 | 用途 | 备注 |
| --- | --- | --- |
| `CAMERA` | 相机预览/录像 | 运行时权限 |
| `RECORD_AUDIO` | 麦克风音轨 | 运行时权限 |
| `WAKE_LOCK` | 录制期间保持 CPU | 普通权限，安装即授予 |
| `MANAGE_EXTERNAL_STORAGE` | 写公共 `Pictures/` | 特殊权限，需跳系统设置手动开 |

`minSdk = 31` 时不需要 `READ/WRITE_EXTERNAL_STORAGE`；不要为了「兼容」加回来。

文件权限流程：

1. 检查 `Environment.isExternalStorageManager()`
2. 未授权时跳 `Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`
3. 返回应用后在 `ON_RESUME` 重新检查
4. 仍未授权时，存储层回退应用专属目录，不要让应用崩溃

调试期可以用 adb 直接授权：

```bash
adb shell pm grant com.rokid.video android.permission.CAMERA
adb shell pm grant com.rokid.video android.permission.RECORD_AUDIO
adb shell appops set com.rokid.video MANAGE_EXTERNAL_STORAGE allow
```

参考实现：[BarePermissions.kt](../app/src/main/java/com/rokid/video/utils/BarePermissions.kt)、[RecordScreen.kt](../app/src/main/java/com/rokid/video/ui/RecordScreen.kt)

### 2.6 相机 / 录像

本项目使用 CameraX 1.3.4：

- 录像：`VideoCapture<Recorder>` + `Recorder`
- 质量：`QualitySelector.from(Quality.FHD)`，**不设回退**，不支持就失败
- 帧率：CameraX 1.3 没有直接帧率 API，用 Camera2 互操作钉 `[30,30]`

```kotlin
val recorder = Recorder.Builder()
    .setQualitySelector(QualitySelector.from(Quality.FHD))
    .build()

val builder = VideoCapture.Builder(recorder)
Camera2Interop.Extender(builder).setCaptureRequestOption(
    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
    Range(30, 30)
)
```

要点：

- 启动前用 `QualitySelector.getSupportedQualities(cameraInfo)` 预检 FHD
- 拿 `CameraInfo` 用 `CameraSelector.DEFAULT_BACK_CAMERA.filter(provider.getAvailableCameraInfos())`
- 视频方向由 CameraX 按显示旋转决定；方向不对时设置 `VideoCapture.Builder.setTargetRotation(...)`
- 极端暗光下曝光时间变长，`[30,30]` 也可能轻微掉帧

参考实现：[VideoRecorder.kt](../app/src/main/java/com/rokid/video/record/VideoRecorder.kt)

### 2.7 IMU

- 用标准 `SensorManager`，不需要 Rokid SDK
- 常用传感器：`TYPE_ACCELEROMETER`、`TYPE_GYROSCOPE`、`TYPE_ROTATION_VECTOR`
- `getDefaultSensor()` 可能返回 null，必须逐项判断；无 IMU 时业务不能崩
- 采样率用档位常量 `SENSOR_DELAY_GAME`（约 50Hz）；**它不是 20000**，20000 是名义微秒间隔
- `SensorEvent.timestamp` 与 `SystemClock.elapsedRealtimeNanos()` 同基准；要墙钟时间需在录制开始时算一次偏移
- 传感器回调在主线程，CSV 写盘要放后台单线程，不要在回调里做重活
- Android 12+ 超过 200Hz 需要 `HIGH_SAMPLING_RATE_SENSORS` 权限
- 建议把每个传感器的硬件信息写进 `meta.json`：`name`、`vendor`、`version`、`maximumRange`、`resolution`、`minDelay`、`power`，以及名义 `sample_rate_us` / `sample_rate_hz`。本项目已实现 `imu.sensor_details`。

参考实现：[ImuRecorder.kt](../app/src/main/java/com/rokid/video/record/ImuRecorder.kt)

### 2.8 电源与发热

眼镜是小电池 + 单绿 OLED，连续录像的瓶颈通常是热和电，不是相机能力。

- 屏幕亮度降到 **30%**：`window.attributes.screenBrightness = 0.30f`
- 录制期间加 `FLAG_KEEP_SCREEN_ON`
- 录制期间持 `PARTIAL_WAKE_LOCK`，Finalize/异常路径必须释放
- 电量低于 5% 自动停止并保存，避免掉电写坏 MP4
- 连续 1080p30 录制要实测单次可持续时长；长时间采集建议分段、降亮度、避免边充边录过热

参考实现：[WakeLockManager.kt](../app/src/main/java/com/rokid/video/power/WakeLockManager.kt)、[BatteryMonitor.kt](../app/src/main/java/com/rokid/video/power/BatteryMonitor.kt)

### 2.9 存储

- 优先公共目录：`/sdcard/Pictures/<dir>/`，便于 `adb pull`
- 需要 `MANAGE_EXTERNAL_STORAGE`；未授权时回退：
  - `/sdcard/Android/data/<pkg>/files/Pictures/<dir>/`
  - `/data/data/<pkg>/files/Pictures/<dir>/`
- 不要假设 `File.canWrite()` 可靠，创建探针文件真实写一次再判断
- 录制中写 `.pending.mp4`，正常结束后再重命名，避免中断留下坏文件名
- 应用专属目录受 scoped storage 限制，`adb pull` 可能失败；优先用公共目录

参考实现：[VideoStorage.kt](../app/src/main/java/com/rokid/video/record/VideoStorage.kt)

### 2.10 构建、安装、调试

```bash
# 构建（本仓库无 gradlew）
gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

# 连接确认
adb devices

# 安装/覆盖安装
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 启动
adb shell am start -n com.rokid.video/.MainActivity

# 日志
adb logcat -s VideoRecorder ImuRecorder BareInputDispatcher AndroidRuntime

# 查看屏幕参数
adb shell wm size
adb shell wm density

# 查看设备/系统
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk

# 查看传感器
adb shell dumpsys sensors
```

调试注意：

- `adb devices` 显示 `unauthorized` 时，在眼镜端确认 USB 调试授权
- 录制中不要 `am force-stop`，会跳过正常 Finalize；先在眼镜上单击停止
- 应用专属目录拉不下来时，优先授予 `MANAGE_EXTERNAL_STORAGE` 后用公共目录

### 2.11 CI / 发布

本仓库的 GitHub Actions：

- `actions/checkout@v5`
- `actions/setup-java@v5`（Temurin 17）
- `gradle/actions/setup-gradle@v6`（Gradle 8.9）
- `gradle assembleDebug --no-daemon --stacktrace`
- `gh release create v<sha7>` / 重跑时 `gh release upload --clobber`
- `permissions: contents: write`
- `concurrency` 取消同分支旧构建

CI 只产出 debug 签名 APK，正式分发需要自己配 release 签名。

## 3. 注意事项（按优先级）

### 3.1 必读的五个坑

1. **没有系统级横竖屏切换**：固定 480×640 竖屏坐标系，不要依赖旋转。
2. **单绿屏**：不要用红/蓝/彩色表达状态；不要用 emoji（字体可能缺字形）；黑色是不发光的，适合做背景。
3. **有序广播必须 abort**：AI 键、设置键、关机键不拦截会触发系统默认行为。
4. **`MANAGE_EXTERNAL_STORAGE` 是特殊权限**：必须跳系统设置，不是普通运行时弹窗。
5. **CameraX 1.3.4 有 API 坑**：`getCameraInfo` 和 `FallbackStrategy.none()` 都不存在，写法见 3.2。

### 3.2 CameraX 1.3.4 具体坑

| 现象 | 正确写法 |
| --- | --- |
| `ProcessCameraProvider.getCameraInfo` 编译不过 | `CameraSelector.DEFAULT_BACK_CAMERA.filter(provider.getAvailableCameraInfos()).firstOrNull()` |
| `FallbackStrategy.none()` 编译不过 | `QualitySelector.from(Quality.FHD)` 默认就不回退 |
| `LocalLifecycleOwner` 找不到 | 加 `androidx.lifecycle:lifecycle-runtime-compose`，它不在 `lifecycle-runtime-ktx` 里 |
| 录制没有 30fps | 用 `Camera2Interop` 钉 `CONTROL_AE_TARGET_FPS_RANGE = [30,30]` |
| 设备不支持 1080p | 先 `getSupportedQualities` 预检；不要静默降级，按产品要求决定是否回退 720p |
| 视频方向不对 | 设置 `VideoCapture.Builder.setTargetRotation(...)`，或确认显示旋转 |

### 3.3 输入相关

- `KEYCODE_ENTER` 的单击在 `onKeyUp` 且 `repeatCount == 0` 时处理，`onKeyDown` 要拦截。
- `KEYCODE_BACK` 在眼镜上通常代表双击，不要在 Activity 里默认 `finish()`。
- 广播接收器用 `SYSTEM_HIGH_PRIORITY` + `RECEIVER_EXPORTED`，否则收不到系统有序广播。
- `abortBroadcast()` 只能在有序广播里调用；先判断 `isOrderedBroadcast` 再 abort，避免抛异常。
- 注册的 action 要覆盖所有会干扰业务的系统手势（AI、设置、关机、双指）。

### 3.4 存储相关

- 公共目录写入依赖 `MANAGE_EXTERNAL_STORAGE`；未授权时不要报错，走应用专属目录回退。
- `adb pull` 应用专属目录可能被 scoped storage 拦截；采集数据优先落公共 `Pictures/`。
- 录制中文件是 `.pending.mp4`；异常退出后文件可能是 pending 名，内容通常可播放，可手动改名。
- 同一秒重名要加后缀，避免覆盖。
- 不要在主线程做大文件拷贝/压缩；重命名是短操作，可以主线程做。

### 3.5 电源 / 热

- 连续 1080p30 是发热大头；采集前先测单次可持续时长。
- 屏幕亮度 30% 是省电和可读性的折中；强光环境需要实测。
- WakeLock 必须配对释放：Finalize、启动失败、停止失败、Activity 销毁都要覆盖。
- 电量 <5% 自动停止是保护文件完整性的最后一道保险。

### 3.6 IMU 相关

- 不是所有固件都暴露全部传感器；`getDefaultSensor` 返回 null 时继续录制。
- `SENSOR_DELAY_GAME` 是档位常量（值为 1），不是 20000 微秒。
- `SensorEvent.timestamp` 是设备单调时间；墙钟对齐要用录制开始时的偏移。
- 传感器回调在主线程；写盘必须后台化，否则会拖慢相机预览/录制。
- 需要 >200Hz 时加 `HIGH_SAMPLING_RATE_SENSORS`，并实测功耗与丢样。

### 3.7 构建 / CI 相关

- 本仓库没有 Gradle wrapper：本地需 Gradle 8.9，CI 用 `setup-gradle` 提供。
- JDK 17、AGP 8.5.2、Kotlin 2.0.20、compileSdk 34、minSdk 31 是一组验证过的组合，不要随意跳大版本。
- `setup-gradle@v6` 的 `gradle-version` 仍可用；`checkout@v5` / `setup-java@v5` 避免 Node 20 弃用告警。
- Release 重跑同一 commit 会撞 tag；工作流已用 `gh release upload --clobber` 兜底。
- `contents: write` 必须有，否则 `gh release create` 403。
- 如果 `gh` 的 `GH_TOKEN` 是集成令牌、没有建仓权限，改用 keyring 里的用户令牌或 REST API。

### 3.8 产品 / 合规

- 第一视角视频涉及路人隐私；采集、存储、传输要有合规方案。
- debug APK 只适合内部调试；正式分发必须配置 release 签名。
- 眼镜上不要做需要长时间阅读的 UI；信息密度要低，中央视野尽量留空。
- 所有文案用简短中文，避免 emoji 和生僻符号。

## 4. 参考链接

### 4.1 Rokid 官方

| 内容 | 链接 |
| --- | --- |
| 裸机开发入口（SDK 页，含 1.0.0 更新说明） | <https://developerdoc.rokid.com/sdk?lang=zh> |
| 裸机开发概览 | <https://developerdoc.rokid.com/sprite> |
| Rokid 开放平台 | <https://open.rokid.com/sdk?lang=zh> |
| Rokid Glasses 产品页（硬件规格） | <https://global.rokid.com/products/rokid-glasses> |
| 乐奇 AI 眼镜规格页 | <https://glasses.rokid.com/profile> |
| Rokid Glass 旧版文档（适配思路可参考） | <https://rokid.github.io/glass-docs/> |
| 按键与侧边触控（Glass3 文档，广播 Action 可参考） | [按键与侧边触控](https://x-docs.rokid.com/docs/代码示例/50-system/01-按键与侧边触控.html) |
| 自启动与按键拦截自定义 | [应用自启动与按键拦截自定义](https://x-docs.rokid.com/docs/faq/应用自启动与按键拦截自定义.html) |
| Glass3 FAQ（480×640、横竖屏约束） | [Glass3 FAQ](https://x-docs.rokid.com/docs/faq/常见问题.html) |
| Glass3 SDK Demo 仓库 | <https://github.com/RokidSupport/glass3_sdk_demo> |

> `x-docs.rokid.com` 主要是 Glass3 / 企业版 SDK 文档；Rokid Glasses 裸机开发以 `developerdoc.rokid.com` 为准，广播 Action 和屏幕约束可交叉参考。

### 4.2 Android 官方

| 内容 | 链接 |
| --- | --- |
| CameraX 概览 | <https://developer.android.com/media/camera/camerax> |
| CameraX 版本与 Release Notes | <https://developer.android.com/jetpack/androidx/releases/camera> |
| 传感器概览 | <https://developer.android.com/develop/sensors-and-location/sensors/sensors_overview> |
| 所有文件访问权限 | <https://developer.android.com/training/data-storage/manage-all-files> |
| Compose | <https://developer.android.com/jetpack/compose> |
| adb | <https://developer.android.com/tools/adb> |
| GitHub Actions | <https://docs.github.com/actions> |
| gradle/actions | <https://github.com/gradle/actions> |

## 5. 本仓库可复用实现

| 能力 | 文件 |
| --- | --- |
| 屏幕常量 / 安全区 | [CONSTANT.kt](../app/src/main/java/com/rokid/video/app/CONSTANT.kt) |
| 480×640 / density=1 视口 | [GlassesViewport.kt](../app/src/main/java/com/rokid/video/ui/design/GlassesViewport.kt) |
| 输入分发 / 有序广播 | [BareGlassesInputDispatcher.kt](../app/src/main/java/com/rokid/video/input/BareGlassesInputDispatcher.kt) |
| 广播 Action 表 | [KeyEventAction.kt](../app/src/main/java/com/rokid/video/input/KeyEventAction.kt) |
| 权限检查 | [BarePermissions.kt](../app/src/main/java/com/rokid/video/utils/BarePermissions.kt) |
| 录制状态机 / CameraX | [VideoRecorder.kt](../app/src/main/java/com/rokid/video/record/VideoRecorder.kt) |
| IMU 采集 | [ImuRecorder.kt](../app/src/main/java/com/rokid/video/record/ImuRecorder.kt) |
| 会话目录 / meta | [VideoStorage.kt](../app/src/main/java/com/rokid/video/record/VideoStorage.kt) |
| 主界面 / 权限流程 | [RecordScreen.kt](../app/src/main/java/com/rokid/video/ui/RecordScreen.kt) |
| WakeLock | [WakeLockManager.kt](../app/src/main/java/com/rokid/video/power/WakeLockManager.kt) |
| 电量监听 | [BatteryMonitor.kt](../app/src/main/java/com/rokid/video/power/BatteryMonitor.kt) |
| CI / Release | [build.yml](../.github/workflows/build.yml) |

## 6. AI 接手检查清单

- [ ] 先读本文 + `AGENTS.md` + `ARCHITECTURE.md`
- [ ] `gradle assembleDebug` 通过（或 CI 绿）
- [ ] `adb devices` 能看到设备，`adb install -r` 成功
- [ ] 应用启动后是 480×640 黑底绿字，没有内容被安全区裁掉
- [ ] 单击/双击/长按 TouchPad 与镜腿键都能被正确分发，且不触发系统默认行为
- [ ] 相机能录制 1080p30，文件落盘，`ffprobe` 校验通过
- [ ] 公共目录不可写时能回退应用专属目录
- [ ] IMU 有数据时 `imu.file` 非空；无 IMU 时录制仍继续
- [ ] 录制结束/双击退出/低电量停止都不会留下未释放的 WakeLock
- [ ] 改动后同步更新 README / 架构 / 数据 / 开发文档

## 7. 版本与免责声明

- 本文基于 2026-12 的官方文档与 RokidVideo 1.1 的实测经验整理。
- Rokid 官方文档、固件版本、可用传感器可能变化；涉及硬件能力时以设备实测（`adb shell dumpsys`、`adb shell getprop`）为准。
- 官方裸机开发文档入口若调整，以 <https://developerdoc.rokid.com/> 为准。