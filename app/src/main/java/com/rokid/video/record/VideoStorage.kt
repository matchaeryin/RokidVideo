package com.rokid.video.record

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.Log
import com.rokid.video.app.CONSTANT
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 一次录制会话。
 *
 * 目录结构：
 *   session_yyyyMMdd_HHmmss/
 *     ├─ video_yyyyMMdd_HHmmss_HHmmss.mp4
 *     ├─ imu_yyyyMMdd_HHmmss.csv
 *     └─ meta.json
 */
data class RecordingSession(
    val dir: File,
    val pendingVideo: File,
    val imuFile: File,
    val metaFile: File,
    val startedAtMs: Long
)

/**
 * 录像归档。
 *
 * 根目录优先级（前者可写即用，便于 adb pull）：
 *   1. /sdcard/Pictures/bare_video/
 *   2. 公共 Pictures/bare_video/
 *   3. 应用专属外部目录 Android/data/<pkg>/files/Pictures/bare_video/
 *   4. 应用内部目录 files/Pictures/bare_video/
 *
 * 每次录制创建独立 session 目录；录制中视频先写 `.pending.mp4`，
 * Finalize 后重命名为 `video_yyyyMMdd_HHmmss_HHmmss.mp4`。
 * 同秒重名时追加 `_2`、`_3`…，避免覆盖已有录像。
 */
class VideoStorage(private val context: Context) {

    companion object {
        private const val TAG = "VideoStorage"
    }

    private val dateFmt = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US)
    private val timeFmt = DateTimeFormatter.ofPattern("HHmmss", Locale.US)
    private val dateTimeFmt = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    /**
     * 每次取用时重新挑选可写目录。
     * 用户刚在系统设置里授予 MANAGE_EXTERNAL_STORAGE 后无需重启即可生效。
     */
    private fun rootDir(): File {
        val dirName = CONSTANT.VIDEO_DIR_NAME
        val candidates = buildList {
            add(File("/sdcard/Pictures/$dirName"))
            add(
                File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    dirName
                )
            )
            context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.let {
                add(File(it, dirName))
            }
            add(File(context.filesDir, "Pictures/$dirName"))
        }
        return candidates.firstOrNull { ensureWritable(it) }
            ?: File(context.filesDir, "Pictures/$dirName").also { it.mkdirs() }
    }

    /** 目录存在且能真实写入（canWrite 在部分分区上不可靠，故用探针文件验证） */
    private fun ensureWritable(dir: File): Boolean = try {
        if (!dir.isDirectory) dir.mkdirs()
        if (!dir.isDirectory) {
            false
        } else {
            val probe = File(dir, ".write_probe")
            probe.delete()
            probe.createNewFile() && probe.delete()
        }
    } catch (_: Exception) {
        false
    }

    /** 录制开始：创建 session 目录、临时视频、IMU 文件，并写入初始 meta */
    fun newSession(): RecordingSession {
        val now = System.currentTimeMillis()
        val dir = uniqueDir(rootDir(), "session_${format(now, dateTimeFmt)}")
        if (!dir.isDirectory && !dir.mkdirs()) {
            throw IOException("无法创建会话目录：${dir.absolutePath}")
        }
        val session = RecordingSession(
            dir = dir,
            pendingVideo = File(dir, "video_${format(now, dateTimeFmt)}.pending.mp4"),
            imuFile = File(dir, "imu_${format(now, dateTimeFmt)}.csv"),
            metaFile = File(dir, "meta.json"),
            startedAtMs = now
        )
        writeInitialMeta(session)
        return session
    }

    /**
     * 录制结束：把临时视频重命名为 `video_yyyyMMdd_HHmmss_HHmmss.mp4`。
     *
     * @return 最终文件；重命名失败时返回原文件，文件内容不受影响
     */
    fun finalize(session: RecordingSession, endMs: Long): File? {
        val src = session.pendingVideo
        if (!src.exists()) return null

        val base = "video_${format(session.startedAtMs, dateFmt)}_" +
            "${format(session.startedAtMs, timeFmt)}_${format(endMs, timeFmt)}"
        val dst = uniqueFile(session.dir, base)
        return if (src.renameTo(dst)) dst else src
    }

    /** 写入最终 meta.json；返回是否成功 */
    fun writeMeta(
        session: RecordingSession,
        video: File,
        complete: Boolean,
        videoStartedAtMs: Long,
        endMs: Long,
        durationMs: Long,
        imu: ImuInfo
    ): Boolean {
        val root = baseMeta(session).apply {
            put("status", if (complete) "complete" else "interrupted")
            put("ended_at_ms", endMs)
            put("duration_ms", durationMs)
            put("video", JSONObject().apply {
                put("file", video.name)
                put("path", video.absolutePath)
                put("width", CONSTANT.VIDEO_WIDTH_PX)
                put("height", CONSTANT.VIDEO_HEIGHT_PX)
                put("fps", CONSTANT.VIDEO_FPS)
                put("audio", true)
                put("bytes", video.length())
                put("started_at_ms", videoStartedAtMs)
                put("ended_at_ms", endMs)
                put("duration_ms", durationMs)
                put("complete", complete)
            })
            put("imu", JSONObject().apply {
                put("file", imu.file?.name ?: JSONObject.NULL)
                put("path", imu.file?.absolutePath ?: JSONObject.NULL)
                put("sensors", JSONArray().apply { imu.sensors.forEach { put(it) } })
                put("sensor_details", JSONArray().apply {
                    imu.sensorDetails.forEach { detail ->
                        put(JSONObject().apply {
                            put("type", detail.type)
                            put("name", detail.name)
                            put("vendor", detail.vendor)
                            put("version", detail.version)
                            put("max_range", detail.maxRange.toDouble())
                            put("resolution", detail.resolution.toDouble())
                            put("min_delay_us", detail.minDelayUs)
                            put("power_ma", detail.powerMa.toDouble())
                        })
                    }
                })
                put("sample_rate_us", imu.sampleRateUs)
                put(
                    "sample_rate_hz",
                    if (imu.sampleRateUs > 0) 1_000_000 / imu.sampleRateUs else 0
                )
                put("samples", imu.sampleCount)
            })
        }
        return writeJson(session.metaFile, root)
    }

    /** 丢弃整个会话（录制失败且无有效数据时） */
    fun discardSession(session: RecordingSession) {
        runCatching { if (session.pendingVideo.exists()) session.pendingVideo.delete() }
        runCatching { if (session.imuFile.exists()) session.imuFile.delete() }
        runCatching { if (session.metaFile.exists()) session.metaFile.delete() }
        runCatching { session.dir.delete() }
    }

    /** 录制开始时的初始 meta：即使进程崩溃，也能知道会话与文件对应关系 */
    private fun writeInitialMeta(session: RecordingSession) {
        val root = baseMeta(session).apply {
            put("status", "recording")
            put("video", JSONObject().apply {
                put("pending_file", session.pendingVideo.name)
                put("width", CONSTANT.VIDEO_WIDTH_PX)
                put("height", CONSTANT.VIDEO_HEIGHT_PX)
                put("fps", CONSTANT.VIDEO_FPS)
                put("audio", true)
            })
            put("imu", JSONObject().apply {
                put("file", session.imuFile.name)
                put("sensors", JSONArray())
                put("sensor_details", JSONArray())
                put("sample_rate_us", ImuRecorder.SAMPLE_RATE_US)
                put("sample_rate_hz", 1_000_000 / ImuRecorder.SAMPLE_RATE_US)
            })
        }
        writeJson(session.metaFile, root)
    }

    private fun baseMeta(session: RecordingSession): JSONObject = JSONObject().apply {
        put("session_id", session.dir.name)
        put("session_path", session.dir.absolutePath)
        put("started_at_ms", session.startedAtMs)
        put("timezone", ZoneId.systemDefault().id)
        put("device", JSONObject().apply {
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("android_release", Build.VERSION.RELEASE)
            put("sdk_int", Build.VERSION.SDK_INT)
        })
        put("app", JSONObject().apply {
            put("package", context.packageName)
            put("version", appVersion())
        })
    }

    private fun appVersion(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    }.getOrDefault("unknown")

    private fun writeJson(file: File, json: JSONObject): Boolean = runCatching {
        file.writeText(json.toString(2), Charsets.UTF_8)
        true
    }.getOrElse {
        Log.e(TAG, "write meta failed: ${file.absolutePath}", it)
        false
    }

    private fun uniqueDir(parent: File, base: String): File {
        var candidate = File(parent, base)
        var index = 2
        while (candidate.exists()) {
            candidate = File(parent, "${base}_$index")
            index++
        }
        return candidate
    }

    private fun uniqueFile(parent: File, base: String): File {
        var candidate = File(parent, "$base.mp4")
        var index = 2
        while (candidate.exists()) {
            candidate = File(parent, "${base}_$index.mp4")
            index++
        }
        return candidate
    }

    private fun format(epochMs: Long, formatter: DateTimeFormatter): String =
        Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(formatter)
}