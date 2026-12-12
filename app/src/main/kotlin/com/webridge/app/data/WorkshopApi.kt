package com.webridge.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Steam 匿名可用的两个 Web API。
 *
 * - GetPublishedFileDetails：POST，匿名可用，返回作品元信息（封面、大小、作者、时长等）
 * - QueryFiles：需要 API key，这里不用
 *
 * steamcommunity.com 在部分网络下不可达，但 api.steampowered.com 通常直连正常。
 */
object WorkshopApi {

    private const val BASE = "https://api.steampowered.com"

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    data class Item(
        val id: Long,
        val title: String,
        val previewUrl: String,
        val fileSize: Long,
        val timeCreated: Long,
        val timeUpdated: Long,
        val creator: Long,
        val hcontent: Long,
        val result: Int,
    ) {
        val isAccessible: Boolean get() = result == 1 && title.isNotBlank()
    }

    /**
     * 批量查作品。Steam 单次接受几十个 id。
     */
    suspend fun details(ids: List<Long>): List<Item> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val form = StringBuilder()
        ids.forEachIndexed { i, id ->
            form.append("itemcount=").append(ids.size).append('&')
            form.append("publishedfileids[$i]=").append(id).append('&')
        }
        val body = form.toString().trimEnd('&').toRequestBody()
        val request = Request.Builder()
            .url("$BASE/ISteamRemoteStorage/GetPublishedFileDetails/v1/")
            .post(body)
            .build()

        var attempt = 0
        while (true) {
            try {
                client.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val text = resp.body?.string().orEmpty()
                    return@withContext parse(text, ids)
                }
            } catch (t: Throwable) {
                if (attempt >= 2) throw t
                attempt++
                delay(600L * attempt)
            }
        }
        @Suppress("UNREACHABLE_CODE")
        emptyList<Item>()
    }

    private fun parse(text: String, ids: List<Long>): List<Item> {
        val root = JSONObject(text)
        val response = root.optJSONObject("response") ?: return emptyList()
        val arr = response.optJSONArray("publishedfiledetails") ?: return emptyList()
        val out = ArrayList<Item>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += Item(
                id = o.optString("publishedfileid").toLongOrNull() ?: 0L,
                title = o.optString("title"),
                previewUrl = o.optString("preview_url"),
                fileSize = o.optString("file_size").toLongOrNull() ?: 0L,
                timeCreated = o.optString("time_created").toLongOrNull() ?: 0L,
                timeUpdated = o.optString("time_updated").toLongOrNull() ?: 0L,
                creator = o.optString("creator").toLongOrNull() ?: 0L,
                hcontent = o.optString("hcontent_file").toLongOrNull() ?: 0L,
                result = o.optInt("result", 0),
            )
        }
        val order = ids.withIndex().associate { (i, id) -> id to i }
        return out.sortedBy { order[it.id] ?: Int.MAX_VALUE }
    }

    private fun String.toRequestBody(): okhttp3.RequestBody =
        okhttp3.RequestBody.create(
            "application/x-www-form-urlencoded".toMediaType(),
            this,
        )

    private fun String.toMediaType(): okhttp3.MediaType =
        okhttp3.MediaType.parse("application/x-www-form-urlencoded")!!

    /** 直接解析 Steam 作品链接：id、?id=、&id=、/sharedfiles/filedetails/?id= */
    fun parseId(input: String): Long? {
        val trimmed = input.trim()
        trimmed.toLongOrNull()?.let { return if (it > 0) it else null }
        val patterns = listOf(
            Regex("""[?&]id=(\d+)"""),
            Regex("""/filedetails/(\d+)"""),
            Regex("""(\d{6,})"""),
        )
        patterns.forEach { re ->
            re.find(trimmed)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { return it }
        }
        return null
    }
}
