package com.webridge.app.work

import android.os.SystemClock
import com.webridge.app.ui.Stage
import com.webridge.app.ui.Wallpaper

/**
 * 所有任务都结束之后，如果连续 1 分钟既不在前台也不在画中画小窗，
 * 结束自身进程（对应设置里的「后台强制保活」开关）。
 */
object ExitGuard {

    private const val IDLE_EXIT_MS = 60_000L

    @Volatile
    private var enabled = true

    @Volatile
    private var allDone = false

    @Volatile
    private var awaySince = 0L

    fun setEnabled(value: Boolean) {
        enabled = value
        if (!value) awaySince = 0L
    }

    fun onState(wallpapers: List<Wallpaper>, busy: Boolean) {
        val active = busy || wallpapers.any {
            it.stage == Stage.QUEUED || it.stage == Stage.DOWNLOADING || it.stage == Stage.PACKAGING
        }
        allDone = wallpapers.isNotEmpty() && !active
        if (!allDone) awaySince = 0L
    }

    /** 每秒调用一次。 */
    fun tick(inForegroundOrPip: Boolean) {
        if (!enabled || !allDone || inForegroundOrPip) {
            awaySince = 0L
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (awaySince == 0L) {
            awaySince = now
            return
        }
        if (now - awaySince >= IDLE_EXIT_MS) {
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
}
