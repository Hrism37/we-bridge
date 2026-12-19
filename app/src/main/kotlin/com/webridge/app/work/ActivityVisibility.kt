package com.webridge.app.work

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.Collections
import java.util.WeakHashMap

/**
 * 跟踪当前进程里的 Activity 是否在前台或处于画中画小窗。
 * 用于「所有任务完成后 1 分钟不在前台/小窗就退出」。
 */
object ActivityVisibility : Application.ActivityLifecycleCallbacks {

    private val resumed = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
    private val created = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())

    fun isForegroundOrPip(): Boolean = synchronized(this) {
        resumed.isNotEmpty() || created.any { it.isInPictureInPictureMode }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        synchronized(this) { created.add(activity) }
    }

    override fun onActivityStarted(activity: Activity) {}

    override fun onActivityResumed(activity: Activity) {
        synchronized(this) { resumed.add(activity) }
    }

    override fun onActivityPaused(activity: Activity) {
        synchronized(this) { resumed.remove(activity) }
    }

    override fun onActivityStopped(activity: Activity) {
        synchronized(this) { resumed.remove(activity) }
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityDestroyed(activity: Activity) {
        synchronized(this) {
            resumed.remove(activity)
            created.remove(activity)
        }
    }
}
