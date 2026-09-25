package com.rokid.video.input

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat

typealias BareKeyHandler = (BareKeyEvent) -> Boolean

/**
 * 眼镜输入统一分发：TouchPad KeyEvent + 镜腿/TouchPad 有序广播。
 *
 * - 单指单击 → [dispatchEnterKey] · `KEYCODE_ENTER`（或镜腿单击广播）
 * - 单指双击 → [dispatchBackKey] · `KEYCODE_BACK`
 * - 单指长按 → [dispatchLongKey] · `KEYCODE_PROG_BLUE` 或广播 `ACTION_AI_START`
 *
 * 有序广播须在 `onReceive` 内调用 `abortBroadcast()`，避免触发系统 AI / 设置 / 关机等默认行为。
 */
class BareGlassesInputDispatcher(context: Context) {
    private var handler: BareKeyHandler? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            abortOrderedBroadcast(this)
            actionToEvent(action)?.let { event -> handler?.invoke(event) }
        }
    }

    init {
        val filter = IntentFilter().apply {
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY
            KeyEventAction.entries.forEach { addAction(it.action) }
        }
        ContextCompat.registerReceiver(
            context.applicationContext,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    fun setHandler(h: BareKeyHandler?) {
        handler = h
    }

    /** 仅当当前 handler 仍为 [expected] 时清空，避免页面切换竞态误清下一页的 handler */
    fun clearHandlerIf(expected: BareKeyHandler) {
        if (handler === expected) {
            handler = null
        }
    }

    /** TouchPad 单指单击 · `KEYCODE_ENTER` → [BareKeyEvent.Click] */
    fun dispatchEnterKey() {
        handler?.invoke(BareKeyEvent.Click)
    }

    /** TouchPad 单指双击 · `KEYCODE_BACK` → [BareKeyEvent.DoubleClick] */
    fun dispatchBackKey() {
        handler?.invoke(BareKeyEvent.DoubleClick)
    }

    /** TouchPad 单指长按 · `KEYCODE_PROG_BLUE` → [BareKeyEvent.LongPress] */
    fun dispatchLongKey() {
        handler?.invoke(BareKeyEvent.LongPress)
    }

    fun unregister(context: Context) {
        try {
            context.applicationContext.unregisterReceiver(receiver)
        } catch (_: Exception) {
        }
        handler = null
    }

    companion object {
        private const val TAG = "BareInputDispatcher"

        private fun actionToEvent(action: String): BareKeyEvent? = when (action) {
            KeyEventAction.CLICK.action -> BareKeyEvent.Click
            KeyEventAction.AI_START.action -> BareKeyEvent.LongPress
            else -> null
        }

        fun abortOrderedBroadcast(receiver: BroadcastReceiver): Boolean {
            if (!receiver.isOrderedBroadcast) {
                Log.w(TAG, "abort skipped: not ordered broadcast")
                return false
            }
            return try {
                receiver.abortBroadcast()
                true
            } catch (e: IllegalStateException) {
                Log.w(TAG, "abortBroadcast failed: ${e.message}")
                false
            }
        }
    }
}

val LocalBareGlassesInputDispatcher = staticCompositionLocalOf<BareGlassesInputDispatcher?> { null }

/**
 * 注册当前页面的按键处理器。
 * 在 Compose 中调用，自动管理 handler 生命周期。
 */
@Composable
fun RegisterBareKeyHandler(handler: BareKeyHandler) {
    val dispatcher = LocalBareGlassesInputDispatcher.current ?: return
    val latestHandler by rememberUpdatedState(handler)
    DisposableEffect(dispatcher) {
        val delegate: BareKeyHandler = { event -> latestHandler(event) }
        dispatcher.setHandler(delegate)
        onDispose { dispatcher.clearHandlerIf(delegate) }
    }
}

@Composable
fun rememberBareGlassesInputDispatcher(context: Context): BareGlassesInputDispatcher {
    val appContext = context.applicationContext
    return remember(appContext) { BareGlassesInputDispatcher(appContext) }
}