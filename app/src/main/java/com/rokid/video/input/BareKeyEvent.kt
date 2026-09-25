package com.rokid.video.input

/**
 * Sample 统一 UI 语义（与官方 GlassesBareDevSample 一致）。
 *
 * - [Click]：`KEYCODE_ENTER`（TouchPad 单指单击）与 `ACTION_SPRITE_BUTTON_CLICK`（镜腿单击）等价
 * - [DoubleClick]：`KEYCODE_BACK`（TouchPad 单指双击）
 * - [LongPress]：TouchPad 单指长按 · `KEYCODE_PROG_BLUE` 或 `ACTION_AI_START`
 */
enum class BareKeyEvent {
    Click,
    DoubleClick,
    LongPress,
}