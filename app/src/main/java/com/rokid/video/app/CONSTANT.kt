package com.rokid.video.app

/**
 * 眼镜硬件常量（与官方 GlassesBareDevSample 一致）。
 * 屏幕 480×640，安全区 y=80~560。
 */
object CONSTANT {
    const val SCREEN_WIDTH_PX = 480
    const val SCREEN_HEIGHT_PX = 640
    const val SAFE_AREA_TOP_PX = 80
    const val SAFE_AREA_BOTTOM_PX = 560

    /** 录像分辨率：1080p（1920×1080，横向），CameraX Quality.FHD */
    const val VIDEO_WIDTH_PX = 1920
    const val VIDEO_HEIGHT_PX = 1080

    /** 目标帧率：固定 30fps */
    const val VIDEO_FPS = 30

    /** 输出根目录名（公共 Pictures 下，便于 adb pull） */
    const val VIDEO_DIR_NAME = "bare_video"
}