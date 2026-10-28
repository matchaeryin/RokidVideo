package com.rokid.video.record

import android.content.Context
import android.os.Environment
import com.rokid.video.app.CONSTANT
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 录像归档。
 *
 * 目录优先级（前者可写即用，便于 adb pull）：
 *   1. /sdcard/Pictures/bare_video/
 *   2. 公共 Pictures/bare_video/
 *   3. 应用专属外部目录 Android/data/<pkg>/files/Pictures/bare_video/
 *   4. 应用内部目录 files/Pictures/bare_video/
 *
 * 文件名：
 *   - 录制中：video_yyyyMMdd_HHmmss.pending.mp4
 *   - 结束后：video_yyyyMMdd_HHmmss_HHmmss.mp4（日期 + 开始/结束时间）
 *   - 同秒重名时追加 _2、_3…，避免覆盖已有录像
 *
 * 录制开始时还不知道结束时间，因此先写临时名，Finalize 后再重命名。
 */
class VideoStorage(private val context: Context) {

    private val dateFmt = DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US)
    private val timeFmt = DateTimeFormatter.ofPattern("HHmmss", Locale.US)
    private val dateTimeFmt = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    /** 本次录制的临时文件 */
    @Volatile
    var pendingFile: File? = null
        private set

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

    /** 录制开始：创建临时文件（编码器直接写入该路径） */
    fun newPendingFile(): File {
        val file = File(
            rootDir(),
            "video_${format(System.currentTimeMillis(), dateTimeFmt)}.pending.mp4"
        )
        pendingFile = file
        return file
    }

    /**
     * 录制结束：把临时文件重命名为 `video_yyyyMMdd_HHmmss_HHmmss.mp4`。
     *
     * @return 最终文件；重命名失败时返回原文件，文件内容不受影响
     */
    fun finalize(startMs: Long, endMs: Long): File? {
        val src = pendingFile ?: return null
        pendingFile = null
        if (!src.exists()) return null

        val base = "video_${format(startMs, dateFmt)}_" +
            "${format(startMs, timeFmt)}_${format(endMs, timeFmt)}"
        val dst = uniqueFile(src.parentFile, base)
        return if (src.renameTo(dst)) dst else src
    }

    /** 丢弃临时文件（录制失败且无有效数据时） */
    fun discardPending() {
        pendingFile?.let { runCatching { if (it.exists()) it.delete() } }
        pendingFile = null
    }

    private fun uniqueFile(parent: File?, base: String): File {
        val dir = parent ?: context.filesDir
        var candidate = File(dir, "$base.mp4")
        var index = 2
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$index.mp4")
            index++
        }
        return candidate
    }

    private fun format(epochMs: Long, formatter: DateTimeFormatter): String =
        Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(formatter)
}