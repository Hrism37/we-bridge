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
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 应用内网络加速层（等价于 Steam++/Watt Toolkit 的 hosts 重写 + 反代，但不需要系统权限）。
 *
 * - DoH（alidns / doh.pub）解析 Steam 相关域名，优选 IP 后供 OkHttp 与 JavaSteam TCP 使用；
 * - 支持用户自填本地代理：OkHttp 支持 http/socks5，JavaSteam 裸 TCP 只支持 socks5
 *   （HTTP 代理无法承载裸 TCP，连接层会忽略并回退直连）；
 * - 任何解析/代理失败都回退：DoH -> 系统 DNS，代理解析失败 -> 直连，绝不向调用方抛异常。
 *
 * 线程模型：
 * - configure() 只做内存更新与代理字符串解析，不做任何网络 I/O，可在主线程调用；
 * - okHttpClient() / connectionFactory() 在配置变化后重建缓存实例；
 * - 所有网络 I/O（DoH、TCP 连接）都发生在 OkHttp 线程池或 JavaSteam 连接调用线程里。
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
    private var proxy: Proxy? = null

    @Volatile
    private var cachedClient: OkHttpClient? = null

    @Volatile
    private var cachedFactory: IConnectionFactory? = null

    @Volatile
    private var cachedDohHttp: OkHttpClient? = null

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
        proxy = parseProxy(text)
        cachedClient = null
        cachedFactory = null
        cachedDohHttp = null
        Log.i(TAG, "configure accelerate=$accelerate proxy=${describeProxy(proxy)}")
    }

    /**
     * 返回带 DoH/代理的共享 OkHttpClient；线程安全，配置变化后返回新实例。
     */
    @Synchronized
    fun okHttpClient(): OkHttpClient {
        cachedClient?.let { return it }
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        proxy?.let { builder.proxy(it) }
        if (accelEnabled) {
            builder.dns(SteamDns(doh))
        }
        val client = builder.build()
        cachedClient = client
        return client
    }

    /**
     * 供 SteamConfiguration.withConnectionFactory 使用。
     * 返回的工厂总是非空：无加速且无 SOCKS5 代理时委托默认工厂（等价直连 TCP）。
     */
    @Synchronized
    fun connectionFactory(): IConnectionFactory {
        cachedFactory?.let { return it }
        val factory = SteamConnectionFactory(accelEnabled, proxy)
        cachedFactory = factory
        return factory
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
            proxy?.let { builder.proxy(it) }
            val client = builder.build()
            cachedDohHttp = client
            return client
        }
    }

    /** 仅用于加速域名的 DoH 查询；非 Steam 域名或失败时返回空列表。 */
    internal fun resolveHost(hostname: String): List<InetAddress> {
        if (!isSteamHost(hostname)) return emptyList()
        return try {
            doh.resolve(hostname)
        } catch (t: Throwable) {
            Log.w(TAG, "doh resolve failed for $hostname: ${t.message}")
            emptyList()
        }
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
            val ips = try {
                resolver.resolve(hostname)
            } catch (t: Throwable) {
                emptyList()
            }
            if (ips.isNotEmpty()) return ips
            return Dns.SYSTEM.lookup(hostname)
        }
    }

    // ---- JavaSteam 连接工厂 ----

    private class SteamConnectionFactory(
        private val accelerate: Boolean,
        private val px: Proxy?,
    ) : IConnectionFactory {

        override fun createConnection(
            configuration: SteamConfiguration,
            protocolTypes: EnumSet<ProtocolTypes>,
        ): Connection? {
            val socks = if (px != null && px.type() == Proxy.Type.SOCKS) px else null
            if (!protocolTypes.contains(ProtocolTypes.TCP) ||
                protocolTypes.contains(ProtocolTypes.WEB_SOCKET) ||
                (!accelerate && socks == null)
            ) {
                return IConnectionFactory.DEFAULT.createConnection(configuration, protocolTypes)
            }
            val tcp = ProxyTcpConnection(accelerate, socks)
            return EnvelopeEncryptedConnection(tcp, configuration.universe)
        }
    }

    // ---- 代理解析 ----

    /**
     * 解析 `http://host:port`、`socks5://host:port`、`host:port`（按 http）等格式。
     * 解析失败返回 null（忽略代理并回退直连），绝不抛异常。
     */
    private fun parseProxy(raw: String): Proxy? {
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
                "socks", "socks4", "socks4a", "socks5", "socks5h" -> Proxy.Type.SOCKS
                "http", "https" -> Proxy.Type.HTTP
                else -> {
                    Log.w(TAG, "proxy ignored (unsupported scheme $scheme)")
                    return null
                }
            }
            Proxy(type, InetSocketAddress.createUnresolved(host, port))
        } catch (t: Throwable) {
            Log.w(TAG, "proxy ignored (parse error): ${t.message}")
            null
        }
    }

    private fun describeProxy(px: Proxy?): String =
        if (px == null) "direct" else "${px.type()} ${px.address()}"
}
