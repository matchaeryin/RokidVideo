package com.rokid.video

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rokid.video.input.BareGlassesInputDispatcher
import com.rokid.video.input.BareKeyEvent
import com.rokid.video.input.LocalBareGlassesInputDispatcher
import com.rokid.video.input.RegisterBareKeyHandler
import com.rokid.video.input.rememberBareGlassesInputDispatcher
import com.rokid.video.power.BatteryMonitor
import com.rokid.video.record.VideoRecorder
import com.rokid.video.record.VideoState
import com.rokid.video.ui.design.BareBatteryIndicator
import com.rokid.video.ui.design.BareKeyGuide
import com.rokid.video.ui.design.BareScreenLayout
import com.rokid.video.ui.design.BareStatusIndicator
import com.rokid.video.ui.design.BareTransientPrompt
import com.rokid.video.ui.design.GlassesDisplayFrame
import com.rokid.video.ui.theme.NeonGreen
import com.rokid.video.ui.theme.VideoTheme
import com.rokid.video.utils.BarePermissions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var keyDispatcher: BareGlassesInputDispatcher? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupFullscreen()
        dimScreenForGlasses()
        setContent {
            val context = LocalContext.current
            val dispatcher = rememberBareGlassesInputDispatcher(context)
            remember { keyDispatcher = dispatcher }
            VideoTheme {
                CompositionLocalProvider(LocalBareGlassesInputDispatcher provides dispatcher) {
                    GlassesDisplayFrame {
                        RecordScreen()
                    }
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            // 拦截 KEYCODE_ENTER，在 onKeyUp 中分发单击（避免长按时重复触发）
            KeyEvent.KEYCODE_ENTER -> return true
            KeyEvent.KEYCODE_BACK -> {
                keyDispatcher?.dispatchBackKey()
                return true
            }
            KeyEvent.KEYCODE_PROG_BLUE -> {
                keyDispatcher?.dispatchLongKey()
                return true
            }
            KeyEvent.KEYCODE_SETTINGS -> {
                // 拦截系统设置键
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        // TouchPad 单指单击：KEYCODE_ENTER 抬起且非重复事件
        if (keyCode == KeyEvent.KEYCODE_ENTER && event != null && event.repeatCount == 0) {
            keyDispatcher?.dispatchEnterKey()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        keyDispatcher?.unregister(applicationContext)
        keyDispatcher = null
        super.onDestroy()
    }

    private fun setupFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** 眼镜 OLED 屏省电：亮度降至 30%。佩戴者通常室内/夜间使用，30% 足够。 */
    private fun dimScreenForGlasses() {
        window.attributes = window.attributes.apply {
            screenBrightness = 0.30f
        }
    }
}

@Composable
private fun RecordScreen() {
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

    fun beginRecording() {
        lowBatteryStop = false
        scope.launch { recorder.start() }
    }

    fun openFilesAccessSettings() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        )
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permissionsGranted = result.values.all { it }
        if (permissionsGranted && startWhenReady) {
            startWhenReady = false
            if (hasFilesAccess) beginRecording() else openFilesAccessSettings()
        }
    }

    val filesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        hasFilesAccess = BarePermissions.hasAllFilesAccess()
        if (hasFilesAccess && startWhenReady) {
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
                if (state is VideoState.Recording || state is VideoState.Preparing) {
                    exitWhenSaved = true
                    recorder.stop()
                } else {
                    (context as? Activity)?.finish()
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

    // 保存完成（或失败）后退出
    LaunchedEffect(state, exitWhenSaved) {
        if (exitWhenSaved && (state is VideoState.Saved || state is VideoState.Error)) {
            (context as? Activity)?.finish()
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

/** 秒数 → mm:ss / h:mm:ss */
private fun formatDuration(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}