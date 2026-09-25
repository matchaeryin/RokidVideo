package com.rokid.video.record

import android.content.Context
import android.hardware.camera2.CaptureRequest
import android.util.Log
import android.util.Range
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.rokid.video.app.CONSTANT
import com.rokid.video.power.WakeLockManager
import com.rokid.video.utils.BarePermissions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

/** 录制状态 */
sealed interface VideoState {
    /** 未开始，等待用户操作 */
    data object Idle : VideoState

    /** 准备中（绑定相机 / 启动录制 / 保存中） */
    data class Preparing(val message: String) : VideoState

    /** 录制中 */
    data class Recording(val startedAtMs: Long, val bytes: Long) : VideoState

    /** 已保存（含文件路径） */
    data class Saved(val file: File, val complete: Boolean) : VideoState

    /** 出错 */
    data class Error(val message: String) : VideoState
}

/**
 * 视频录制器：CameraX VideoCapture + Recorder，固定 1080p30。
 *
 * 帧率控制：CameraX 1.3 无直接帧率 API，通过 Camera2 互操作钉住
 * `CONTROL_AE_TARGET_FPS_RANGE = [30, 30]`，让传感器稳定输出 30fps。
 *
 * 分辨率：QualitySelector 只请求 FHD（1920×1080），不设回退——
 * 设备不支持 1080p 录像时直接报错，避免悄悄录成低分辨率。
 *
 * 落盘：先写 `video_yyyyMMdd_HHmmss.pending.mp4`，结束后重命名为
 * `video_yyyyMMdd_HHmmss_HHmmss.mp4`（日期 + 开始/结束时间）。
 */
class VideoRecorder(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner
) {
    companion object {
        private const val TAG = "VideoRecorder"

        /** 目标帧率：固定 30fps */
        private const val TARGET_FPS = CONSTANT.VIDEO_FPS

        /** 是否同时录制麦克风声音 */
        private const val AUDIO_ENABLED = true
    }

    private val storage = VideoStorage()
    private val wakeLock = WakeLockManager(context)

    private val _state = MutableStateFlow<VideoState>(VideoState.Idle)
    val state: StateFlow<VideoState> = _state

    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var recordingStartedAt = 0L

    /** 开始录制（必要时先绑定相机） */
    suspend fun start(): Boolean {
        if (_state.value is VideoState.Recording) return true
        if (!BarePermissions.hasCameraAndMic(context)) {
            _state.value = VideoState.Error("缺少相机/麦克风权限")
            return false
        }

        _state.value = VideoState.Preparing("启动相机…")
        if (!bindCamera()) {
            _state.value = VideoState.Error("设备不支持 1080p 录制或相机绑定失败")
            return false
        }
        val capture = videoCapture ?: run {
            _state.value = VideoState.Error("相机未就绪")
            return false
        }

        val pending = storage.newPendingFile()
        val options = FileOutputOptions.Builder(pending).build()
        val pendingRecording = capture.output
            .prepareRecording(context, options)
            .apply { if (AUDIO_ENABLED) withAudioEnabled() }

        recordingStartedAt = System.currentTimeMillis()
        return try {
            recording = pendingRecording.start(ContextCompat.getMainExecutor(context)) { event ->
                onRecordEvent(event)
            }
            wakeLock.acquireForCapture()
            _state.value = VideoState.Recording(recordingStartedAt, 0L)
            Log.i(TAG, "recording -> ${pending.absolutePath} (${CONSTANT.VIDEO_WIDTH_PX}x${CONSTANT.VIDEO_HEIGHT_PX}@$TARGET_FPS)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "start recording failed", e)
            storage.discardPending()
            _state.value = VideoState.Error("录像启动失败：${e.message}")
            false
        }
    }

    /** 结束录制；最终状态在 Finalize 事件中落到 [VideoState.Saved] */
    fun stop() {
        val active = recording
        if (active == null) {
            if (_state.value is VideoState.Recording) _state.value = VideoState.Idle
            return
        }
        _state.value = VideoState.Preparing("保存中…")
        runCatching { active.stop() }
    }

    /** ViewModel/Activity 销毁时调用：仅释放 WakeLock，相机由 Lifecycle 自动解绑 */
    fun release() {
        wakeLock.release()
    }

    /** 绑定 CameraX（幂等）。须已获得 CAMERA 权限。 */
    @OptIn(ExperimentalCamera2Interop::class)
    private suspend fun bindCamera(): Boolean {
        if (videoCapture != null) return true

        val provider = awaitProvider() ?: return false
        provider.unbindAll()

        val cameraInfo = CameraSelector.DEFAULT_BACK_CAMERA
            .filter(provider.getAvailableCameraInfos())
            .firstOrNull()
        if (cameraInfo == null) {
            Log.e(TAG, "back camera not found")
            return false
        }

        val qualities = runCatching {
            QualitySelector.getSupportedQualities(cameraInfo)
        }.getOrElse {
            Log.e(TAG, "query camera info failed", it)
            return false
        }
        if (!qualities.contains(Quality.FHD)) {
            Log.e(TAG, "1080p(FHD) unsupported, qualities=$qualities")
            return false
        }

        val recorder = Recorder.Builder()
            // 只请求 FHD 且不设回退：设备不支持时直接失败，不静默降级成低分辨率
            .setQualitySelector(QualitySelector.from(Quality.FHD))
            .build()

        val builder = VideoCapture.Builder(recorder)
        // 钉住传感器帧率 30fps，保证录出 1080p30
        Camera2Interop.Extender(builder).setCaptureRequestOption(
            CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
            Range(TARGET_FPS, TARGET_FPS)
        )
        val capture = builder.build()

        return try {
            provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, capture)
            videoCapture = capture
            Log.i(TAG, "camera bound: FHD 1920x1080@$TARGET_FPS (supported=$qualities)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "bind failed", e)
            false
        }
    }

    private suspend fun awaitProvider(): ProcessCameraProvider? =
        suspendCancellableCoroutine { cont ->
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                val provider = runCatching { future.get() }.getOrElse {
                    Log.e(TAG, "camera provider unavailable", it)
                    null
                }
                if (cont.isActive) cont.resume(provider)
            }, ContextCompat.getMainExecutor(context))
        }

    private fun onRecordEvent(event: VideoRecordEvent) {
        when (event) {
            is VideoRecordEvent.Start -> {
                Log.i(TAG, "recording started")
                _state.value = VideoState.Recording(recordingStartedAt, 0L)
            }

            is VideoRecordEvent.Status -> {
                val current = _state.value
                if (current is VideoState.Recording) {
                    _state.value = current.copy(bytes = event.recordingStats.numBytesRecorded)
                }
            }

            is VideoRecordEvent.Finalize -> {
                wakeLock.release()
                recording = null
                val pending = storage.pendingFile
                val hasData = pending != null && pending.exists() && pending.length() > 0

                if (event.hasError()) {
                    Log.e(TAG, "finalize error=${event.error} cause=${event.cause?.message} bytes=${pending?.length() ?: 0}")
                    if (hasData) {
                        // 有数据的文件保留下来（可能不完整），避免长时间录制因中断而丢失
                        val kept = storage.finalize(recordingStartedAt, System.currentTimeMillis())
                        _state.value = VideoState.Saved(
                            kept ?: pending!!,
                            complete = false
                        )
                    } else {
                        storage.discardPending()
                        _state.value = VideoState.Error(errorMessage(event.error))
                    }
                } else {
                    val saved = storage.finalize(recordingStartedAt, System.currentTimeMillis())
                    if (saved != null) {
                        Log.i(TAG, "saved ${saved.absolutePath} ${saved.length()}B")
                        _state.value = VideoState.Saved(saved, complete = true)
                    } else {
                        _state.value = VideoState.Error("保存失败：文件不存在")
                    }
                }
            }
        }
    }

    private fun errorMessage(code: Int): String = when (code) {
        VideoRecordEvent.Finalize.ERROR_INSUFFICIENT_STORAGE -> "存储空间不足"
        VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED -> "已达文件大小上限"
        VideoRecordEvent.Finalize.ERROR_INVALID_OUTPUT_OPTIONS -> "输出路径无效"
        VideoRecordEvent.Finalize.ERROR_ENCODING_FAILED -> "编码失败"
        VideoRecordEvent.Finalize.ERROR_RECORDER_ERROR -> "录像器错误"
        VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA -> "未录到有效数据"
        VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE -> "录制被系统中断"
        VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED -> "已达时长上限"
        VideoRecordEvent.Finalize.ERROR_RECORDING_GARBAGE_COLLECTED -> "录制已回收"
        else -> "录制失败（code=$code）"
    }
}