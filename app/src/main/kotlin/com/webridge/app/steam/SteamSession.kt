package com.webridge.app.steam

import android.util.Log
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.steam.cdn.Client
import `in`.dragonbra.javasteam.steam.cdn.DepotChunk
import `in`.dragonbra.javasteam.steam.cdn.Server
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.DepotKeyCallback
import `in`.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.steam.steamclient.AsyncJobFailedException
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager
import `in`.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackMsg
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.types.ChunkData
import `in`.dragonbra.javasteam.types.DepotManifest
import `in`.dragonbra.javasteam.types.FileData
import com.webridge.app.net.SteamNet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.io.RandomAccessFile
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/**
 * Steam 匿名会话。
 *
 * 工坊 depot 是 431960，应用 id 也是 431960。
 * 未登录（匿名）时拿 depot key 可能被拒；调用方负责回退到提示登录。
 */
class SteamSession(
    private val cacheDir: File,
) {
    private val http: OkHttpClient get() = SteamNet.okHttpClient()

    companion object {
        private const val TAG = "SteamSession"
        const val APP_ID = 431960
        const val DEPOT_ID = 431960
        const val BRANCH = "public"
    }

    class SteamException(message: String, val result: EResult? = null) : Exception(message)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var client: SteamClient? = null
    @Volatile private var pump: Job? = null
    @Volatile private var logonResult: CompletableDeferred<LoggedOnCallback>? = null
    @Volatile private var connected: CompletableDeferred<Boolean>? = null
    @Volatile private var loggedIn = false

    /** 连接已登录且可用；不能拿 keyCache 是否非空来判断登录状态。 */
    val isReady: Boolean get() = client?.isConnected == true && loggedIn

    private val keyCache = ConcurrentHashMap<Int, ByteArray>()

    // ------------------------------------------------------------ 连接 / 登录

    private suspend fun ensureConnected(): SteamClient {
        client?.let { if (it.isConnected) return it }
        disconnect()

        val cfg = SteamConfiguration.create { b ->
            b.withConnectionTimeout(25_000L)
            b.withHttpClient(http)
            b.withProtocolTypes(EnumSet.of(ProtocolTypes.TCP, ProtocolTypes.WEB_SOCKET))
            b.withConnectionFactory(SteamNet.connectionFactory())
        }
        val attempts = 3
        for (attempt in 1..attempts) {
            val c = SteamClient(cfg)
            val cm = CallbackManager(c)
            val conn = CompletableDeferred<Boolean>()
            val logged = CompletableDeferred<LoggedOnCallback>()
            connected = conn
            logonResult = logged

            cm.subscribe(ConnectedCallback::class.java) { conn.complete(true) }
            cm.subscribe(DisconnectedCallback::class.java) { _ ->
                conn.complete(false)
                if (client === c) loggedIn = false
            }
            // 每次 logOn 都换一个新的 deferred；回调必须完成“当前”等待者。
            cm.subscribe(LoggedOnCallback::class.java) { cb -> logonResult?.complete(cb) }

            val attemptPump = scope.launch {
                while (isActive) {
                    runCatching { cm.runWaitCallbacks(1000L) }
                    delay(40)
                }
            }
            pump = attemptPump

            var connectError: Throwable? = null
            try {
                c.connect()
            } catch (t: Throwable) {
                connectError = t
                Log.w(TAG, "Steam connect attempt $attempt threw: ${t.message}")
            }
            val ok = if (connectError == null) {
                withTimeoutOrNull(12_000L) { conn.await() } ?: false
            } else {
                false
            }
            if (ok) {
                client = c
                Log.i(TAG, "Steam connected on attempt $attempt")
                return c
            }
            attemptPump.cancel()
            runCatching { c.disconnect() }
            if (pump === attemptPump) pump = null
            Log.w(TAG, "Steam connect attempt $attempt/$attempts failed")
        }
        connected = null
        logonResult = null
        throw SteamException("连接 Steam 服务器超时")
    }

    suspend fun logOnAnonymous(): String = withContext(Dispatchers.IO) {
        val c = ensureConnected()
        val user = c.getHandler(SteamUser::class.java) ?: throw SteamException("SteamUser 不可用")
        val attempt = CompletableDeferred<LoggedOnCallback>()
        logonResult = attempt
        try {
            user.logOnAnonymous()
            val cb = withTimeoutOrNull(30_000L) { attempt.await() } ?: throw SteamException("登录超时")
            if (cb.result != EResult.OK) {
                throw SteamException("匿名登录失败：${cb.result}", cb.result)
            }
            steamId = cb.clientSteamID?.convertToUInt64() ?: 0L
            loggedIn = true
            "匿名"
        } catch (t: Throwable) {
            disconnect()
            throw t
        }
    }

    suspend fun logOn(username: String, refreshToken: String): String = withContext(Dispatchers.IO) {
        val c = ensureConnected()
        val user = c.getHandler(SteamUser::class.java) ?: throw SteamException("SteamUser 不可用")
        val attempt = CompletableDeferred<LoggedOnCallback>()
        logonResult = attempt
        val details = LogOnDetails().apply {
            this.username = username
            this.accessToken = refreshToken
            this.shouldRememberPassword = true
            this.loginID = ((System.nanoTime() and 0x3FFFFFFF).toInt()).coerceAtLeast(1)
            this.machineName = "WE Bridge"
        }
        try {
            user.logOn(details)
            val cb = withTimeoutOrNull(40_000L) { attempt.await() } ?: throw SteamException("登录超时")
            if (cb.result != EResult.OK) {
                throw SteamException("登录失败：${cb.result}", cb.result)
            }
            steamId = cb.clientSteamID?.convertToUInt64() ?: 0L
            loggedIn = true
            username.ifBlank { "已登录" }
        } catch (t: Throwable) {
            disconnect()
            throw t
        }
    }

    var steamId: Long = 0L
        private set

    fun disconnect() {
        loggedIn = false
        steamId = 0L
        keyCache.clear()
        runCatching { pump?.cancel() }
        pump = null
        runCatching { client?.disconnect() }
        client = null
        connected?.cancel()
        connected = null
        logonResult?.cancel()
        logonResult = null
    }

    fun close() {
        disconnect()
        scope.cancel()
    }

    // ------------------------------------------------------------ depot key

    private suspend fun depotKey(depotId: Int = DEPOT_ID, appId: Int = APP_ID): ByteArray {
        keyCache[depotId]?.let { return it }
        val c = client ?: throw SteamException("未连接")
        val apps = c.getHandler(SteamApps::class.java) ?: throw SteamException("SteamApps 不可用")
        val job = apps.getDepotDecryptionKey(depotId, appId)
        job.timeout = 60_000L
        val cb: DepotKeyCallback = try {
            withContext(Dispatchers.IO) {
                job.toFuture().get(60, TimeUnit.SECONDS)
            }
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is AsyncJobFailedException) {
                throw SteamException("Steam 拒绝了 depot key 请求：请确认当前账号已购买 Wallpaper Engine，并且登录仍然有效")
            }
            throw SteamException("取 depot key 失败：${cause?.message ?: e.message}")
        } catch (e: TimeoutException) {
            throw SteamException("取 depot key 超时，请检查网络后重试")
        }
        if (cb.result != EResult.OK || cb.depotKey.isEmpty()) {
            throw SteamException(depotKeyHint(cb.result), cb.result)
        }
        keyCache[depotId] = cb.depotKey
        return cb.depotKey
    }

    private fun depotKeyHint(r: EResult): String = when (r) {
        EResult.AccessDenied, EResult.InsufficientPrivilege ->
            "需要登录拥有 Wallpaper Engine 的 Steam 账号才能取到 depot key"
        EResult.Fail, EResult.Invalid ->
            "Steam 拒绝了 depot key 请求"
        else -> "取 depot key 失败：$r"
    }

    // ------------------------------------------------------------ CDN

    private suspend fun pickServers(c: SteamClient): List<Server> {
        val content = c.getHandler(SteamContent::class.java) ?: throw SteamException("SteamContent 不可用")
        val list = content.getServersForSteamPipe(null, 20, scope).await()
        val filtered = list.filter { s ->
            !s.useAsProxy &&
                (s.type.isNullOrBlank() || s.type == "SteamCache" || s.type == "CDN") &&
                (s.allowedAppIds.isEmpty() || s.allowedAppIds.contains(APP_ID))
        }
        val https = filtered.filter { it.protocol == Server.ConnectionProtocol.HTTPS }
        val pool = (if (https.isNotEmpty()) https else filtered.filter { it.protocol == Server.ConnectionProtocol.HTTP })
        if (pool.isEmpty()) throw SteamException("没有可用 CDN 节点")
        return pool.sortedBy { it.weightedLoad }
    }

    // ------------------------------------------------------------ 下载主流程

    /**
     * 下载一个工坊作品的 manifest 里的全部文件到 [destDir]。
     *
     * @param manifestId 来自 GetPublishedFileDetails 的 hcontent_file
     */
    suspend fun download(
        manifestId: Long,
        destDir: File,
        concurrency: Int = 4,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
        onLog: (String) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        if (manifestId <= 0L) throw SteamException("这个作品没有 manifest id")
        val c = client ?: throw SteamException("未连接 Steam")
        destDir.mkdirs()

        val key = depotKey()
        onLog("拿到 depot key")

        val servers = pickServers(c)
        onLog("CDN 节点 ${servers.size} 个")

        val content = c.getHandler(SteamContent::class.java) ?: throw SteamException("SteamContent 不可用")
        val requestCode = try {
            content
                .getManifestRequestCode(DEPOT_ID, APP_ID, manifestId, BRANCH, null, scope)
                .await()
        } catch (e: AsyncJobFailedException) {
            throw SteamException("Steam 拒绝了 manifest 授权请求：作品可能已下架，或当前账号没有权限")
        }
        if (requestCode == 0L) throw SteamException("Steam 未授权这个 manifest（作品可能已下架或需要登录）")

        val cdn = Client(c)
        var manifest: DepotManifest? = null
        var lastError: Throwable? = null
        var selectedServer: Server? = null
        var selectedToken: String? = null
        for (s in servers.take(4)) {
            try {
                val token = runCatching {
                    content.getCDNAuthToken(APP_ID, DEPOT_ID, s.host ?: "", scope).await()
                }.getOrNull()?.takeIf { it.result == EResult.OK }?.token?.trimStart('?')?.ifEmpty { null }

                manifest = cdn.downloadManifestFuture(DEPOT_ID, manifestId, requestCode, s, key, null, token)
                    .get(45, TimeUnit.SECONDS)
                if (manifest != null) {
                    selectedServer = s
                    selectedToken = token
                    break
                }
            } catch (t: Throwable) {
                lastError = t
                onLog("节点 ${s.host} 失败，换下一个")
            }
        }
        val m = manifest ?: throw SteamException("manifest 下载失败：${lastError?.message ?: "无可用节点"}")

        if (m.filenamesEncrypted) {
            if (!m.decryptFilenames(key)) throw SteamException("文件名解密失败，depot key 可能不对")
        }

        val files = m.files.filter {
            !it.flags.contains(`in`.dragonbra.javasteam.enums.EDepotFileFlag.Directory) &&
                !it.flags.contains(`in`.dragonbra.javasteam.enums.EDepotFileFlag.Symlink) &&
                it.totalSize > 0
        }
        val total = files.sumOf { it.totalSize }
        onLog("${files.size} 个文件，共 ${total / 1024 / 1024} MB")

        val done = AtomicLong(0)
        val sem = Semaphore(concurrency.coerceIn(1, 8))
        // 重要：下载分块时必须带上 CDN auth token（getCDNAuthToken 的结果）。
        // 之前这里传的是 null，付费 App 的 CDN 可能需要 token，会在下载阶段 403。
        val server = selectedServer ?: servers.first()
        val token = selectedToken
        // 首选节点 + 其它候选节点：单个分块失败时自动换节点重试。
        val candidateServers = listOf(server) + servers.take(6).filter { (it.host ?: "") != (server.host ?: "") }

        files.map { file ->
            scope.launch {
                sem.withPermit {
                    writeFile(cdn, candidateServers, token, file, key, destDir, done, total, onProgress)
                }
            }
        }.forEach { it.join() }

        onProgress(total, total)
        destDir
    }

    private suspend fun writeFile(
        cdn: Client,
        servers: List<Server>,
        token: String?,
        file: FileData,
        key: ByteArray,
        destDir: File,
        done: AtomicLong,
        total: Long,
        onProgress: (Long, Long) -> Unit,
    ) {
        val out = File(destDir, file.fileName)
        if (out.parentFile?.exists() == false) out.parentFile?.mkdirs()
        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(0)
            file.chunks.sortedBy { it.offset }.forEach { chunk: ChunkData ->
                val plain = downloadChunk(cdn, servers, token, chunk, key)
                raf.seek(chunk.offset)
                raf.write(plain)
                val n = done.addAndGet(plain.size.toLong())
                onProgress(n, total)
            }
        }
    }

    private suspend fun downloadChunk(
        cdn: Client,
        servers: List<Server>,
        token: String?,
        chunk: ChunkData,
        key: ByteArray,
    ): ByteArray {
        var last: Throwable? = null
        for (server in servers) {
            repeat(2) { attempt ->
                try {
                    val encrypted = ByteArray(chunk.compressedLength)
                    cdn.downloadDepotChunk(DEPOT_ID, chunk, server, encrypted, null, null, token)
                    val plain = ByteArray(chunk.uncompressedLength)
                    val n = DepotChunk.process(chunk, encrypted, plain, key)
                    return if (n == plain.size) plain else plain.copyOf(n)
                } catch (t: Throwable) {
                    last = t
                    delay(300L * (attempt + 1))
                }
            }
        }
        throw SteamException("分块下载失败：${last?.message}")
    }
}
