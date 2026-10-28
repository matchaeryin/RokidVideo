package com.rokid.video

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.rokid.video.input.BareGlassesInputDispatcher
import com.rokid.video.input.LocalBareGlassesInputDispatcher
import com.rokid.video.ui.RecordScreen
import com.rokid.video.ui.design.GlassesDisplayFrame
import com.rokid.video.ui.theme.VideoTheme

/**
 * 应用唯一 Activity。
 *
 * 只负责窗口设置与硬件按键分发；业务 UI 在 [RecordScreen]。
 */
class MainActivity : ComponentActivity() {

    private lateinit var keyDispatcher: BareGlassesInputDispatcher

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupFullscreen()
        dimScreenForGlasses()
        keyDispatcher = BareGlassesInputDispatcher(applicationContext)
        setContent {
            VideoTheme {
                CompositionLocalProvider(LocalBareGlassesInputDispatcher provides keyDispatcher) {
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
                keyDispatcher.dispatchBackKey()
                return true
            }
            KeyEvent.KEYCODE_PROG_BLUE -> {
                keyDispatcher.dispatchLongKey()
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
            keyDispatcher.dispatchEnterKey()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        keyDispatcher.unregister(applicationContext)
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