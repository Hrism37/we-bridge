package com.webridge.app.ui

import java.io.File

/** 壁纸类型。视频、网页可 App 内播放；场景暂不支持 App 内渲染。 */
enum class Kind { VIDEO, WEB, SCENE, OTHER }

/** 一条本地作品的当前状态。 */
enum class Stage { IDLE, QUEUED, DOWNLOADING, PACKAGING, READY, FAILED }

data class Wallpaper(
    val id: Long,
    val title: String,
    val author: String,
    val kind: Kind,
    val stage: Stage,
    val progress: Float = 0f,      // 0..1
    val bytesDone: Long = 0L,
    val bytesTotal: Long = 0L,
    val speed: Long = 0L,          // 字节/秒
    val etaSeconds: Int = -1,
    val cover: String? = null,     // 网络 URL 或本地文件绝对路径
    val dir: File? = null,         // 原始文件目录
    val mpkg: File? = null,        // 打包结果
    val imported: Boolean = false, // 是否已交给 WE
    val error: String? = null,
) {
    val fraction: Float get() = if (bytesTotal > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else progress
}

/** WE 客户端连接状态。 */
enum class WeState { UNKNOWN, INSTALLED, MISSING }

/** Shizuku 授权状态。 */
enum class ShizukuState { UNAVAILABLE, NEED_PERMISSION, READY }

/** Steam 登录状态。匿名也能下，登录更稳。 */
sealed interface SteamState {
    data object Offline : SteamState
    data object Connecting : SteamState
    data object Anonymous : SteamState
    data class LoggedIn(val name: String) : SteamState
    data class Failed(val reason: String) : SteamState
}

/** Steam 扫码登录流程状态。 */
sealed interface QrLoginState {
    data object Idle : QrLoginState
    data object Starting : QrLoginState
    data class Waiting(val url: String) : QrLoginState
    data class Failed(val reason: String) : QrLoginState
}

/** 页面容器读取的完整状态。 */
data class AppState(
    val wallpapers: List<Wallpaper> = emptyList(),
    val steam: SteamState = SteamState.Offline,
    val qr: QrLoginState = QrLoginState.Idle,
    val storageReady: Boolean = true,
    val we: WeState = WeState.UNKNOWN,
    val busy: Boolean = false,
    val toast: String? = null,
    val settings: Settings = Settings(),
    val cacheBytes: Long = 0L,
    val shizuku: ShizukuState = ShizukuState.UNAVAILABLE,
)

data class Settings(
    val steamUser: String = "",
    val concurrency: Int = 4,
    val autoImport: Boolean = false,
    val keepSource: Boolean = true,
    val accelerate: Boolean = true,
    val proxyUrl: String = "",
    val keepAlive: Boolean = true,
)

/** 页面通过它发指令，实现在 AppViewModel 里。 */
interface Actions {
    fun addByLink(raw: String)
    fun download(id: Long)
    fun cancel(id: Long)
    fun repackage(id: Long)
    fun importToWe(id: Long)
    fun play(id: Long)
    fun delete(id: Long)
    fun export(id: Long)
    fun login(user: String, token: String)
    fun startQrLogin()
    fun cancelQrLogin()
    fun logout()
    fun saveSettings(s: Settings)
    fun clearCache()
    fun clearToast()
    fun refresh()
    fun requestShizukuPermission()
    fun openStorageSettings()
    fun refreshStorage()
}
