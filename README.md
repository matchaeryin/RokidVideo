# RokidVideo · 眼镜录像

Rokid Glasses 裸机（不依赖 Rokid SDK）录像应用：调用眼镜摄像头录制 **1080p30 MP4**，同时录入麦克风声音，文件按日期与起止时间命名，便于 `adb pull` 归档。

- 仓库：<https://github.com/matchaeryin/RokidVideo>（私有）
- 包名：`com.rokid.video`
- 当前版本：`1.0`（versionCode 1）

## 功能与规格

| 项目 | 说明 |
| --- | --- |
| 分辨率 | 固定 1920×1080（CameraX `Quality.FHD`），不支持时直接报错，不静默降级 |
| 帧率 | 固定 30fps，通过 Camera2 `CONTROL_AE_TARGET_FPS_RANGE=[30,30]` 钉住传感器 |
| 音频 | 单文件 MP4，含麦克风音轨（`withAudioEnabled()`） |
| 编码 | CameraX `Recorder` 默认编码（H.264 + AAC） |
| 落盘 | `/sdcard/Pictures/bare_video/video_yyyyMMdd_HHmmss_HHmmss.mp4` |
| 交互 | TouchPad / 镜腿单击开始·结束；双击退出（录制中先保存） |
| 电量保护 | 低于 5% 自动停止并保存 |
| 屏幕 | 480×640，安全区 y=80~560，黑底绿字，亮度 30% |
| 平台 | Android 12+（minSdk 31，targetSdk 34） |

## 快速开始

### 1. 安装

从 [Releases](https://github.com/matchaeryin/RokidVideo/releases) 下载最新 `RokidVideo-<sha>.apk`，或：

```bash
adb install -r RokidVideo-<sha>.apk
```

### 2. 首次授权

1. 单击 TouchPad 开始录制，系统弹出相机/麦克风授权，选择允许。
2. 随后跳转「所有文件访问权限」设置页，为「录像」开启该权限。
   - 开启后文件才会落到公共目录 `/sdcard/Pictures/bare_video/`。
   - 未开启时应用会停留在引导状态，再次单击会重新打开该设置页。
3. 返回应用后会自动开始录制。

### 3. 录制

| 操作 | 效果 |
| --- | --- |
| 单击 TouchPad / 镜腿功能键 | 开始录制；录制中再次单击则结束并保存 |
| 双击 TouchPad / 镜腿功能键 | 退出应用；录制中会先停止、等文件保存完成再退出 |
| 电量 < 5% | 自动停止并保存，避免掉电损坏文件 |

录制中右上角显示红点与 `录制中 mm:ss`，左上角显示电量。

## 输出位置

优先写入公共目录（可直接 `adb pull`）：

```text
/sdcard/Pictures/bare_video/
├─ video_20260925_143012_143512.mp4
├─ video_20260925_150001_150845.mp4
└─ ...
```

文件名规则：`video_<日期>_<开始时间>_<结束时间>.mp4`。

录制过程中先写临时文件 `video_yyyyMMdd_HHmmss.pending.mp4`，结束后重命名；同秒重名自动追加 `_2`、`_3`，不会覆盖已有录像。

若未授予「所有文件访问权限」，应用会引导开启；存储层在公共目录不可写时按以下顺序回退：

1. `/sdcard/Android/data/com.rokid.video/files/Pictures/bare_video/`
2. `/data/data/com.rokid.video/files/Pictures/bare_video/`

拉取示例：

```bash
adb shell ls -l /sdcard/Pictures/bare_video
adb pull /sdcard/Pictures/bare_video/ ./bare_video/
```

## 构建

### GitHub Actions（推荐）

推送到 `main` 即触发 `.github/workflows/build.yml`：

1. JDK 17 + Gradle 8.9
2. `gradle assembleDebug`
3. 生成 `RokidVideo-<sha7>.apk`
4. 创建 Release `v<sha7>` 并上传 APK

也可在 Actions 页面手动 `Run workflow`。

### 本地构建

前置：JDK 17、Android SDK 34、Gradle 8.9（仓库未内置 wrapper）。

```bash
# local.properties（不要提交）
sdk.dir=/path/to/Android/Sdk

gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

## 项目结构

```text
RokidVideo/
├─ app/src/main/java/com/rokid/video/
│  ├─ MainActivity.kt              # Activity：全屏/亮度/按键分发
│  ├─ VideoApp.kt                  # Application 占位
│  ├─ app/CONSTANT.kt              # 屏幕、分辨率、帧率、目录常量
│  ├─ record/
│  │  ├─ VideoRecorder.kt          # 录制状态机 + CameraX 绑定
│  │  └─ VideoStorage.kt           # 目录选择、临时文件、重命名归档
│  ├─ ui/
│  │  ├─ RecordScreen.kt           # 录像主界面（权限、状态、手势）
│  │  ├─ design/                   # 480×640 裸屏 UI 组件
│  │  └─ theme/                    # 黑底 + 荧光绿主题
│  ├─ input/                       # TouchPad/镜腿按键与有序广播
│  ├─ power/                       # 电量监听、WakeLock
│  └─ utils/                       # 权限检查、时长格式化
├─ .github/workflows/build.yml     # CI：构建 + Release
└─ docs/                           # 架构、开发文档
```

## 文档

- [架构说明](docs/ARCHITECTURE.md)：分层、录制时序、状态机、关键设计决策
- [开发指南](docs/DEVELOPMENT.md)：构建、调试、常见改动、排障
- [AGENTS.md](AGENTS.md)：给后续 AI/接手者的速览与不变量

## 已知限制

- **固定 1080p30**：设备不支持 FHD 录像时启动失败，不会自动降到 720p。需要 720p 时见开发指南。
- **无暂停/续录**：结束即保存，再次单击开始新文件。
- **无分段**：单次录制是一个文件，长时间录制受存储空间限制。
- **方向**：视频方向由 CameraX 根据显示旋转决定；不同固件/佩戴方向可能需要在 `VideoCapture` 上显式设置 `targetRotation`。
- **Debug 签名**：CI 产出的是 debug APK，正式分发需配置 release 签名。
- **无自动化测试**：CI 目前只验证编译。

## 相关项目

- `RokidCapture`：按帧抓拍 + 音频采集（同一副眼镜，另一套采集策略）。