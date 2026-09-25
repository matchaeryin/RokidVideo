package com.rokid.video

import android.app.Application

/**
 * 应用入口。Rokid Glasses 裸机开发不依赖任何 SDK，无需初始化。
 * CameraX 的 ProcessCameraProvider 在 Activity 内异步绑定到 LifecycleOwner。
 */
class VideoApp : Application()