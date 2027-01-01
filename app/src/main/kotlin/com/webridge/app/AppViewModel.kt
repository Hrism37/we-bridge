package com.webridge.app

import android.app.Application
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings as AndroidSettings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.webridge.app.data.ImportBridge
import com.webridge.app.data.Mpkg
import com.webridge.app.data.Packager
import com.webridge.app.data.Paths
import com.webridge.app.data.SettingsStore
import com.webridge.app.data.WorkshopApi
import com.webridge.app.net.SteamNet
import com.webridge.app.steam.SteamQr
import com.webridge.app.steam.SteamSession
import com.webridge.app.ui.Actions
import com.webridge.app.ui.AppState
import com.webridge.app.ui.Kind
import com.webridge.app.ui.QrLoginState
import com.webridge.app.ui.Settings
import com.webridge.app.ui.ShizukuState
import com.webridge.app.ui.Stage
import com.webridge.app.ui.SteamState
import com.webridge.app.ui.Wallpaper
import com.webridge.app.ui.WeState
import com.webridge.app.work.ExitGuard
import com.webridge.app.work.KeepAliveService
import com.webridge.app.work.ShizukuKeeper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class AppViewModel(app: Application) : AndroidViewModel(app), Actions {

    private val _state = MutableStateFlow(AppState(settings = SettingsStore.load()))
    val state: StateFlow<AppState> = _state.asStateFlow()

    private val steam: SteamSession by lazy { SteamSession(File(app.cacheDir, "steam")) }
    private val jobs = HashMap<Long, Job>()
    private var qrJob: Job? = null
    private val jobsLock = Mutex()
    private val connectLock = Mutex()
    private val shizukuListener: (ShizukuState) -> Unit = { s ->
        _state.update { it.copy(shizuku = s) }
    }

    init {
        val initialSettings = _state.value.settings
        SteamNet.configure(initialSettings.accelerate, initialSettings.proxyUrl)
        ExitGuard.setEnabled(initialSettings.keepAlive)
        ShizukuKeeper.init(app)
        ShizukuKeeper.addListener(shizukuListener)
        _state.update {
            it.copy(
                we = if (ImportBridge.isInstalled(app)) WeState.INSTALLED else WeState.MISSING,
                cacheBytes = Paths.cacheBytes(),
                storageReady = storageAllowed(),
            )
        }
        viewModelScope.launch {
            state.collect { s -> ExitGuard.onState(s.wallpapers, s.busy) }
        }
        // 打开就先把 Steam 连上，用户点下载时不至于干等。
        viewModelScope.launch {
            runCatching { ensureSteam() }
        }
    }

    override fun onCleared() {
        ShizukuKeeper.removeListener(shizukuListener)
        steam.close()
        super.onCleared()
    }

    // ------------------------------------------------------------ 链接

    override fun addByLink(raw: String) {
        val id = WorkshopApi.parseId(raw)
        if (id == null) {
            toast("链接里没有作品 id")
            return
        }
        if (_state.value.wallpapers.any { it.id == id }) {
            toast("已经加过了")
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            try {
                val item = withContext(Dispatchers.IO) { WorkshopApi.details(listOf(id)) }.firstOrNull()
                if (item == null || !item.isAccessible) {
                    toast("这个作品取不到信息，可能已下架")
                    return@launch
                }
                val wp = Wallpaper(
                    id = item.id,
                    title = item.title,
                    author = if (item.creator > 0) item.creator.toString() else "未知",
                    kind = Kind.OTHER,
                    stage = Stage.QUEUED,
                    cover = item.previewUrl.ifBlank { null },
                    bytesTotal = item.fileSize,
                )
                _state.update { it.copy(wallpapers = it.wallpapers + wp, busy = false) }
            } catch (t: Throwable) {
                _state.update { it.copy(busy = false) }
                toast("取作品信息失败：${t.message ?: "网络问题"}")
            }
        }
    }

    // ------------------------------------------------------------ 下载

    override fun download(id: Long) = startJob(id)

    private fun startJob(id: Long) {
        viewModelScope.launch {
            jobsLock.withLock {
                if (jobs[id]?.isActive == true) return@launch
                jobs[id] = launch { runJob(id) }
            }
        }
    }

    private suspend fun runJob(id: Long) {
        val app = getApplication<Application>()
        val wp = _state.value.wallpapers.firstOrNull { it.id == id } ?: return
        if (wp.stage == Stage.DOWNLOADING) return

        patch(id) { it.copy(stage = Stage.DOWNLOADING, error = null, imported = false) }
        KeepAliveService.start(app)

        val started = System.currentTimeMillis()
        var lastBytes = 0L
        var lastTime = started

        try {
            ensureSteam()

            val manifestId = withContext(Dispatchers.IO) { WorkshopApi.details(listOf(id)) }
                .firstOrNull()?.hcontent
                ?: 0L

            val dir = Paths.sourceDir(id)
            if (dir.exists()) dir.deleteRecursively()
            dir.mkdirs()

            steam.download(
                manifestId = manifestId,
                destDir = dir,
                concurrency = _state.value.settings.concurrency,
                onProgress = { done, total ->
                    val now = System.currentTimeMillis()
                    val dt = now - lastTime
                    val speed = if (dt >= 400) {
                        val s = ((done - lastBytes) * 1000L / dt).coerceAtLeast(0L)
                        lastBytes = done
                        lastTime = now
                        s
                    } else {
                        _state.value.wallpapers.firstOrNull { it.id == id }?.speed ?: 0L
                    }
                    val eta = if (speed > 0 && total > done) ((total - done) / speed).toInt() else -1
                    patch(id) {
                        it.copy(
                            stage = Stage.DOWNLOADING,
                            bytesDone = done,
                            bytesTotal = if (total > 0) total else it.bytesTotal,
                            speed = speed,
                            etaSeconds = eta,
                        )
                    }
                },
                onLog = { KeepAliveService.update(app, it) },
            )

            // ---- 下载完直接就绪：不打包、不依赖官方安卓 WE 客户端。
            // 视频壁纸可直接全屏播放原始 mp4/webm；场景壁纸先保留原文件，渲染随后再做。
            val kind = withContext(Dispatchers.IO) { Packager.detectKind(dir) }
            if (kind == Kind.OTHER) throw Packager.UnsupportedException("这个类型的壁纸暂时不支持")
            if (kind == Kind.VIDEO && Packager.videoOf(dir) == null) {
                throw Packager.UnsupportedException("没找到视频文件")
            }

            patch(id) {
                it.copy(
                    stage = Stage.READY,
                    kind = kind,
                    dir = dir,
                    mpkg = null,
                    progress = 1f,
                    speed = 0L,
                    etaSeconds = -1,
                )
            }
        } catch (c: CancellationException) {
            patch(id) { it.copy(stage = Stage.IDLE, speed = 0L) }
        } catch (t: Throwable) {
            patch(id) {
                it.copy(
                    stage = Stage.FAILED,
                    speed = 0L,
                    etaSeconds = -1,
                    error = t.message ?: t::class.simpleName ?: "未知错误",
                )
            }
        } finally {
            KeepAliveService.stop(app)
            _state.update { it.copy(cacheBytes = Paths.cacheBytes()) }
        }
    }

    override fun cancel(id: Long) {
        viewModelScope.launch {
            jobsLock.withLock {
                jobs.remove(id)?.cancel()
            }
        }
    }

    // ------------------------------------------------------------ 打包 / 导入 / 删除

    override fun repackage(id: Long) {
        val wp = _state.value.wallpapers.firstOrNull { it.id == id } ?: return
        val dir = wp.dir ?: Paths.sourceDir(id).takeIf { it.isDirectory } ?: run {
            toast("源文件已经不在了")
            return
        }
        viewModelScope.launch {
            patch(id) { it.copy(stage = Stage.PACKAGING, error = null) }
            try {
                val kind = withContext(Dispatchers.IO) { Packager.detectKind(dir) }
                if (kind == Kind.OTHER) throw Packager.UnsupportedException("不认识这个格式")
                val result = withContext(Dispatchers.IO) { Packager.build(id, dir, kind) }
                patch(id) { it.copy(stage = Stage.READY, kind = kind, mpkg = result.file, dir = dir) }
            } catch (t: Throwable) {
                patch(id) { it.copy(stage = Stage.FAILED, error = t.message ?: "打包失败") }
            }
        }
    }

    override fun importToWe(id: Long) {
        val wp = _state.value.wallpapers.firstOrNull { it.id == id } ?: return
        val file = wp.mpkg ?: Paths.mpkgFile(id).takeIf { it.isFile }
        if (file == null) {
            toast("还没有打包文件")
            return
        }
        if (_state.value.we == WeState.MISSING) {
            toast("没装 Wallpaper Engine")
            return
        }
        val result = ImportBridge.launch(getApplication(), file)
        if (result.isSuccess) {
            patch(id) { it.copy(imported = true) }
            toast("已交给 Wallpaper Engine")
        } else {
            toast("打开 Wallpaper Engine 失败")
        }
    }

    override fun play(id: Long) {
        val wp = _state.value.wallpapers.firstOrNull { it.id == id } ?: return
        val dir = wp.dir ?: Paths.sourceDir(id).takeIf { it.isDirectory }
        if (wp.kind == Kind.WEB) {
            val html = dir?.let { File(it, "index.html") }
            if (html == null || !html.isFile) {
                toast("网页壁纸的 index.html 不在了")
                return
            }
            val intent = Intent(getApplication(), PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_DIR, dir.absolutePath)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { getApplication<Application>().startActivity(intent) }
                .onFailure { toast("打开网页壁纸失败：${it.message ?: "未知"}") }
            return
        }
        if (wp.kind != Kind.VIDEO) {
            toast("场景壁纸暂不支持在 App 内渲染，先导出文件")
            return
        }
        val video = dir?.let { Packager.videoOf(it) }
        if (video == null) {
            toast("视频文件已经不在了")
            return
        }
        val intent = Intent(getApplication(), PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_PATH, video.absolutePath)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { getApplication<Application>().startActivity(intent) }
            .onFailure { toast("打开播放器失败：${it.message ?: "未知"}") }
    }

    override fun delete(id: Long) {
        cancel(id)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                Paths.sourceDir(id).deleteRecursively()
                Paths.exportDir(id).deleteRecursively()
                Paths.workDir(id).deleteRecursively()
                Paths.mpkgFile(id).delete()
            }
            _state.update { s -> s.copy(wallpapers = s.wallpapers.filterNot { it.id == id }, cacheBytes = Paths.cacheBytes()) }
        }
    }

    override fun export(id: Long) {
        val wp = _state.value.wallpapers.firstOrNull { it.id == id } ?: return
        val dir = wp.dir ?: Paths.sourceDir(id).takeIf { it.isDirectory } ?: run {
            toast("源文件已经不在了")
            return
        }
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val dest = Paths.exportDir(id)
                withContext(Dispatchers.IO) {
                    dest.deleteRecursively()
                    dir.copyRecursively(dest, overwrite = true)
                    val media = dest.walkTopDown()
                        .filter { it.isFile && it.extension.lowercase() in setOf("mp4", "webm", "mkv", "mov", "avi", "gif") }
                        .map { it.absolutePath }
                        .toList()
                    if (media.isNotEmpty()) {
                        MediaScannerConnection.scanFile(app, media.toTypedArray(), null, null)
                    }
                }
                toast("已导出到 ${dest.absolutePath}，视频可在相册/下载中查看")
            } catch (t: Throwable) {
                toast("导出失败：${t.message ?: "未知"}")
            }
        }
    }

    // ------------------------------------------------------------ Steam

    private suspend fun ensureSteam() {
        if (steam.isReady) return
        connectLock.withLock {
            if (steam.isReady) return
            _state.update { it.copy(steam = SteamState.Connecting) }
            val token = SettingsStore.refreshToken
            try {
                if (token.isNotBlank() && _state.value.settings.steamUser.isNotBlank()) {
                    val name = steam.logOn(_state.value.settings.steamUser, token)
                    _state.update { it.copy(steam = SteamState.LoggedIn(name)) }
                } else {
                    steam.logOnAnonymous()
                    _state.update { it.copy(steam = SteamState.Anonymous) }
                }
            } catch (t: Throwable) {
                _state.update { s -> s.copy(steam = SteamState.Failed(t.message ?: "连接失败")) }
                throw t
            }
        }
    }

    override fun login(user: String, token: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, steam = SteamState.Connecting) }
            try {
                // 与启动时的自动连接/自动登录串行，避免匿名回调覆盖刚登录的会话。
                val name = connectLock.withLock {
                    steam.disconnect()
                    steam.logOn(user.trim(), token.trim())
                }
                SettingsStore.refreshToken = token.trim()
                saveSettings(_state.value.settings.copy(steamUser = user.trim()))
                _state.update { it.copy(steam = SteamState.LoggedIn(name), busy = false) }
                toast("已登录 $name")
            } catch (t: Throwable) {
                _state.update { it.copy(busy = false, steam = SteamState.Failed(t.message ?: "登录失败")) }
            }
        }
    }

    override fun startQrLogin() {
        qrJob?.cancel()
        qrJob = viewModelScope.launch {
            _state.update { it.copy(qr = QrLoginState.Starting) }
            try {
                val session = withContext(Dispatchers.IO) { SteamQr.begin() }
                _state.update { it.copy(qr = QrLoginState.Waiting(session.challengeUrl)) }
                val deadline = System.currentTimeMillis() + 300_000L
                while (System.currentTimeMillis() < deadline) {
                    delay(session.intervalSeconds * 1000L)
                    val result = withContext(Dispatchers.IO) { SteamQr.poll(session) }
                    if (result != null) {
                        _state.update { it.copy(qr = QrLoginState.Idle) }
                        login(result.accountName, result.refreshToken)
                        return@launch
                    }
                }
                _state.update { it.copy(qr = QrLoginState.Failed("二维码已过期，请重新生成")) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update { it.copy(qr = QrLoginState.Failed(t.message ?: "扫码登录启动失败")) }
            }
        }
    }

    override fun cancelQrLogin() {
        qrJob?.cancel()
        qrJob = null
        _state.update { it.copy(qr = QrLoginState.Idle) }
    }

    override fun logout() {
        qrJob?.cancel()
        qrJob = null
        viewModelScope.launch {
            _state.update { it.copy(qr = QrLoginState.Idle) }
            connectLock.withLock { steam.disconnect() }
            SettingsStore.refreshToken = ""
            saveSettings(_state.value.settings.copy(steamUser = ""))
            _state.update { it.copy(steam = SteamState.Offline) }
            runCatching { ensureSteam() }
        }
    }

    // ------------------------------------------------------------ 文件访问权限

    private fun storageAllowed(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || runCatching {
            Environment.isExternalStorageManager()
        }.getOrDefault(false)

    override fun openStorageSettings() {
        val app = getApplication<Application>()
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${app.packageName}"))
        } else {
            Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }.onFailure {
            toast("打开设置失败，请手动在系统设置里允许「所有文件访问」")
        }
    }

    override fun refreshStorage() {
        val ready = storageAllowed()
        if (ready) runCatching { Paths.init(getApplication()) }
        _state.update { it.copy(storageReady = ready, cacheBytes = Paths.cacheBytes()) }
    }

    // ------------------------------------------------------------ 杂项

    override fun saveSettings(s: Settings) {
        val old = _state.value.settings
        SettingsStore.save(s)
        _state.update { it.copy(settings = s) }
        ExitGuard.setEnabled(s.keepAlive)
        if (old.accelerate != s.accelerate || old.proxyUrl.trim() != s.proxyUrl.trim()) {
            SteamNet.configure(s.accelerate, s.proxyUrl)
            viewModelScope.launch {
                connectLock.withLock { steam.disconnect() }
                runCatching { ensureSteam() }
            }
        }
        if (old.keepAlive != s.keepAlive) {
            ShizukuKeeper.apply(s.keepAlive)
        }
    }

    override fun requestShizukuPermission() {
        when (ShizukuKeeper.state()) {
            ShizukuState.UNAVAILABLE -> toast("未检测到 Shizuku，请先安装并启动 Shizuku")
            ShizukuState.NEED_PERMISSION -> ShizukuKeeper.requestPermission()
            ShizukuState.READY -> {
                ShizukuKeeper.apply(_state.value.settings.keepAlive)
                toast("Shizuku 已授权")
            }
        }
    }

    override fun clearCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { Paths.clearCache() }
            _state.update { it.copy(cacheBytes = Paths.cacheBytes()) }
            toast("缓存已清空")
        }
    }

    override fun clearToast() = _state.update { it.copy(toast = null) }

    override fun refresh() {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    we = if (ImportBridge.isInstalled(getApplication())) WeState.INSTALLED else WeState.MISSING,
                    cacheBytes = Paths.cacheBytes(),
                )
            }
        }
    }

    private fun toast(message: String) = _state.update { it.copy(toast = message) }

    private fun patch(id: Long, block: (Wallpaper) -> Wallpaper) = _state.update { s ->
        s.copy(wallpapers = s.wallpapers.map { if (it.id == id) block(it) else it })
    }
}
