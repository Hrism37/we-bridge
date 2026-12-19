package com.webridge.app.net

import android.util.Log
import `in`.dragonbra.javasteam.networking.steam3.Connection
import `in`.dragonbra.javasteam.networking.steam3.NetMsgEventArgs
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.util.NetHelpers
import `in`.dragonbra.javasteam.util.stream.BinaryReader
import `in`.dragonbra.javasteam.util.stream.BinaryWriter
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket

private const val TAG = "SteamNet"
private const val MAGIC = 825250902
private const val MAX_PACKET_SIZE = 16 * 1024 * 1024

/**
 * 复刻 JavaSteam 自带 TcpConnection 的行为（帧格式、100ms 轮询、netLock 同步、回调顺序），
 * 额外增加：
 *  - 连接目标是域名时用 DoH 优选 IP 依次尝试（加速）；
 *  - 可选的 SOCKS5 代理（通过 Socket(Proxy) 建立连接）。
 *
 * 注意：Socket(Proxy) 只支持 SOCKS；HTTP 代理无法承载裸 TCP，工厂层已过滤。
 */
internal class ProxyTcpConnection(
    private val accelerate: Boolean,
    private val socksProxy: Proxy?,
) : Connection() {

    private val netLock = Any()
    private var socket: Socket? = null
    private var netWriter: BinaryWriter? = null
    private var netReader: BinaryReader? = null
    @Volatile private var currentEndPoint: InetSocketAddress? = null
    @Volatile private var netThread: Thread? = null
    @Volatile private var cancelRequested = false
    @Volatile private var userRequested = false

    override fun connect(hostAddress: InetSocketAddress, timeout: Int) {
        synchronized(netLock) {
            currentEndPoint = hostAddress
            cancelRequested = false
            userRequested = false
            netWriter = null
            netReader = null
            socket = null
            netThread = null

            val host = hostAddress.hostString
            val port = hostAddress.port
            val totalBudget = timeout.coerceAtLeast(1500).toLong()
            val targets = connectTargets(host, port, hostAddress)
            Log.i(
                TAG,
                "tcp connect $host:$port via=${if (socksProxy != null) "socks" else "direct"} " +
                    "targets=${targets.joinToString(",") { it.hostString }}",
            )

            val deadline = System.currentTimeMillis() + totalBudget
            var lastError: Throwable? = null
            var connected: Socket? = null
            for (target in targets) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) break
                val perTry = if (targets.size == 1) {
                    remaining
                } else {
                    minOf(remaining, maxOf(1200L, totalBudget / targets.size))
                }
                val s = if (socksProxy != null) Socket(socksProxy) else Socket()
                try {
                    s.tcpNoDelay = true
                    s.connect(target, perTry.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt())
                    connected = s
                    break
                } catch (t: Throwable) {
                    lastError = t
                    runCatching { s.close() }
                }
            }

            val s = connected
            if (s == null) {
                Log.w(TAG, "tcp connect $host:$port failed: ${lastError?.message}")
                release(false)
                return
            }
            socket = s
            try {
                netReader = BinaryReader(s.getInputStream())
                netWriter = BinaryWriter(s.getOutputStream())
                currentEndPoint = InetSocketAddress(s.inetAddress, s.port)
                val t = Thread({ netLoop() }, "TcpConnection Thread")
                t.isDaemon = true
                netThread = t
                t.start()
                onConnected()
            } catch (t: Throwable) {
                Log.w(TAG, "tcp stream setup failed: ${t.message}")
                release(false)
            }
        }
    }

    /**
     * 决定本次连接的目标地址列表：
     * - 加速且是域名：DoH 优选 IP（按返回顺序逐个尝试）；
     * - 否则若有 SOCKS5 代理且是域名：用未解析地址交给代理解析，避免本地 DNS 污染；
     * - 否则用原 endpoint（其自身的解析结果或域名，由 Socket 走系统 DNS）。
     */
    private fun connectTargets(
        host: String,
        port: Int,
        original: InetSocketAddress,
    ): List<InetSocketAddress> {
        if (accelerate && !isIpLiteral(host)) {
            val ips = try {
                SteamNet.resolveHost(host)
            } catch (t: Throwable) {
                emptyList()
            }
            if (ips.isNotEmpty()) {
                return ips.map { InetSocketAddress(it, port) }
            }
            Log.w(TAG, "doh gave no IP for $host, fallback to system DNS")
        }
        if (socksProxy != null && !isIpLiteral(host)) {
            return listOf(InetSocketAddress.createUnresolved(host, port))
        }
        return listOf(original)
    }

    private fun netLoop() {
        try {
            while (!cancelRequested) {
                try {
                    Thread.sleep(100L)
                } catch (e: InterruptedException) {
                    // cancelRequested 决定是否退出
                }
                if (cancelRequested) break
                val available = try {
                    synchronized(netLock) { netReader?.available() ?: 0 }
                } catch (t: IOException) {
                    Log.d(TAG, "poll exception: ${t.message}")
                    break
                }
                if (available <= 0) continue
                val packet = try {
                    readPacket()
                } catch (t: IOException) {
                    Log.d(TAG, "read exception: ${t.message}")
                    break
                }
                val ep = currentEndPoint
                if (ep != null) {
                    try {
                        onNetMsgReceived(NetMsgEventArgs(packet, ep))
                    } catch (t: Throwable) {
                        Log.w(TAG, "onNetMsgReceived failed: ${t.message}")
                        break
                    }
                }
            }
        } finally {
            if (cancelRequested) shutdown()
            release(cancelRequested && userRequested)
        }
    }

    private fun readPacket(): ByteArray {
        val r = synchronized(netLock) { netReader } ?: throw IOException("not connected")
        val length = r.readInt()
        val magic = r.readInt()
        if (magic != MAGIC) throw IOException("Got a packet with invalid magic!")
        if (length < 0 || length > MAX_PACKET_SIZE) {
            throw IOException("Invalid packet length: $length")
        }
        return r.readBytes(length)
    }

    private fun shutdown() {
        val s = synchronized(netLock) { socket } ?: return
        try {
            if (s.isConnected && !s.isClosed) {
                s.shutdownInput()
                s.shutdownOutput()
            }
        } catch (t: IOException) {
            Log.d(TAG, "shutdown failed: ${t.message}")
        }
    }

    private fun release(userInitiated: Boolean) {
        synchronized(netLock) {
            runCatching { netWriter?.close() }
            netWriter = null
            runCatching { netReader?.close() }
            netReader = null
            runCatching { socket?.close() }
            socket = null
        }
        try {
            onDisconnected(userInitiated)
        } catch (t: Throwable) {
            Log.w(TAG, "onDisconnected failed: ${t.message}")
        }
    }

    override fun send(data: ByteArray) {
        synchronized(netLock) {
            val w = netWriter
            if (socket == null || w == null) {
                Log.d(TAG, "send skipped: not connected")
                return
            }
            try {
                w.writeInt(data.size)
                w.writeInt(MAGIC)
                w.write(data)
            } catch (t: IOException) {
                Log.d(TAG, "send failed: ${t.message}")
                cancelRequested = true
                userRequested = false
            }
        }
    }

    override fun disconnect(userInitiated: Boolean) {
        val shouldClose: Boolean
        synchronized(netLock) {
            cancelRequested = true
            userRequested = userInitiated
            shouldClose = netThread != null
        }
        if (shouldClose) {
            // 唤醒可能阻塞在 readPacket 的读线程；netLoop 的 finally 会完成 release/回调
            runCatching { synchronized(netLock) { socket }?.close() }
        }
    }

    override fun getLocalIP(): InetAddress? {
        synchronized(netLock) {
            val s = socket ?: return null
            return try {
                NetHelpers.getLocalIP(s)
            } catch (t: Exception) {
                Log.d(TAG, "getLocalIP failed: ${t.message}")
                null
            }
        }
    }

    override fun getCurrentEndPoint(): InetSocketAddress? = currentEndPoint

    override fun getProtocolTypes(): ProtocolTypes = ProtocolTypes.TCP
}
