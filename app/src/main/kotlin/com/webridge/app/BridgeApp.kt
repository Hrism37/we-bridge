package com.webridge.app

import android.app.Application
import com.webridge.app.data.Paths
import com.webridge.app.data.SettingsStore
import com.webridge.app.work.ActivityVisibility
import com.webridge.app.work.ExitGuard
import com.webridge.app.work.ShizukuKeeper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class BridgeApp : Application() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watchdog: Job? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        Paths.init(this)
        SettingsStore.init(this)

        registerActivityLifecycleCallbacks(ActivityVisibility)
        ShizukuKeeper.init(this)
        ShizukuKeeper.apply(SettingsStore.load().keepAlive)
        ExitGuard.setEnabled(SettingsStore.load().keepAlive)
        startWatchdog()
    }

    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            while (isActive) {
                delay(1000L)
                ExitGuard.tick(ActivityVisibility.isForegroundOrPip())
            }
        }
    }

    companion object {
        lateinit var instance: BridgeApp
            private set
    }
}
