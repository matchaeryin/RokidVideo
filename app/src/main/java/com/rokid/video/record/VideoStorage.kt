package com.rokid.video.record

import android.os.Environment
import com.rokid.video.app.CONSTANT
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 录像归档。
 *
 * 目录结构（优先公共存储，便于 adb pull；不可写时回退应用专属目录）：
 *   /sdcard/Pictures/bare_video/
 *     └─ video_yyyyMMdd_HHmmss_HHmmss.mp4   ← 日期 + 开始/结束录制时间
 * 回退：/sdcard/Android/data/com.rokid.video/files/Pictures/bare_video/...
 *
 * 录制过程中先写 `video_yyyyMMdd_HHmmss.pending.mp4`，结束时重命名为最终文件名
 * （录制开始时还不知道结束时间，故先落临时名）。
 */
class VideoStorage {

    private val dateFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
    private val timeFmt = SimpleDateFormat("HHmmss", Locale.US)
    private val dateTimeFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    /** 本次录制的临时文件 */
    @Volatile
    var pendingFile: File? = null
        private set

    /** 每次取用时重新挑选可写目录：授权 MANAGE_EXTERNAL_STORAGE 后无须重启即可生效 */
    private fun rootDir(): File = firstWritableDir(
        // 官方优先级：/sdcard 硬编码路径
        File("/sdcard/Pictures/${CONSTANT.VIDEO_DIR_NAME}"),
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), CONSTANT.VIDEO_DIR_NAME),
        // 回退应用专属目录（无需 MANAGE_EXTERNAL_STORAGE 也能写）
        File(
            Environment.getExternalStorageDirectory(),
            "Android/data/com.rokid.video/files/Pictures/${CONSTANT.VIDEO_DIR_NAME}"
        ),
        File("/data/data/com.rokid.video/files/Pictures/${CONSTANT.VIDEO_DIR_NAME}")
    )

    private fun firstWritableDir(vararg candidates: File): File {
        for (dir in candidates) {
            runCatching {
                if (!dir.exists()) dir.mkdirs()
                if (dir.isDirectory && dir.canWrite()) return dir
            }
        }
        return candidates.last().also { it.mkdirs() }
    }

    /** 录制开始：创建临时文件（MediaRecorder 直接写入该路径） */
    fun newPendingFile(): File {
        val f = File(rootDir(), "video_${dateTimeFmt.format(System.currentTimeMillis())}.pending.mp4")
        pendingFile = f
        return f
    }

    /**
     * 录制结束：把临时文件重命名为 `video_yyyyMMdd_HHmmss_HHmmss.mp4`。
     * @return 最终文件；重命名失败时返回原文件，文件内容不受影响
     */
    fun finalize(startMs: Long, endMs: Long): File? {
        val src = pendingFile ?: return null
        pendingFile = null
        if (!src.exists()) return null
        val name = "video_${dateFmt.format(startMs)}_${timeFmt.format(startMs)}_${timeFmt.format(endMs)}.mp4"
        val dst = File(src.parentFile, name)
        return if (src.renameTo(dst)) dst else src
    }

    /** 丢弃临时文件（录制失败且无有效数据时） */
    fun discardPending() {
        pendingFile?.let { runCatching { if (it.exists()) it.delete() } }
        pendingFile = null
    }
}