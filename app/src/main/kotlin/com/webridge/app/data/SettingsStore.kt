package com.webridge.app.data

import android.content.Context
import android.content.SharedPreferences
import com.webridge.app.ui.Settings

/** 设置项存在 SharedPreferences。token 单独放一个文件，导出时不会被带走。 */
object SettingsStore {

    private const val PREF = "settings"
    private const val PREF_SECRET = "secret"

    private lateinit var prefs: SharedPreferences
    private lateinit var secret: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        secret = context.getSharedPreferences(PREF_SECRET, Context.MODE_PRIVATE)
    }

    fun load(): Settings = Settings(
        steamUser = prefs.getString("steam_user", "").orEmpty(),
        concurrency = prefs.getInt("concurrency", 4),
        autoImport = prefs.getBoolean("auto_import", false),
        keepSource = prefs.getBoolean("keep_source", true),
        accelerate = prefs.getBoolean("accelerate", true),
        proxyUrl = prefs.getString("proxy_url", "").orEmpty(),
        keepAlive = prefs.getBoolean("keep_alive", true),
    )

    fun save(s: Settings) {
        prefs.edit()
            .putString("steam_user", s.steamUser)
            .putInt("concurrency", s.concurrency.coerceIn(1, 8))
            .putBoolean("auto_import", s.autoImport)
            .putBoolean("keep_source", s.keepSource)
            .putBoolean("accelerate", s.accelerate)
            .putString("proxy_url", s.proxyUrl.trim())
            .putBoolean("keep_alive", s.keepAlive)
            .apply()
    }

    var refreshToken: String
        get() = secret.getString("refresh_token", "").orEmpty()
        set(v) {
            secret.edit().apply {
                if (v.isBlank()) remove("refresh_token") else putString("refresh_token", v)
            }.apply()
        }
}
