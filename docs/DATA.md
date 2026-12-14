# 采集数据说明与操作手册

面向采集使用者：如何连接眼镜、安装、采集、取数，以及每种数据的详细参数。架构见 [ARCHITECTURE.md](ARCHITECTURE.md)，开发调试见 [DEVELOPMENT.md](DEVELOPMENT.md)。

## 1. 操作方式

### 1.1 连接眼镜与安装

```bash
# 连接眼镜后确认设备在线
adb devices

# 安装最新 APK（-r 覆盖安装，保留旧数据）
adb install -r RokidVideo-<sha>.apk

# 启动应用
adb shell am start -n com.rokid.video/.MainActivity
```

### 1.2 采集操作（眼镜端手势）

| 操作 | 效果 |
| --- | --- |
| 单击 TouchPad / 镜腿功能键 | 开始录制；录制中再次单击 → 停止并保存 |
| 双击 TouchPad / 镜腿功能键 | 退出应用；录制中会先停止、等文件保存完成再退出 |
| 电量 < 5% | 自动停止并保存，避免掉电损坏文件 |

首次使用需授权：相机/麦克风（系统弹窗）+「所有文件访问权限」（跳转系统设置）。授权后返回自动开始录制。

### 1.3 数据管理

```bash
# 查看所有会话
adb shell ls /sdcard/Pictures/bare_video/

# 查看所有会话详情（含文件大小）
adb shell ls -l /sdcard/Pictures/bare_video/

# 查看某个会话内部
adb shell ls -l /sdcard/Pictures/bare_video/session_20261104_143012/

# 拉取全部会话到电脑当前目录
adb pull /sdcard/Pictures/bare_video/ ./

# 只拉取某个会话
adb pull /sdcard/Pictures/bare_video/session_20261104_143012/ ./

# 查看会话元数据
adb shell cat /sdcard/Pictures/bare_video/session_*/meta.json

# 查看 IMU 数据前几行
adb shell head -n 5 /sdcard/Pictures/bare_video/session_*/imu_*.csv

# 删除全部会话（清空所有采集数据，谨慎操作）
adb shell rm -rf /sdcard/Pictures/bare_video/*

# 强制停止应用（录制中强停可能导致文件不完整，请先在眼镜上单击停止）
adb shell am force-stop com.rokid.video
```

> 注意：`rm -rf` 前务必确认已 `adb pull`。录制过程中不要拔线/强停应用，正常停止时应用会先写完 MP4 尾帧再保存。

## 2. 文件结构

每次录制创建一个独立会话目录，目录名为录制开始时间：

```text
/sdcard/Pictures/bare_video/
└─ session_yyyyMMdd_HHmmss/          ← 会话开始时间
   ├─ video_yyyyMMdd_HHmmss_HHmmss.mp4  ← 视频 + 音频（开始-结束时间）
   ├─ imu_yyyyMMdd_HHmmss.csv           ← IMU 数据（会话开始时间命名）
   └─ meta.json                         ← 会话元数据
```

- 视频录制中先写 `video_yyyyMMdd_HHmmss.pending.mp4`，正常结束后重命名为最终名字。
- 同一秒内出现重名时自动追加 `_2`、`_3`，不会覆盖已有会话。
- 未授予「所有文件访问权限」时回退到应用专属目录：
  `/sdcard/Android/data/com.rokid.video/files/Pictures/bare_video/`
- 录制异常且无有效数据时会话目录会被自动清理；有数据但中断时保留文件，`meta.json` 标记 `status=interrupted`。

## 3. 数据参数详解

### 3.1 视频 MP4

| 参数 | 值 | 说明 |
| --- | --- | --- |
| 分辨率 | 1920×1080（FHD） | CameraX `QualitySelector.from(Quality.FHD)`，不支持时启动失败，不静默降级 |
| 帧率 | 30fps | `CONTROL_AE_TARGET_FPS_RANGE=[30,30]` 钉住传感器；极端暗光下曝光时间变长仍可能轻微掉帧 |
| 视频编码 | H.264 | CameraX `Recorder` 默认编码器 |
| 码率 | 系统编码器自动选择 | 1080p30 通常在 8–16 Mbps 量级，实际值随场景运动量变化 |
| 音频编码 | AAC | CameraX 默认 `AudioConfig`（通常单声道 44.1kHz），与视频封装在同一 MP4 |
| 封装 | MP4 | 录制中为 `.pending.mp4` 临时文件 |
| 时长上限 | 无软件限制 | 受存储空间与电量约束；`meta.json` 记录实际时长 |
| 方向 | 由 CameraX 按显示旋转写入 | 不同固件/佩戴方向可能需要在 `VideoCapture` 上显式设置 `targetRotation` |

用 ffprobe 校验（在本机执行）：

```bash
ffprobe -v error -show_entries stream=codec_type,codec_name,width,height,avg_frame_rate,bit_rate \
  -of default=noprint_wrappers=1 video_xxx.mp4
```

存储估算：按 10 Mbps 计约 **4.5 GB/小时**；按 16 Mbps 计约 **7 GB/小时**。

### 3.2 IMU CSV

| 参数 | 值 | 说明 |
| --- | --- | --- |
| 传感器 | accelerometer（加速度计）、gyroscope（陀螺仪）、rotation_vector（旋转矢量） | 设备提供几个记几个；全部缺失时录制继续，`meta.json` 的 `imu.file` 为 null |
| 名义采样率 | 约 50 Hz | `SensorManager.SENSOR_DELAY_GAME`，名义间隔 `SAMPLE_RATE_US = 20000` 微秒；实际频率随设备与负载浮动 |
| 单位 | 加速度 m/s²，陀螺仪 rad/s，旋转矢量四元数（x,y,z,w） | Android 传感器标准单位 |
| 硬件信息 | name / vendor / version / maximumRange / resolution / minDelay / power | 来自 `Sensor` 对象，写入 `meta.json` 的 `imu.sensor_details` |
| 写盘 | 单线程后台 executor | 不阻塞相机录制；每 50 条样本 flush 一次 |
| 停止时机 | 单击停止时立即关闭 CSV | 视频 Finalize 可能晚几十到几百毫秒，末尾少量帧可能没有 IMU 样本 |

CSV 格式：

```text
sensor,timestamp_ns,wallclock_ms,x,y,z,w
accelerometer,123456789000,1790000000123.456,0.12,-0.03,9.78,
gyroscope,123456789000,1790000000123.456,0.001,0.002,-0.001,
rotation_vector,123456789000,1790000000123.456,0.01,0.02,0.03,0.99
```

| 列 | 含义 |
| --- | --- |
| `sensor` | 传感器名称：`accelerometer` / `gyroscope` / `rotation_vector` |
| `timestamp_ns` | `SensorEvent.timestamp`，纳秒，与 `SystemClock.elapsedRealtimeNanos()` 同基准（不含时区/墙钟） |
| `wallclock_ms` | 墙钟毫秒 = 录制开始时的墙钟偏移 + `timestamp_ns`，可直接与 `meta.json` 的时间戳对齐 |
| `x,y,z` | 三轴数值 |
| `w` | 四元数 w 分量，仅 `rotation_vector` 有值，其余传感器为空 |

对齐方法：以 `meta.json` 中 `video.started_at_ms` 为视频 0 点（墙钟毫秒），CSV 的 `wallclock_ms` 是绝对墙钟毫秒，二者直接相减得到每个 IMU 样本相对视频起点的时间。

查询设备实际的传感器硬件（型号、厂商、最大速率）：

```bash
adb shell dumpsys sensors | grep -iE "accel|gyro|rotation|vendor|name"
```

### 3.3 meta.json

会话元数据，录制开始时写入 `status=recording`（崩溃后仍可追溯），正常结束后覆写为最终内容：

```json
{
  "session_id": "session_20261104_143012",
  "session_path": "/sdcard/Pictures/bare_video/session_20261104_143012",
  "started_at_ms": 1790000000000,
  "timezone": "Asia/Shanghai",
  "device": {
    "manufacturer": "Rokid",
    "model": "Rokid Glasses",
    "android_release": "12",
    "sdk_int": 31
  },
  "app": { "package": "com.rokid.video", "version": "1.1" },
  "status": "complete",
  "ended_at_ms": 1790000035000,
  "duration_ms": 35000,
  "video": {
    "file": "video_20261104_143012_143035.mp4",
    "path": "/sdcard/Pictures/bare_video/session_20261104_143012/video_20261104_143012_143035.mp4",
    "width": 1920, "height": 1080, "fps": 30, "audio": true,
    "bytes": 46000000,
    "started_at_ms": 1790000000120,
    "ended_at_ms": 1790000035120,
    "duration_ms": 35000,
    "complete": true
  },
  "imu": {
    "file": "imu_20261104_143012.csv",
    "path": "/sdcard/Pictures/bare_video/session_20261104_143012/imu_20261104_143012.csv",
    "sensors": ["accelerometer", "gyroscope", "rotation_vector"],
    "sensor_details": [
      {
        "type": "accelerometer",
        "name": "BMI270 Accelerometer",
        "vendor": "Bosch",
        "version": 1,
        "max_range": 78.4532,
        "resolution": 0.0023956298,
        "min_delay_us": 5000,
        "power_ma": 0.15
      },
      {
        "type": "gyroscope",
        "name": "BMI270 Gyroscope",
        "vendor": "Bosch",
        "version": 1,
        "max_range": 34.906586,
        "resolution": 0.0010652642,
        "min_delay_us": 5000,
        "power_ma": 0.65
      }
    ],
    "sample_rate_us": 20000,
    "sample_rate_hz": 50,
    "samples": 5250
  }
}
```

| 字段 | 含义 |
| --- | --- |
| `status` | `recording`（录制中/崩溃残留）、`complete`（正常结束）、`interrupted`（中断但有数据） |
| `started_at_ms` / `ended_at_ms` | 会话开始/结束的墙钟毫秒（北京时间，跟随设备时区） |
| `video.started_at_ms` | 视频录制起点（与 IMU 的 `wallclock_ms` 对齐用这个） |
| `video.duration_ms` | 编码器报告的实际录制时长，与文件 PTS 一致 |
| `video.complete` | false 表示中断保留的不完整文件 |
| `imu.sensors` | 实际注册成功的传感器列表 |
| `imu.sensor_details` | 每个传感器的硬件信息：`type`/`name`/`vendor`/`version`/`max_range`/`resolution`/`min_delay_us`/`power_ma` |
| `imu.sample_rate_us` | 名义采样间隔（微秒），20000 = 50Hz；实际频率请用 CSV 实测 |
| `imu.sample_rate_hz` | 名义采样率（Hz），由 `1_000_000 / sample_rate_us` 计算 |
| `imu.samples` | 本次会话写入的样本总数（三个传感器合计） |

### 3.4 时间基准汇总

| 数据 | 基准 | 用途 |
| --- | --- | --- |
| 视频帧 | MP4 容器 PTS（相对视频起点） | 播放、抽帧 |
| `video.started_at_ms` | 墙钟（UTC 毫秒） | 视频与 IMU 对齐的锚点 |
| IMU `timestamp_ns` | `elapsedRealtimeNanos` 基准 | 设备内单调时间，不受改时间影响 |
| IMU `wallclock_ms` | 墙钟（UTC 毫秒） | 直接与 `video.started_at_ms` 对齐 |

已知精度限制：视频只有容器级 PTS，没有逐帧传感器时间戳；IMU 与视频的对齐精度受「视频起点墙钟 + 容器 PTS」限制，通常在几十毫秒量级。需要传感器级精度时，需在端上并发一路 `ImageAnalysis` 记录每帧 `ImageInfo.timestamp`（见架构文档扩展点）。

## 4. 常见问题

| 现象 | 处理 |
| --- | --- |
| 会话目录里没有 `imu_*.csv` | 设备无可用 IMU 传感器；用 `adb shell dumpsys sensors` 确认。录制不受影响 |
| `meta.json` 停在 `status=recording` | 进程在录制中被杀；视频若已落盘可手动改后缀使用，IMU CSV 已写部分有效 |
| 视频文件是 `.pending.mp4` | 录制未正常结束（强停/掉电）；文件通常可播放，可手动去掉 `.pending` |
| IMU 频率明显低于 50Hz | 设备负载或固件限流；以 CSV 实测间隔为准，`meta.json` 记录的是名义值 |
| 100Hz 以上需求 | 改 `ImuRecorder.SENSOR_DELAY` 为 `SENSOR_DELAY_FASTEST`；Android 12+ 超过 200Hz 需 `HIGH_SAMPLING_RATE_SENSORS` 权限 |