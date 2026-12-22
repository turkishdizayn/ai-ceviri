package com.aiceviri.app.net

import com.aiceviri.core.account.AccountInfo
import com.aiceviri.core.model.ApiHttpException
import com.aiceviri.core.model.NetworkException
import com.aiceviri.core.util.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Tercumo sunucusunun hesap uçları (docs/SUNUCU.md):
 * cihaz kaydı, hesap durumu ve premium kod.
 */
class ServerClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private val json = "application/json; charset=utf-8".toMediaType()

    /** Cihazı kaydeder (zaten kayıtlıysa aynı hesap döner). Cevapta jeton vardır. */
    suspend fun register(serverUrl: String, deviceId: String): AccountInfo =
        call(Request.Builder().url("$serverUrl/api/v1/devices")
            .post(Json.stringify(mapOf("deviceId" to deviceId)).toRequestBody(json)).build())

    suspend fun me(serverUrl: String, token: String): AccountInfo =
        call(Request.Builder().url("$serverUrl/api/v1/me").header("Authorization", "Bearer $token").get().build())

    suspend fun redeem(serverUrl: String, token: String, code: String): AccountInfo =
        call(Request.Builder().url("$serverUrl/api/v1/codes/redeem").header("Authorization", "Bearer $token")
            .post(Json.stringify(mapOf("code" to code)).toRequestBody(json)).build())

    private suspend fun call(request: Request): AccountInfo = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw ApiHttpException(r.code, body, "Hesap")
                AccountInfo.parse(body)
            }
        } catch (e: IOException) {
            throw NetworkException(e)
        }
    }
}
