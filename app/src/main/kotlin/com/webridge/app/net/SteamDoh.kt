package com.webridge.app.net

import android.util.Log
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit

private val DNS_MEDIA = "application/dns-message".toMediaType()

private fun buildDnsQuery(hostname: String, id: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((id ushr 8) and 0xFF)
        out.write(id and 0xFF)
        out.write(0x01); out.write(0x00) // RD
        out.write(0x00); out.write(0x01) // QDCOUNT
        out.write(0x00); out.write(0x00) // ANCOUNT
        out.write(0x00); out.write(0x00) // NSCOUNT
        out.write(0x00); out.write(0x00) // ARCOUNT
        for (label in hostname.trim().trimEnd('.').split('.')) {
            val b = label.toByteArray(Charsets.US_ASCII)
            if (b.isEmpty() || b.size > 63) continue
            out.write(b.size)
            out.write(b)
        }
        out.write(0)
        out.write(0x00); out.write(0x01) // QTYPE A
        out.write(0x00); out.write(0x01) // QCLASS IN
        return out.toByteArray()
    }

/**
 * 判断字符串是否为 IPv4/IPv6 字面量（不触发任何 DNS 查询）。
 */
internal fun isIpLiteral(host: String): Boolean {
    val h = host.trim().removeSurrounding("[", "]")
    if (h.isEmpty()) return false
    if (h.contains(':')) {
        return h.all { it.isLetterOrDigit() || it == ':' || it == '.' || it == '%' }
    }
    val parts = h.split('.')
    if (parts.size != 4) return false
    return parts.all { p ->
        p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } &&
            (p.toIntOrNull() ?: -1) in 0..255
    }
}

/**
 * DoH（DNS-over-HTTPS）解析器，按 Watt Toolkit 的解析策略移植：
 *
 * - 同时并发查询多个 DoH 提供方：RFC 8484 wire format POST（application/dns-message）的
 *   doh.pub / alidns，以及 alidns / doh.pub 的 JSON 接口；
 * - 结果按提供方顺序合并去重，取最小 TTL 并夹在 60s~9.9min；
 * - 只缓存非空结果；
 * - DoH 全失败时，提供 resolveUdp() 走固定 UDP DNS（119.29.29.29 / 182.254.116.116 /
 *   223.5.5.5），对应原版 hosts 模式下的固定上游 DNS；
 * - 全部失败返回空列表，由调用方回退系统 DNS。
 *
 * @param clientProvider 提供 HTTP 客户端；该客户端必须使用系统默认 Dns，避免递归查询。
 */
internal class DohResolver(private val clientProvider: () -> OkHttpClient) {

    private data class Result(val addresses: List<InetAddress>, val ttlSeconds: Long)

    private data class Entry(val addresses: List<InetAddress>, val expiresAt: Long)

    private enum class Kind { JSON, WIRE }

    private data class Provider(val name: String, val kind: Kind, val url: String) {
        fun buildRequest(hostname: String): Request {
            return when (kind) {
                Kind.JSON -> {
                    Request.Builder()
                        .url(jsonUrl(this.url, hostname).toHttpUrl())
                        .header("Accept", "application/dns-json")
                        .get()
                        .build()
                }
                Kind.WIRE -> Request.Builder()
                    .url(url.toHttpUrl())
                    .header("Content-Type", "application/dns-message")
                    .header("Accept", "application/dns-message")
                    .post(buildDnsQuery(hostname, ThreadLocalRandom.current().nextInt(0x10000)).toRequestBody(DNS_MEDIA))
                    .build()
            }
        }

        private fun jsonUrl(base: String, hostname: String): String {
            val sep = if (base.contains('?')) "&" else "?"
            return "$base${sep}name=$hostname&type=A"
        }
    }

    private val cache = ConcurrentHashMap<String, Entry>()

    fun resolve(hostname: String): List<InetAddress> {
        val now = System.currentTimeMillis()
        cache[hostname]?.let { if (it.expiresAt > now) return it.addresses }
        val result = query(hostname)
        if (result.addresses.isNotEmpty()) {
            val ttl = result.ttlSeconds.coerceIn(MIN_TTL_SECONDS, MAX_TTL_SECONDS)
            cache[hostname] = Entry(result.addresses, now + ttl * 1000L)
        }
        // 只缓存非空结果（对齐原版），失败留给调用方回退 UDP / 系统 DNS
        return result.addresses
    }

    fun clear() {
        cache.clear()
    }

    /**
     * 固定 UDP DNS 查询（DoH 不可用时的兜底，对齐原版 hosts 模式的固定上游 DNS）。
     */
    fun resolveUdp(hostname: String): List<InetAddress> {
        val addresses = LinkedHashSet<InetAddress>()
        for (server in UDP_SERVERS) {
            try {
                val id = ThreadLocalRandom.current().nextInt(0x10000)
                val query = buildDnsQuery(hostname, id)
                DatagramSocket().use { sock ->
                    sock.soTimeout = UDP_TIMEOUT_MS
                    val addr = InetAddress.getByName(server)
                    sock.send(DatagramPacket(query, query.size, addr, 53))
                    val buf = ByteArray(1500)
                    val recv = DatagramPacket(buf, buf.size)
                    sock.receive(recv)
                    if (recv.length < 12) return@use
                    if (recv.address.hostAddress != addr.hostAddress) return@use
                    val resp = buf.copyOf(recv.length)
                    val respId = ((resp[0].toInt() and 0xFF) shl 8) or (resp[1].toInt() and 0xFF)
                    if (respId != id) return@use
                    val r = parseWire(resp)
                    addresses.addAll(r.addresses)
                }
            } catch (t: Throwable) {
                // 单个服务器失败忽略，继续试下一个
            }
        }
        return addresses.toList()
    }

    private fun query(hostname: String): Result {
        val client = try {
            clientProvider()
        } catch (t: Throwable) {
            return Result(emptyList(), 0L)
        }
        val results = arrayOfNulls<Result>(PROVIDERS.size)
        val latch = CountDownLatch(PROVIDERS.size)
        for (i in PROVIDERS.indices) {
            val provider = PROVIDERS[i]
            val request = try {
                provider.buildRequest(hostname)
            } catch (t: Throwable) {
                latch.countDown()
                continue
            }
            try {
                client.newCall(request).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        latch.countDown()
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            response.use { r ->
                                if (r.isSuccessful) {
                                    val bytes = r.body?.bytes()
                                    if (bytes != null && bytes.isNotEmpty()) {
                                        results[i] = if (provider.kind == Kind.WIRE) {
                                            parseWire(bytes)
                                        } else {
                                            parseJson(String(bytes, Charsets.UTF_8))
                                        }
                                    }
                                }
                            }
                        } catch (t: Throwable) {
                            // 解析失败按无结果处理
                        } finally {
                            latch.countDown()
                        }
                    }
                })
            } catch (t: Throwable) {
                latch.countDown()
            }
        }
        try {
            latch.await(5, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val addresses = ArrayList<InetAddress>()
        var ttl = Long.MAX_VALUE
        for (r in results) {
            if (r == null || r.addresses.isEmpty()) continue
            for (a in r.addresses) {
                if (addresses.none { it.hostAddress == a.hostAddress }) addresses.add(a)
            }
            if (r.ttlSeconds < ttl) ttl = r.ttlSeconds
        }
        return Result(
            addresses,
            if (ttl == Long.MAX_VALUE) MIN_TTL_SECONDS else ttl,
        )
    }

    private fun parseJson(body: String): Result {
        return try {
            val arr = JSONObject(body).optJSONArray("Answer") ?: return Result(emptyList(), 0L)
            val addresses = ArrayList<InetAddress>()
            var ttl = Long.MAX_VALUE
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optInt("type") != 1) continue
                val data = o.optString("data").trim()
                if (!isIpLiteral(data)) continue
                val addr = try {
                    InetAddress.getByName(data)
                } catch (t: Throwable) {
                    null
                } ?: continue
                if (addresses.none { it.hostAddress == addr.hostAddress }) addresses.add(addr)
                val t = o.optLong("TTL", MIN_TTL_SECONDS)
                if (t >= 0L && t < ttl) ttl = t
            }
            Result(addresses, if (ttl == Long.MAX_VALUE) MIN_TTL_SECONDS else ttl)
        } catch (t: Throwable) {
            Log.w(TAG, "doh parse failed: ${t.message}")
            Result(emptyList(), 0L)
        }
    }

    /** 解析 RFC 1035 响应（DoH wire 与 UDP 共用），只取 A 记录。 */
    private fun parseWire(data: ByteArray): Result {
        try {
            if (data.size < 12) return Result(emptyList(), 0L)
            val flags = ((data[2].toInt() and 0xFF) shl 8) or (data[3].toInt() and 0xFF)
            if ((flags and 0x0F) != 0) return Result(emptyList(), 0L) // RCODE != 0
            val qd = u16(data, 4)
            val an = u16(data, 6)
            var p = 12
            repeat(qd) {
                p = skipName(data, p)
                if (p + 4 > data.size) return Result(emptyList(), 0L)
                p += 4
            }
            val addresses = ArrayList<InetAddress>()
            var ttl = Long.MAX_VALUE
            repeat(an) {
                p = skipName(data, p)
                if (p + 10 > data.size) return Result(emptyList(), 0L)
                val type = u16(data, p)
                val cls = u16(data, p + 2)
                val rrTtl = u32(data, p + 4)
                val rdLen = u16(data, p + 8)
                p += 10
                if (p + rdLen > data.size) return Result(emptyList(), 0L)
                if (type == 1 && cls == 1 && rdLen == 4) {
                    val addr = try {
                        InetAddress.getByAddress(data.copyOfRange(p, p + 4))
                    } catch (t: Throwable) {
                        null
                    }
                    if (addr != null && addresses.none { it.hostAddress == addr.hostAddress }) {
                        addresses.add(addr)
                        if (rrTtl < ttl) ttl = rrTtl
                    }
                }
                p += rdLen
            }
            return Result(addresses, if (ttl == Long.MAX_VALUE) MIN_TTL_SECONDS else ttl)
        } catch (t: Throwable) {
            Log.w(TAG, "wire parse failed: ${t.message}")
            return Result(emptyList(), 0L)
        }
    }

    private fun skipName(data: ByteArray, start: Int): Int {
        var p = start
        var jumps = 0
        while (p < data.size) {
            val len = data[p].toInt() and 0xFF
            when {
                len == 0 -> return p + 1
                (len and 0xC0) == 0xC0 -> return p + 2
                else -> p += len + 1
            }
            if (++jumps > 128) return data.size
        }
        return p
    }

    private fun u16(data: ByteArray, off: Int): Int =
        ((data[off].toInt() and 0xFF) shl 8) or (data[off + 1].toInt() and 0xFF)

    private fun u32(data: ByteArray, off: Int): Long =
        (u16(data, off).toLong() shl 16) or u16(data, off + 2).toLong()

    companion object {
        private const val TAG = "SteamNet"
        private const val MIN_TTL_SECONDS = 60L
        private const val MAX_TTL_SECONDS = 594L // 9.9 分钟，对齐原版
        private const val UDP_TIMEOUT_MS = 1500
        private val PROVIDERS = listOf(
            Provider("doh.pub-wire", Kind.WIRE, "https://doh.pub/dns-query"),
            Provider("alidns-wire", Kind.WIRE, "https://dns.alidns.com/dns-query"),
            Provider("alidns-json", Kind.JSON, "https://dns.alidns.com/resolve"),
            Provider("doh.pub-json", Kind.JSON, "https://doh.pub/resolve"),
        )
        private val UDP_SERVERS = listOf("119.29.29.29", "182.254.116.116", "223.5.5.5")


    }
}
