package com.rokid.video.record

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** 单个 IMU 传感器的硬件信息，写入 meta.json */
data class ImuSensorInfo(
    val type: String,
    val name: String,
    val vendor: String,
    val version: Int,
    val maxRange: Float,
    val resolution: Float,
    val minDelayUs: Int,
    val powerMa: Float
)

/** IMU 采集结果，写入 meta.json */
data class ImuInfo(
    val file: File?,
    val sensors: List<String>,
    val sensorDetails: List<ImuSensorInfo>,
    val sampleRateUs: Int,
    val sampleCount: Long
)

/**
 * IMU 记录器：加速度计 + 陀螺仪 + 旋转矢量，输出 CSV。
 *
 * CSV 列：`sensor,timestamp_ns,wallclock_ms,x,y,z,w`
 * - `timestamp_ns`：`SensorEvent.timestamp`，与 `SystemClock.elapsedRealtimeNanos()` 同基准
 * - `wallclock_ms`：录制开始时的墙钟偏移 + timestamp，便于与视频 PTS 对齐
 * - `w`：仅旋转矢量有值，其余为空
 *
 * 采样率：`SENSOR_DELAY_GAME`（约 50Hz）。写盘在单线程 executor，避免阻塞传感器回调。
 */
class ImuRecorder(private val context: Context) {

    companion object {
        private const val TAG = "ImuRecorder"
        private const val HEADER = "sensor,timestamp_ns,wallclock_ms,x,y,z,w"

        /** 名义采样间隔（微秒）；SENSOR_DELAY_GAME 在多数设备上约 50Hz */
        const val SAMPLE_RATE_US = 20_000

        private const val SENSOR_DELAY = SensorManager.SENSOR_DELAY_GAME
        private const val FLUSH_EVERY = 50L
    }

    private val sensorManager: SensorManager? =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    private val sampleCount = AtomicLong(0)
    private val registeredSensors = mutableListOf<String>()
    private val registeredSensorDetails = mutableListOf<ImuSensorInfo>()
    private val sensorNames = mutableMapOf<Int, String>()

    @Volatile private var running = false
    @Volatile private var writer: BufferedWriter? = null
    @Volatile private var executor: ExecutorService? = null
    @Volatile private var file: File? = null
    @Volatile private var wallClockOffsetMs = 0.0
    private var lastInfo: ImuInfo? = null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!running) return
            val name = sensorNames[event.sensor.type] ?: return
            val timestampNs = event.timestamp
            val values = event.values.copyOf()
            sampleCount.incrementAndGet()
            runCatching {
                executor?.execute { writeLine(name, timestampNs, values) }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /** 开始记录；无可用传感器或文件打开失败时返回 false */
    fun start(target: File): Boolean {
        if (running) return false

        // 新会话开始前清空上一次的结果，避免启动失败时把旧 IMU 信息写进新 meta
        lastInfo = null
        file = null
        sampleCount.set(0)
        registeredSensors.clear()
        registeredSensorDetails.clear()
        sensorNames.clear()

        val manager = sensorManager ?: return false

        val available = buildList {
            manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                add("accelerometer" to it)
            }
            manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
                add("gyroscope" to it)
            }
            manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
                add("rotation_vector" to it)
            }
        }
        if (available.isEmpty()) {
            Log.w(TAG, "no IMU sensors available")
            return false
        }

        return try {
            val out = BufferedWriter(
                OutputStreamWriter(FileOutputStream(target, false), Charsets.UTF_8)
            )
            out.write(HEADER)
            out.newLine()
            out.flush()

            writer = out
            file = target
            wallClockOffsetMs =
                System.currentTimeMillis() - SystemClock.elapsedRealtimeNanos() / 1_000_000.0
            executor = Executors.newSingleThreadExecutor { r -> Thread(r, "ImuWriter") }

            available.forEach { (name, sensor) ->
                if (manager.registerListener(listener, sensor, SENSOR_DELAY)) {
                    registeredSensors.add(name)
                    registeredSensorDetails.add(
                        ImuSensorInfo(
                            type = name,
                            name = sensor.name,
                            vendor = sensor.vendor,
                            version = sensor.version,
                            maxRange = sensor.maximumRange,
                            resolution = sensor.resolution,
                            minDelayUs = sensor.minDelay,
                            powerMa = sensor.power
                        )
                    )
                    sensorNames[sensor.type] = name
                }
            }
            if (registeredSensors.isEmpty()) {
                closeWriter()
                target.delete()
                false
            } else {
                running = true
                Log.i(
                    TAG,
                    "IMU started: ${registeredSensors.joinToString()} -> ${target.absolutePath}"
                )
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "start failed", e)
            runCatching { manager.unregisterListener(listener) }
            closeWriter()
            runCatching { target.delete() }
            false
        }
    }

    /** 停止记录并关闭文件；重复调用返回同一份结果 */
    fun stop(): ImuInfo {
        if (!running) {
            return lastInfo ?: ImuInfo(null, emptyList(), emptyList(), SAMPLE_RATE_US, 0)
        }
        running = false
        runCatching { sensorManager?.unregisterListener(listener) }

        val exec = executor
        val out = writer
        if (exec == null) {
            runCatching {
                out?.flush()
                out?.close()
            }
        } else {
            runCatching {
                exec.submit {
                    runCatching {
                        out?.flush()
                        out?.close()
                    }
                }.get(2, TimeUnit.SECONDS)
            }.onFailure {
                Log.w(TAG, "close writer timeout: ${it.message}")
                exec.shutdownNow()
            }
            exec.shutdown()
        }

        val info = ImuInfo(
            file = file,
            sensors = registeredSensors.toList(),
            sensorDetails = registeredSensorDetails.toList(),
            sampleRateUs = SAMPLE_RATE_US,
            sampleCount = sampleCount.get()
        )
        lastInfo = info
        writer = null
        executor = null
        Log.i(TAG, "IMU stopped: ${info.sampleCount} samples, ${info.sensors}")
        return info
    }

    private fun writeLine(name: String, timestampNs: Long, values: FloatArray) {
        val out = writer ?: return
        val wallclockMs = wallClockOffsetMs + timestampNs / 1_000_000.0
        val w = if (values.size >= 4) String.format(Locale.US, "%.6f", values[3]) else ""
        val line = String.format(
            Locale.US,
            "%s,%d,%.3f,%.6f,%.6f,%.6f,%s",
            name,
            timestampNs,
            wallclockMs,
            values.getOrElse(0) { 0f },
            values.getOrElse(1) { 0f },
            values.getOrElse(2) { 0f },
            w
        )
        runCatching {
            out.write(line)
            out.newLine()
            if (sampleCount.get() % FLUSH_EVERY == 0L) out.flush()
        }
    }

    private fun closeWriter() {
        runCatching {
            writer?.flush()
            writer?.close()
        }
        writer = null
        executor?.shutdown()
        executor = null
    }
}