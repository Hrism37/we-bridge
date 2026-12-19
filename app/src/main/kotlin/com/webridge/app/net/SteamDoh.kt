package com.webridge.app.net

import android.util.Log
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
 * DoH（DNS-over-HTTPS）解析器。
 *
 * 同时向 alidns 与 doh.pub 并发查询 A 记录，结果按 provider 顺序合并去重，
 * 内存缓存 TTL（夹在 60s~10min）；失败缓存 30s 后允许重试。
 * 任何失败都返回空列表，由调用方回退系统 DNS。
 *
 * @param clientProvider 提供 HTTP 客户端；该客户端必须使用系统默认 Dns，避免递归查询。
 */
internal class DohResolver(private val clientProvider: () -> OkHttpClient) {

    private data class Result(val addresses: List<InetAddress>, val ttlSeconds: Long)

    private data class Entry(val addresses: List<InetAddress>, val expiresAt: Long)

    private data class Provider(val base: String) {
        fun url(hostname: String) = base.toHttpUrl().newBuilder()
            .addQueryParameter("name", hostname)
            .addQueryParameter("type", "A")
            .build()
    }

    private val cache = ConcurrentHashMap<String, Entry>()

    fun resolve(hostname: String): List<InetAddress> {
        val now = System.currentTimeMillis()
        cache[hostname]?.let { if (it.expiresAt > now) return it.addresses }
        val result = query(hostname)
        if (result.addresses.isEmpty()) {
            cache[hostname] = Entry(emptyList(), now + FAIL_TTL_MS)
            return emptyList()
        }
        val ttl = result.ttlSeconds.coerceIn(MIN_TTL_SECONDS, MAX_TTL_SECONDS)
        cache[hostname] = Entry(result.addresses, now + ttl * 1000L)
        return result.addresses
    }

    fun clear() {
        cache.clear()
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
            val request = try {
                Request.Builder()
                    .url(PROVIDERS[i].url(hostname))
                    .header("Accept", "application/dns-json")
                    .get()
                    .build()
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
                                    val body = r.body?.string().orEmpty()
                                    if (body.isNotEmpty()) {
                                        results[i] = parse(body)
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

    private fun parse(body: String): Result {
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

    companion object {
        private const val TAG = "SteamNet"
        private const val MIN_TTL_SECONDS = 60L
        private const val MAX_TTL_SECONDS = 600L
        private const val FAIL_TTL_MS = 30_000L
        private val PROVIDERS = listOf(
            Provider("https://dns.alidns.com/resolve"),
            Provider("https://doh.pub/dns-query"),
        )
    }
}
