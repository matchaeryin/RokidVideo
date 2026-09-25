package com.rokid.video.input

/** 系统按键 / TouchPad 有序广播 Action（与官方 KeyEventAction 一致）。 */
enum class KeyEventAction(val action: String) {
    /** 镜腿功能键 · 单击 */
    CLICK("com.android.action.ACTION_SPRITE_BUTTON_CLICK"),
    /** 镜腿功能键 · 双击 */
    DOUBLE_CLICK("com.android.action.ACTION_SPRITE_BUTTON_DOUBLE_CLICK"),
    /** TouchPad 单指长按 · `ACTION_AI_START` → [BareKeyEvent.LongPress]；须 abort 以免启动 AI */
    AI_START("com.android.action.ACTION_AI_START"),
    /** 镜腿功能键 · 长按（系统关机流程）；仅 abort */
    LONG_PRESS("com.android.action.ACTION_SPRITE_BUTTON_LONG_PRESS"),
    /** TouchPad 双指 · 单击 */
    TWO_FINGER_SINGLE("com.android.action.ACTION_TWO_FINGER_SINGLE_TAP"),
    /** TouchPad 双指 · 双击 */
    TWO_FINGER_DOUBLE("com.android.action.ACTION_TWO_FINGER_DOUBLE_TAP"),
    /** TouchPad 双指 · 前滑 */
    SWIPE_FORWARD("com.android.action.ACTION_TWO_FINGER_SWIPE_FORWARD"),
    /** TouchPad 双指 · 后滑 */
    SWIPE_BACK("com.android.action.ACTION_TWO_FINGER_SWIPE_BACK"),
    /** TouchPad 双指 · 长按（设置）；仅 abort */
    SETTINGS_KEY("com.android.action.ACTION_SETTINGS_KEY"),
}