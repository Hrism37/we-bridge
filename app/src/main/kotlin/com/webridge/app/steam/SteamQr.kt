package com.webridge.app.steam

import com.webridge.app.net.SteamNet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/** Steam 官方扫码登录（IAuthenticationService/BeginAuthSessionViaQR + CheckAuthSessionStatus）。 */
object SteamQr {

    private const val BASE = "https://api.steampowered.com/IAuthenticationService"

    data class Session(
        val clientId: String,
        val requestId: String,
        val challengeUrl: String,
        val intervalSeconds: Int,
    )

    data class Result(val accountName: String, val refreshToken: String)

    private fun post(method: String, form: FormBody): JSONObject {
        val request = Request.Builder()
            .url("$BASE/$method/v1/?format=json")
            .post(form)
            .build()
        val client = SteamNet.okHttpClient().newBuilder()
            .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("Steam 返回 HTTP ${resp.code}")
            val root = runCatching { JSONObject(text) }.getOrElse { throw IOException("Steam 返回了无法解析的数据") }
            val response = root.optJSONObject("response") ?: throw IOException("Steam 返回为空")
            val eresult = response.optInt("eresult", 1)
            if (eresult != 1) throw IOException("Steam 返回错误码 $eresult")
            return response
        }
    }

    suspend fun begin(): Session = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("device_friendly_name", "WE Bridge")
            .add("platform_type", "Android")
            .add("website_id", "Community")
            .build()
        val r = post("BeginAuthSessionViaQR", form)
        val clientId = r.optString("client_id")
        val requestId = r.optString("request_id")
        val url = r.optString("challenge_url")
        if (clientId.isBlank() || requestId.isBlank() || url.isBlank()) {
            throw IOException("Steam 没有返回二维码")
        }
        Session(
            clientId = clientId,
            requestId = requestId,
            challengeUrl = url,
            intervalSeconds = r.optInt("interval", 5).coerceIn(2, 30),
        )
    }

    /** 扫码并确认后返回账号名与 refresh token；尚未确认返回 null。 */
    suspend fun poll(session: Session): Result? = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("client_id", session.clientId)
            .add("request_id", session.requestId)
            .build()
        val r = post("CheckAuthSessionStatus", form)
        val token = r.optString("refresh_token")
        val account = r.optString("account_name")
        if (token.isBlank() || account.isBlank()) return@withContext null
        Result(account, token)
    }
}
