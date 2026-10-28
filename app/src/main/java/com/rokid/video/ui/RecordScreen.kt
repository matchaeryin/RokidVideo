package com.rokid.video.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rokid.video.input.BareKeyEvent
import com.rokid.video.input.RegisterBareKeyHandler
import com.rokid.video.power.BatteryMonitor
import com.rokid.video.record.VideoRecorder
import com.rokid.video.record.VideoState
import com.rokid.video.ui.design.BareBatteryIndicator
import com.rokid.video.ui.design.BareKeyGuide
import com.rokid.video.ui.design.BareScreenLayout
import com.rokid.video.ui.design.BareStatusIndicator
import com.rokid.video.ui.design.BareTransientPrompt
import com.rokid.video.ui.theme.NeonGreen
import com.rokid.video.utils.BarePermissions
import com.rokid.video.utils.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 录像主界面。
 *
 * 负责：权限申请、录制状态展示、TouchPad/镜腿手势分发、低电量保护。
 * 录制本身由 [VideoRecorder] 承担，UI 只消费 [VideoRecorder.state]。
 */
@Composable
fun RecordScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val recorder = remember { VideoRecorder(context.applicationContext, lifecycleOwner) }
    val battery = remember { BatteryMonitor(context.applicationContext) }
    DisposableEffect(Unit) {
        battery.start()
        onDispose {
            battery.stop()
            recorder.release()
        }
    }

    val state by recorder.state.collectAsState()
    val batteryLevel by battery.level.collectAsState()
    val isCharging by battery.isCharging.collectAsState()

    var permissionsGranted by remember { mutableStateOf(BarePermissions.hasCameraAndMic(context)) }
    var hasFilesAccess by remember { mutableStateOf(BarePermissions.hasAllFilesAccess()) }
    // 用户点过"开始"，等权限就绪后自动开录
    var startWhenReady by remember { mutableStateOf(false) }
    // 电量过低触发的自动停止
    var lowBatteryStop by remember { mutableStateOf(false) }
    // 退出前等待文件保存完成
    var exitWhenSaved by remember { mutableStateOf(false) }

    // 用户可能在应用外（系统设置）授权，回到前台时重新读取
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionsGranted = BarePermissions.hasCameraAndMic(context)
                hasFilesAccess = BarePermissions.hasAllFilesAccess()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun beginRecording() {
        lowBatteryStop = false
        scope.launch { recorder.start() }
    }

    fun openFilesAccessSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
            )
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permissionsGranted = result.values.all { it }
        if (permissionsGranted && startWhenReady && !hasFilesAccess) {
            openFilesAccessSettings()
        }
    }

    // 权限/文件访问就绪后自动开录（覆盖权限弹窗与系统设置两条返回路径）
    LaunchedEffect(startWhenReady, permissionsGranted, hasFilesAccess) {
        if (startWhenReady && permissionsGranted && hasFilesAccess) {
            startWhenReady = false
            beginRecording()
        }
    }

    // TouchPad / 镜腿按键：单击开始·结束录制，双击退出
    RegisterBareKeyHandler { event ->
        when (event) {
            BareKeyEvent.Click -> when (state) {
                is VideoState.Recording -> {
                    recorder.stop()
                    true
                }
                // 启动/保存过程中忽略单击，避免状态竞争
                is VideoState.Preparing -> true
                else -> when {
                    !permissionsGranted -> {
                        startWhenReady = true
                        permLauncher.launch(
                            arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                        )
                        true
                    }
                    !hasFilesAccess -> {
                        startWhenReady = true
                        openFilesAccessSettings()
                        true
                    }
                    else -> {
                        beginRecording()
                        true
                    }
                }
            }

            BareKeyEvent.DoubleClick -> {
                // 双击退出：录制中先停止，等文件保存完成再退出
                when (state) {
                    is VideoState.Recording, is VideoState.Preparing -> {
                        exitWhenSaved = true
                        recorder.stop()
                    }
                    else -> (context as? Activity)?.finish()
                }
                true
            }

            else -> false
        }
    }

    // 电量 <5%：自动停止并保存，避免电量耗尽导致文件损坏
    LaunchedEffect(batteryLevel, state) {
        if (batteryLevel in 0..4 && state is VideoState.Recording) {
            lowBatteryStop = true
            recorder.stop()
        }
    }

    // 退出流程：启动中双击时，等真正进入录制后再停止；保存/失败后关闭页面
    LaunchedEffect(state, exitWhenSaved) {
        if (!exitWhenSaved) return@LaunchedEffect
        when (state) {
            is VideoState.Recording -> recorder.stop()
            is VideoState.Saved, is VideoState.Error -> (context as? Activity)?.finish()
            else -> Unit
        }
    }

    // 录制时长：每 500ms 刷新
    val recordingStartedAt = (state as? VideoState.Recording)?.startedAtMs
    var elapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(recordingStartedAt) {
        if (recordingStartedAt == null) {
            elapsedSec = 0L
            return@LaunchedEffect
        }
        while (true) {
            elapsedSec = (System.currentTimeMillis() - recordingStartedAt) / 1000
            delay(500)
        }
    }

    val isRecording = state is VideoState.Recording
    val statusText = when (val s = state) {
        is VideoState.Recording -> "录制中 ${formatDuration(elapsedSec)}"
        is VideoState.Preparing -> s.message
        is VideoState.Saved -> if (s.complete) "已保存" else "录制中断"
        is VideoState.Error -> "录制失败"
        VideoState.Idle -> when {
            !permissionsGranted -> "需要权限"
            !hasFilesAccess -> "需要文件权限"
            else -> "等待开始"
        }
    }

    // 居中瞬时提示：仅在状态切换时出现，随后自动淡出
    val promptKey: Any? = when (val s = state) {
        is VideoState.Recording -> "started"
        is VideoState.Saved -> "saved:${s.file.absolutePath}"
        is VideoState.Error -> "error:${s.message}"
        else -> null
    }
    val promptText = when (val s = state) {
        is VideoState.Recording -> "开始录制"
        is VideoState.Saved -> when {
            lowBatteryStop -> "电量过低，已保存"
            s.complete -> "已保存"
            else -> "录制中断"
        }
        is VideoState.Error -> "录制失败"
        else -> ""
    }
    val promptHint = when (val s = state) {
        is VideoState.Saved -> s.file.name
        is VideoState.Error -> s.message
        else -> null
    }

    BareScreenLayout(
        keyGuide = BareKeyGuide(
            click = "开始 / 结束录制",
            doubleClick = "退出",
        ),
        leftHeader = {
            BareBatteryIndicator(level = batteryLevel, charging = isCharging)
        },
        rightHeader = {
            BareStatusIndicator(
                text = statusText,
                dotColor = if (isRecording) Color.Red else NeonGreen,
            )
        },
    ) {
        // 中央视野仅显示瞬时提示，其余时间保持空白视野
        BareTransientPrompt(key = promptKey, text = promptText, hint = promptHint)
    }
}