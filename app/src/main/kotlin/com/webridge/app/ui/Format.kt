package com.webridge.app.ui

import java.util.Locale

/** 1.2 GB / 240 MB */
fun bytes(n: Long): String {
    if (n <= 0) return "0 MB"
    val kb = n / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1 -> String.format(Locale.US, "%.0f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb)
    }
}

/** 3.4 MB/s */
fun speed(bytesPerSecond: Long): String = when {
    bytesPerSecond <= 0 -> "—"
    else -> bytes(bytesPerSecond) + "/s"
}

/** 剩 1 分 20 秒 */
fun eta(seconds: Int): String = when {
    seconds < 0 -> ""
    seconds < 60 -> "剩 ${seconds}s"
    seconds < 3600 -> "剩 ${seconds / 60} 分 ${seconds % 60} 秒"
    else -> "剩 ${seconds / 3600} 时 ${seconds % 3600 / 60} 分"
}

fun kindLabel(kind: Kind): String = when (kind) {
    Kind.VIDEO -> "视频"
    Kind.SCENE -> "场景"
    Kind.OTHER -> "未知"
}

fun stageLabel(w: Wallpaper): String = when (w.stage) {
    Stage.IDLE -> "未开始"
    Stage.QUEUED -> "排队中"
    Stage.DOWNLOADING -> if (w.bytesTotal > 0) "${bytes(w.bytesDone)} / ${bytes(w.bytesTotal)}" else "下载中"
    Stage.PACKAGING -> "打包中"
    Stage.READY -> if (w.imported) "已导入" else "就绪"
    Stage.FAILED -> w.error ?: "失败"
}
