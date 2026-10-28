package com.rokid.video.utils

/** 秒数 → mm:ss / h:mm:ss */
fun formatDuration(sec: Long): String {
    val hours = sec / 3600
    val minutes = (sec % 3600) / 60
    val seconds = sec % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}