package com.rokid.video.power

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 眼镜电量监听：基于系统粘性广播 ACTION_BATTERY_CHANGED，无需主动轮询。
 *
 * 暴露 [StateFlow] 给 UI 与录制调度器：
 * - UI：顶部状态栏显示百分比 + 颜色等级
 * - 调度器：电量 <5% 自动停止录制并归档（避免电量耗尽导致文件损坏）
 *
 * 阈值：>20% 正常（绿） | 10~19% 低（黄） | 5~9% 极低（橙） | <5% 自动停止（红）
 */
class BatteryMonitor(private val context: Context) {

    /** 0~100 百分比；未收到广播前为 -1 */
    private val _level = MutableStateFlow(-1)
    val level: StateFlow<Int> = _level

    /** 是否正在充电 */
    private val _isCharging = MutableStateFlow(false)
    val isCharging: StateFlow<Boolean> = _isCharging

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_BATTERY_CHANGED) return
            _level.value = intent.batteryPercent()
            val status = intent.batteryStatus()
            _isCharging.value = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }
    }

    @Volatile private var registered = false

    fun start() {
        if (registered) return
        // 系统粘性广播：注册后立即收到最近一次状态
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        registered = true
    }

    fun stop() {
        if (!registered) return
        runCatching { context.unregisterReceiver(receiver) }
        registered = false
    }

    private fun Intent.batteryPercent(): Int {
        val level = getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) (level * 100 / scale) else -1
    }

    private fun Intent.batteryStatus(): Int =
        getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
}