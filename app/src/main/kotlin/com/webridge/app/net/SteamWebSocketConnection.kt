package com.webridge.app.net

import android.util.Log
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.networking.steam3.Connection
import `in`.dragonbra.javasteam.networking.steam3.NetMsgEventArgs
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "SteamWss"

/**
 * JavaSteam 1.8.0 的 WebSocketConnection 用 Ktor CIO，无法复用本 App 的 OkHttp 代理/DoH；
 * 而 Steam 的 CM 目录现在只返回 type=websockets 节点。这里用 OkHttp 实现同样的 Connection：
 * wss://host:port/cmsocket/，二进制帧直接承载 Steam 报文。
 */
internal class SteamWebSocketConnection(
    private val client: OkHttpClient,
    connectTimeoutMs: Int,
) : Connection() {

    private val finished = AtomicBoolean(false)
    @Volatile private var socket: WebSocket? = null
    @Volatile private var currentEndPoint: InetSocketAddress? = null

    private val wsClient: OkHttpClient = client.newBuilder()
        .connectTimeout(connectTimeoutMs.toLong().coerceAtLeast(8_000L), TimeUnit.MILLISECONDS)
        .build()

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (finished.get()) {
                runCatching { webSocket.close(1000, "cancelled") }
                return
            }
            Log.i(TAG, "wss connected $currentEndPoint")
            try {
                onConnected()
            } catch (t: Throwable) {
                Log.w(TAG, "onConnected failed: ${t.message}")
                finish(false)
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val ep = currentEndPoint ?: return
            try {
                onNetMsgReceived(NetMsgEventArgs(bytes.toByteArray(), ep))
            } catch (t: Throwable) {
                Log.w(TAG, "onNetMsgReceived failed: ${t.message}")
                finish(false)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            Log.d(TAG, "ignoring text frame (${text.length} chars)")
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            runCatching { webSocket.close(1000, null) }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            Log.i(TAG, "wss closed code=$code reason=$reason")
            finish(false)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.w(TAG, "wss failed $currentEndPoint: ${t.javaClass.simpleName}: ${t.message}")
            finish(false)
        }
    }

    override fun connect(endPoint: InetSocketAddress, timeout: Int) {
        currentEndPoint = endPoint
        finished.set(false)
        val host = endPoint.hostString
        val authority = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        val url = "wss://$authority:${endPoint.port}/cmsocket/"
        Log.i(TAG, "wss connect $url via=${client.proxy}")
        val request = Request.Builder().url(url).build()
        socket = wsClient.newWebSocket(request, listener)
    }

    private fun finish(userInitiated: Boolean) {
        if (!finished.compareAndSet(false, true)) return
        socket = null
        try {
            onDisconnected(userInitiated)
        } catch (t: Throwable) {
            Log.w(TAG, "onDisconnected failed: ${t.message}")
        }
    }

    override fun disconnect(userInitiated: Boolean) {
        val ws = socket
        socket = null
        if (ws != null) {
            runCatching { ws.close(1000, if (userInitiated) "bye" else "error") }
            runCatching { ws.cancel() }
        }
        finish(userInitiated)
    }

    override fun send(data: ByteArray) {
        val ws = socket
        if (ws == null || finished.get()) {
            Log.d(TAG, "send skipped: not connected")
            return
        }
        if (!ws.send(data.toByteString())) {
            Log.d(TAG, "send failed")
            finish(false)
        }
    }

    override fun getLocalIP(): InetAddress? = try {
        InetAddress.getLocalHost()
    } catch (t: Throwable) {
        null
    }

    override fun getCurrentEndPoint(): InetSocketAddress? = currentEndPoint

    override fun getProtocolTypes(): ProtocolTypes = ProtocolTypes.WEB_SOCKET
}
