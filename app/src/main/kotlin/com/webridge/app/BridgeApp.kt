package com.webridge.app

import android.app.Application
import com.webridge.app.data.Paths
import com.webridge.app.data.SettingsStore

class BridgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        Paths.init(this)
        SettingsStore.init(this)
    }

    companion object {
        lateinit var instance: BridgeApp
            private set
    }
}
