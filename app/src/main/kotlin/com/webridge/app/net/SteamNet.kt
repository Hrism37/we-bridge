package com.webridge.app.net

import android.util.Log
import `in`.dragonbra.javasteam.networking.steam3.Connection
import `in`.dragonbra.javasteam.networking.steam3.EnvelopeEncryptedConnection
import `in`.dragonbra.javasteam.networking.steam3.IConnectionFactory
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URLDecoder
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 应用内网络加速层（移植 Watt Toolkit / Steam++ 的「本地反代」模型，不需要系统权限）。
 *
 * 原版改 hosts 把加速域名指到 127.0.0.1 再起本机反代；Android 免 root 改不了 hosts，这里等价实现为：
 * - 在本机回环起 SOCKS5 反代（[LocalProxyServer]），只接管本 App 的流量；
 * - OkHttp 与 JavaSteam 的连接都走 127.0.0.1:端口：本 App 的「hosts 指向本地」；
 * - 本地反代按域名表把 Steam 域名交给 DoH（wire POST + UDP 兜底 + 系统 DNS）拿到候选 IP 后逐个直连，
 *   非 Steam 域名或不映射时纯字节透传到系统解析；
 * - 用户填了上游代理时，本地反代把连接交给上游：HTTP 走 CONNECT 隧道（裸 TCP 也能过 HTTP 代理了），
 *   SOCKS5 走域名转发，由上游解析，避免本地 DNS 污染；
 * - 任何失败都有兜底：本地反代起不来时退回旧的 DoH + 直连/代理路径。
 *
 * 线程模型：
 * - configure() 只做内存更新与代理字符串解析，不做网络 I/O（本地监听用 start() 惰性起）；
 * - okHttpClient() / connectionFactory() 在配置变化后重建缓存实例；
 * - 网络 I/O 在 OkHttp 线程池、JavaSteam 连接线程或本地反代线程里。
 */
object SteamNet {

    private const val TAG = "SteamNet"

    /** 需要走 DoH 的 Steam 相关域名后缀（匹配 suffix 本身及其子域）。 */
    private val STEAM_DOMAIN_SUFFIXES = arrayOf(
        "steampowered.com",
        "steamcommunity.com",
        "steamstatic.com",
        "steamcontent.com",
        "steamcdn.com",
        "steamserver.net",
        "steamgames.com",
        "steamusercontent.com",
        "steam-chat.com",
        "steamdeck.com",
        "akamaihd.net",
        "akamaized.net",
        "edgekey.net",
        "fastly.net",
    )

    @Volatile
    private var accelEnabled: Boolean = true

    @Volatile
    private var proxyText: String = ""

    @Volatile
    private var upstream: UpstreamProxy? = null

    @Volatile
    private var cachedClient: OkHttpClient? = null

    @Volatile
    private var cachedFactory: IConnectionFactory? = null

    @Volatile
    private var cachedDohHttp: OkHttpClient? = null

    @Volatile
    private var localProxy: LocalProxyServer? = null

    private val doh = DohResolver { dohHttp() }

    /**
     * 配置变化入口。主线程可调，立即返回，不做网络 I/O。
     * 幂等：配置未变化时不重建缓存。
     */
    @Synchronized
    fun configure(accelerate: Boolean, proxyUrl: String) {
        val text = proxyUrl.trim()
        if (accelEnabled == accelerate && proxyText == text) return
        accelEnabled = accelerate
        proxyText = text
        upstream = parseProxy(text)
        cachedClient = null
        cachedFactory = null
        cachedDohHttp = null
        Log.i(TAG, "configure accelerate=$accelerate proxy=${describeProxy(upstream)}")
    }

    /**
     * 返回带本地反代/DoH/代理的共享 OkHttpClient；线程安全，配置变化后返回新实例。
     */
    @Synchronized
    fun okHttpClient(): OkHttpClient {
        cachedClient?.let { return it }
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        val local = ensureLocalProxy()
        if (local != null) {
            builder.proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", local.port)))
        } else {
            upstream?.let { builder.proxy(toJavaProxy(it)) }
            if (accelEnabled) {
                builder.dns(SteamDns(doh))
            }
        }
        val client = builder.build()
        cachedClient = client
        return client
    }

    /**
     * 供 SteamConfiguration.withConnectionFactory 使用。
     * 返回的工厂总是非空：无加速且无代理时委托默认工厂（等价直连 TCP）。
     */
    @Synchronized
    fun connectionFactory(): IConnectionFactory {
        cachedFactory?.let { return it }
        val local = ensureLocalProxy()
        val factory = if (local != null) {
            LocalSocksConnectionFactory(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", local.port)))
        } else {
            SteamConnectionFactory(accelEnabled, upstream)
        }
        cachedFactory = factory
        return factory
    }

    /** 本地反代端口；未启动时为 0（仅用于界面显示/日志）。 */
    @Synchronized
    fun localProxyPort(): Int = localProxy?.port ?: 0

    /** 惰性启动本地反代；不满足条件或启动失败返回 null（调用方回退旧路径）。 */
    @Synchronized
    private fun ensureLocalProxy(): LocalProxyServer? {
        if (!accelEnabled && upstream == null) return null
        localProxy?.let { if (it.port > 0) return it }
        val server = LocalProxyServer(
            accelerate = { accelEnabled },
            upstream = { upstream },
            resolveSteamHost = { host -> resolveHost(host) },
        )
        return try {
            server.start()
            localProxy = server
            server
        } catch (t: Throwable) {
            Log.w(TAG, "local proxy start failed: ${t.message}")
            null
        }
    }

    // ---- DoH 内部客户端 ----

    private fun dohHttp(): OkHttpClient {
        cachedDohHttp?.let { return it }
        synchronized(this) {
            cachedDohHttp?.let { return it }
            val builder = OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .callTimeout(4, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
            // DoH 主机本身用系统默认 Dns（不安装 SteamDns），避免递归
            upstream?.let { builder.proxy(toJavaProxy(it)) }
            val client = builder.build()
            cachedDohHttp = client
            return client
        }
    }

    /**
     * 解析 Steam 域名：DoH（wire + JSON）→ 固定 UDP DNS（119.29.29.29 等）→ 空。
     * 不在这里回退系统 DNS，由调用方（本地反代 / OkHttp SteamDns）决定。
     */
    internal fun resolveHost(hostname: String): List<InetAddress> {
        if (!isSteamHost(hostname)) return emptyList()
        try {
            val ips = doh.resolve(hostname)
            if (ips.isNotEmpty()) return ips
        } catch (t: Throwable) {
            Log.w(TAG, "doh resolve failed for $hostname: ${t.message}")
        }
        try {
            val udp = doh.resolveUdp(hostname)
            if (udp.isNotEmpty()) return udp
        } catch (t: Throwable) {
            Log.w(TAG, "udp resolve failed for $hostname: ${t.message}")
        }
        return emptyList()
    }

    internal fun isSteamHost(hostname: String): Boolean {
        val h = hostname.trim().lowercase(Locale.US).trimEnd('.')
        if (h.isEmpty() || isIpLiteral(h)) return false
        for (suffix in STEAM_DOMAIN_SUFFIXES) {
            if (h == suffix || h.endsWith(".$suffix")) return true
        }
        return false
    }

    private class SteamDns(private val resolver: DohResolver) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!SteamNet.isSteamHost(hostname)) return Dns.SYSTEM.lookup(hostname)
            val ips = SteamNet.resolveHost(hostname)
            if (ips.isNotEmpty()) return ips
            return Dns.SYSTEM.lookup(hostname)
        }
    }

    // ---- JavaSteam 连接工厂 ----

    /** 本地反代可用时：JavaSteam 裸 TCP 统一走 127.0.0.1 SOCKS5（等价 hosts 指向本地反代）。 */
    private class LocalSocksConnectionFactory(private val socks: Proxy) : IConnectionFactory {
        override fun createConnection(
            configuration: SteamConfiguration,
            protocolTypes: EnumSet<ProtocolTypes>,
        ): Connection? {
            if (protocolTypes.contains(ProtocolTypes.WEB_SOCKET)) {
                // Steam 的 CM 目录现在只返回 websockets 节点；必须走这里，默认工厂会用 Ktor 绕过本 App 的代理/DoH。
                return SteamWebSocketConnection(SteamNet.okHttpClient(), 10_000)
            }
            if (!protocolTypes.contains(ProtocolTypes.TCP)) {
                return IConnectionFactory.DEFAULT.createConnection(configuration, protocolTypes)
            }
            val tcp = ProxyTcpConnection(false, socks)
            return EnvelopeEncryptedConnection(tcp, configuration.universe)
        }
    }

    /** 旧路径：无本地反代（启动失败）时用 DoH + 直连 / 仅 SOCKS5 代理。 */
    private class SteamConnectionFactory(
        private val accelerate: Boolean,
        private val px: UpstreamProxy?,
    ) : IConnectionFactory {

        override fun createConnection(
            configuration: SteamConfiguration,
            protocolTypes: EnumSet<ProtocolTypes>,
        ): Connection? {
            if (protocolTypes.contains(ProtocolTypes.WEB_SOCKET)) {
                return SteamWebSocketConnection(SteamNet.okHttpClient(), 10_000)
            }
            val socks = if (px != null && px.type == UpstreamProxy.Type.SOCKS5) {
                Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(px.host, px.port))
            } else null
            if (!protocolTypes.contains(ProtocolTypes.TCP) || (!accelerate && socks == null)) {
                return IConnectionFactory.DEFAULT.createConnection(configuration, protocolTypes)
            }
            val tcp = ProxyTcpConnection(accelerate, socks)
            return EnvelopeEncryptedConnection(tcp, configuration.universe)
        }
    }

    // ---- 代理解析 ----

    /**
     * 解析 `http://[user:pass@]host:port`、`socks5://[user:pass@]host:port`、`host:port`（按 http）等格式。
     * 解析失败返回 null（忽略代理并回退直连），绝不抛异常。
     */
    private fun parseProxy(raw: String): UpstreamProxy? {
        if (raw.isBlank()) return null
        val text = raw.trim()
        val withScheme = if (text.contains("://")) text else "http://$text"
        return try {
            val uri = URI(withScheme)
            val scheme = (uri.scheme ?: "http").lowercase(Locale.US)
            val rawHost = uri.host ?: return null
            val host = rawHost.removeSurrounding("[", "]")
            val port = uri.port
            if (host.isBlank() || port !in 1..65535) {
                Log.w(TAG, "proxy ignored (missing host/port): $text")
                return null
            }
            val type = when (scheme) {
                "socks", "socks4", "socks4a", "socks5", "socks5h" -> UpstreamProxy.Type.SOCKS5
                "http", "https" -> UpstreamProxy.Type.HTTP
                else -> {
                    Log.w(TAG, "proxy ignored (unsupported scheme $scheme)")
                    return null
                }
            }
            val userInfo = uri.rawUserInfo
            val parts = if (userInfo != null) userInfo.split(":", limit = 2) else emptyList()
            val username = parts.getOrNull(0)?.takeIf { it.isNotEmpty() }?.let { decode(it) }
            val password = parts.getOrNull(1)?.let { decode(it) }
            UpstreamProxy(type, host, port, username, password)
        } catch (t: Throwable) {
            Log.w(TAG, "proxy ignored (parse error): ${t.message}")
            null
        }
    }

    private fun decode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (t: Throwable) {
        s
    }

    private fun toJavaProxy(px: UpstreamProxy): Proxy {
        val type = if (px.type == UpstreamProxy.Type.SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP
        return Proxy(type, InetSocketAddress.createUnresolved(px.host, px.port))
    }

    private fun describeProxy(px: UpstreamProxy?): String =
        if (px == null) "direct" else "${px.type} ${px.host}:${px.port}${if (px.username != null) " (auth)" else ""}"
}
