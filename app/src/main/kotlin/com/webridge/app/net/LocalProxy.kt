package com.webridge.app.net

import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 用户填写的上游代理（HTTP 或 SOCKS5，支持用户名密码）。
 */
internal data class UpstreamProxy(
    val type: Type,
    val host: String,
    val port: Int,
    val username: String?,
    val password: String?,
) {
    enum class Type { SOCKS5, HTTP }
}

/**
 * 应用内的本地反代（按 Watt Toolkit / Steam++ 的本地反代模型移植，免 root 实现）。
 *
 * 原版 Steam++ 的做法是改系统 hosts 把加速域名指向 127.0.0.1，再在本机 80/443 上起反代、
 * 按域名表把请求转发到 DoH 优选出来的源站 IP。Android 免 root 改不了 hosts，这里改成：
 *
 * 1. 在本机回环地址起一个 SOCKS5 监听（127.0.0.1:随机端口）；
 * 2. 应用自己的 OkHttp 和 JavaSteam 的连接工厂都把 127.0.0.1:端口 当代理，
 *    等价于「hosts 指向本地反代」，但只影响本 App 的流量；
 * 3. 收到目标域名后先看用户有没有填上游代理：有就直接交给上游（HTTP 走 CONNECT 隧道，
 *    SOCKS5 走域名转发，由上游解析），没有则 Steam 域名走 DoH（再退固定 UDP DNS /
 *    系统 DNS）拿到候选 IP 列表逐个尝试直连（总预算 10s，对齐原版 ConnectCallback 的
 *    10s 超时），非 Steam 域名透传走系统解析；
 * 4. 连接建立后纯字节透传：TLS 端到端，不需要 MITM 证书，也就绕开了 Android 装根证书的麻烦；
 * 5. 任何失败都回退：宿主层还有原来的 DoH + 直连路径兜底。
 *
 * 与原版的对应关系（详见 /tmp/watt 源码阅读结论）：
 * - 域名表：原版由远端下发 MatchDomainNames，这里内置 Steam 域名后缀表；
 * - DoH：原版 RFC 8484 wire POST（doh.pub / alidns / google），这里同样实现 wire POST 并保留 JSON；
 * - 上游解析：原版 hosts 模式下固定 UDP 119.29.29.29 / 182.254.116.116，这里作为 DoH 失败后的兜底；
 * - 上游 IP 逐个尝试 + 10s 超时：这里是 dialSequential；
 * - 未映射域名纯字节透传：这里是直接转发，不解析/不改写内容。
 */
internal class LocalProxyServer(
    private val accelerate: () -> Boolean,
    private val upstream: () -> UpstreamProxy?,
    private val resolveSteamHost: (String) -> List<InetAddress>,
) {

    private val active = ConcurrentHashMap.newKeySet<Socket>()
    private val pool: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "LocalProxy-Worker").apply { isDaemon = true }
    }

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    var port: Int = 0
        private set

    @Synchronized
    fun start(): Int {
        serverSocket?.let { if (!it.isClosed && port > 0) return port }
        val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = ss
        port = ss.localPort
        val t = Thread({ acceptLoop(ss) }, "LocalProxy-Accept").apply {
            isDaemon = true
        }
        t.start()
        Log.i(TAG, "local reverse proxy listening on 127.0.0.1:$port")
        return port
    }

    @Synchronized
    fun close() {
        val ss = serverSocket
        serverSocket = null
        port = 0
        runCatching { ss?.close() }
        active.forEach { runCatching { it.close() } }
        active.clear()
        runCatching { pool.shutdownNow() }
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            val client = try {
                ss.accept()
            } catch (e: SocketException) {
                if (!ss.isClosed) Log.d(TAG, "accept failed: ${e.message}")
                break
            } catch (t: Throwable) {
                Log.d(TAG, "accept failed: ${t.message}")
                continue
            }
            try {
                pool.execute { handle(client) }
            } catch (t: Throwable) {
                runCatching { client.close() }
            }
        }
    }

    private fun handle(client: Socket) {
        active += client
        var remote: Socket? = null
        try {
            client.tcpNoDelay = true
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = client.getInputStream()
            val output = client.getOutputStream()

            // SOCKS5 握手：版本 + 方法列表
            val ver = input.read()
            if (ver != 5) {
                Log.w(TAG, "non-SOCKS5 client from ${client.remoteSocketAddress}, ignored")
                return
            }
            val nMethods = input.read()
            if (nMethods < 0) return
            val methods = ByteArray(nMethods)
            readFully(input, methods)
            output.write(byteArrayOf(5, 0)) // NO AUTHENTICATION REQUIRED
            output.flush()

            // SOCKS5 请求：CONNECT host:port
            val rVer = input.read()
            if (rVer != 5) return
            val cmd = input.read()
            input.read() // RSV
            val atyp = input.read()
            val host: String = when (atyp) {
                1 -> {
                    val b = ByteArray(4); readFully(input, b)
                    InetAddress.getByAddress(b).hostAddress ?: return
                }
                3 -> {
                    val len = input.read(); if (len <= 0) return
                    val b = ByteArray(len); readFully(input, b)
                    String(b, Charsets.US_ASCII)
                }
                4 -> {
                    val b = ByteArray(16); readFully(input, b)
                    InetAddress.getByAddress(b).hostAddress ?: return
                }
                else -> {
                    fail(output, 8)
                    return
                }
            }
            val hi = input.read(); val lo = input.read()
            if (hi < 0 || lo < 0) return
            val port = ((hi and 0xFF) shl 8) or (lo and 0xFF)
            if (host.isBlank() || port !in 1..65535) {
                fail(output, 8)
                return
            }
            if (cmd != 1) {
                // 只支持 CONNECT；BIND / UDP ASSOCIATE 不支持
                fail(output, 7)
                return
            }
            val up = try {
                dial(host, port)
            } catch (t: Throwable) {
                Log.w(TAG, "dial $host:$port failed: ${t.message}")
                fail(output, 5)
                return
            }
            remote = up
            active += up
            client.soTimeout = 0
            up.soTimeout = 0
            output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 0))
            output.flush()
            relay(client, up)
        } catch (t: Throwable) {
            Log.d(TAG, "socks session ended: ${t.message}")
        } finally {
            runCatching { client.close() }
            remote?.let { runCatching { it.close() } }
            active -= client
            remote?.let { active -= it }
        }
    }

    private fun relay(client: Socket, remote: Socket) {
        val closer: () -> Unit = {
            runCatching { client.close() }
            runCatching { remote.close() }
            active -= client
            active -= remote
        }
        val forward = Thread({
            try {
                pump(client, remote)
            } catch (_: Throwable) {
            } finally {
                closer()
            }
        }, "LocalProxy-Up").apply {
            isDaemon = true
            start()
        }
        try {
            pump(remote, client)
        } catch (_: Throwable) {
        } finally {
            closer()
        }
    }

    private fun pump(src: Socket, dst: Socket) {
        val buf = ByteArray(16 * 1024)
        val input = src.getInputStream()
        val output = dst.getOutputStream()
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n > 0) {
                output.write(buf, 0, n)
                output.flush()
            }
        }
    }

    /**
     * 建立到目标 host:port 的上游连接。
     */
    private fun dial(host: String, port: Int): Socket {
        val px = upstream()
        if (px != null) return dialUpstreamProxy(px, host, port)

        val steam = accelerate() && SteamNet.isSteamHost(host)
        if (steam && !isIpLiteral(host)) {
            val doh = try {
                resolveSteamHost(host)
            } catch (t: Throwable) {
                Log.w(TAG, "resolve $host failed: ${t.message}")
                emptyList()
            }
            if (doh.isNotEmpty()) {
                try {
                    return dialSequential(host, port, doh)
                } catch (t: Throwable) {
                    Log.w(TAG, "doh candidates for $host failed: ${t.message}")
                }
            }
            val system = try {
                InetAddress.getAllByName(host).toList()
            } catch (t: Throwable) {
                emptyList()
            }
            if (system.isNotEmpty()) return dialSequential(host, port, system)
        }
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            return s
        } catch (t: Throwable) {
            runCatching { s.close() }
            throw t
        }
    }

    private fun dialSequential(host: String, port: Int, ips: List<InetAddress>): Socket {
        val candidates = ips.distinctBy { it.hostAddress }
        val deadline = System.currentTimeMillis() + DIRECT_BUDGET_MS
        var last: Throwable? = null
        for ((idx, ip) in candidates.withIndex()) {
            val left = candidates.size - idx
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            val per = if (left == 1) remaining else minOf(remaining, maxOf(2500L, remaining / left))
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(ip, port), per.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt())
                return s
            } catch (t: Throwable) {
                last = t
                runCatching { s.close() }
            }
        }
        throw IOException("all candidate IPs for $host failed: merged=${candidates.joinToString(",") { it.hostAddress }} last=${last?.message}", last)
    }

    private fun dialUpstreamProxy(px: UpstreamProxy, host: String, port: Int): Socket {
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(px.host, px.port), PROXY_CONNECT_TIMEOUT_MS)
            s.soTimeout = PROXY_HANDSHAKE_TIMEOUT_MS
            when (px.type) {
                UpstreamProxy.Type.SOCKS5 -> socksUpstreamHandshake(s, px, host, port)
                UpstreamProxy.Type.HTTP -> httpConnectUpstream(s, px, host, port)
            }
            s.soTimeout = 0
            return s
        } catch (t: Throwable) {
            runCatching { s.close() }
            throw IOException("upstream ${px.type} ${px.host}:${px.port} -> $host:$port failed: ${t.message}", t)
        }
    }

    private fun socksUpstreamHandshake(s: Socket, px: UpstreamProxy, host: String, port: Int) {
        val out = s.getOutputStream()
        val inp = s.getInputStream()
        val hasAuth = px.username != null
        if (hasAuth) {
            out.write(byteArrayOf(5, 2, 0, 2))
        } else {
            out.write(byteArrayOf(5, 1, 0))
        }
        out.flush()
        val sel = ByteArray(2)
        readFully(inp, sel)
        if (sel[0].toInt() and 0xFF != 5) throw IOException("upstream socks bad version: ${sel[0]}")
        when (sel[1].toInt() and 0xFF) {
            0 -> Unit
            2 -> {
                val user = (px.username ?: "").toByteArray(Charsets.UTF_8)
                val pass = (px.password ?: "").toByteArray(Charsets.UTF_8)
                if (user.size > 255 || pass.size > 255) throw IOException("socks credentials too long")
                val auth = ByteArrayOutputStream()
                auth.write(1)
                auth.write(user.size)
                auth.write(user)
                auth.write(pass.size)
                auth.write(pass)
                out.write(auth.toByteArray())
                out.flush()
                val ar = ByteArray(2)
                readFully(inp, ar)
                if ((ar[1].toInt() and 0xFF) != 0) throw IOException("upstream socks auth failed")
            }
            else -> throw IOException("upstream socks no acceptable auth method: ${sel[1]}")
        }
        val req = ByteArrayOutputStream()
        req.write(5)
        req.write(1)
        req.write(0)
        val ipBytes: ByteArray? = if (isIpLiteral(host)) {
            val addr = try { InetAddress.getByName(host) } catch (t: Throwable) { null }
            addr?.address
        } else null
        if (ipBytes != null && ipBytes.size == 4) {
            req.write(1); req.write(ipBytes)
        } else if (ipBytes != null && ipBytes.size == 16) {
            req.write(4); req.write(ipBytes)
        } else {
            val h = host.toByteArray(Charsets.US_ASCII)
            if (h.size > 255) throw IOException("host too long")
            req.write(3)
            req.write(h.size)
            req.write(h)
        }
        req.write((port ushr 8) and 0xFF)
        req.write(port and 0xFF)
        out.write(req.toByteArray())
        out.flush()
        val rep = ByteArray(4)
        readFully(inp, rep)
        if ((rep[0].toInt() and 0xFF) != 5) throw IOException("upstream socks bad reply")
        if ((rep[1].toInt() and 0xFF) != 0) throw IOException("upstream socks connect failed: rep=${rep[1]}")
        when (rep[3].toInt() and 0xFF) {
            1 -> readFully(inp, ByteArray(4))
            4 -> readFully(inp, ByteArray(16))
            3 -> {
                val l = inp.read()
                if (l > 0) readFully(inp, ByteArray(l))
            }
            else -> throw IOException("upstream socks bad atyp")
        }
        readFully(inp, ByteArray(2))
    }

    private fun httpConnectUpstream(s: Socket, px: UpstreamProxy, host: String, port: Int) {
        val out = s.getOutputStream()
        val inp = s.getInputStream()
        val sb = StringBuilder()
        sb.append("CONNECT ").append(host).append(':').append(port).append(" HTTP/1.1\r\n")
        sb.append("Host: ").append(host).append(':').append(port).append("\r\n")
        sb.append("Proxy-Connection: keep-alive\r\n")
        if (px.username != null) {
            val raw = "${px.username}:${px.password ?: ""}".toByteArray(Charsets.UTF_8)
            val token = Base64.encodeToString(raw, Base64.NO_WRAP)
            sb.append("Proxy-Authorization: Basic ").append(token).append("\r\n")
        }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
        out.flush()
        val header = ByteArrayOutputStream()
        var b3 = 0; var b2 = 0; var b1 = 0; var b0 = 0
        while (true) {
            val b = inp.read()
            if (b < 0) throw IOException("upstream http proxy closed before CONNECT response")
            header.write(b)
            if (header.size() > 16 * 1024) throw IOException("upstream http proxy CONNECT header too long")
            b3 = b2; b2 = b1; b1 = b0; b0 = b
            if (b3 == '\r'.code && b2 == '\n'.code && b1 == '\r'.code && b0 == '\n'.code) break
        }
        val text = header.toString("ISO-8859-1")
        val statusLine = text.lineSequence().firstOrNull().orEmpty()
        val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
            ?: throw IOException("upstream http proxy bad status: $statusLine")
        if (code !in 200..299) throw IOException("upstream http proxy CONNECT rejected: $statusLine")
    }

    private fun fail(out: OutputStream, rep: Int) {
        runCatching {
            out.write(byteArrayOf(5, rep.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
            out.flush()
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) throw IOException("unexpected EOF")
            off += n
        }
    }

    companion object {
        private const val TAG = "LocalProxy"
        private const val HANDSHAKE_TIMEOUT_MS = 15_000
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val PROXY_CONNECT_TIMEOUT_MS = 6_000
        private const val PROXY_HANDSHAKE_TIMEOUT_MS = 6_000
        private const val DIRECT_BUDGET_MS = 10_000L
    }
}
