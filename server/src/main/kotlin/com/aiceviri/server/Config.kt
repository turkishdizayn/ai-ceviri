package com.aiceviri.server

import com.aiceviri.core.openai.ModelCatalog
import com.aiceviri.core.openai.OpenAiConfig
import java.time.ZoneId

/**
 * Sunucu ayarları. Hepsi ortam değişkenlerinden okunur (bkz. docs/SUNUCU.md);
 * hiçbir gizli bilgi koda ya da depoya yazılmaz.
 */
data class ServerConfig(
    val port: Int = 8080,
    /** Yapay zekâ servisinin adresi (OpenAI uyumlu). */
    val upstreamBaseUrl: String = OpenAiConfig.DEFAULT_BASE_URL,
    /** Yapay zekâ servisinin anahtarı: YALNIZCA sunucuda durur, uygulamaya hiç gitmez. */
    val upstreamApiKey: String = "",
    /** Kullanıcı jetonlarını imzalamak için gizli anahtar (en az 32 karakter). */
    val tokenSecret: String = "",
    /** Yönetim uçları (satıcı, kod üretimi, rapor) için anahtar. */
    val adminToken: String = "",
    /** Ücretsiz kullanıcının günlük konuşma tanıma süresi (saniye). */
    val freeSecondsPerDay: Long = 300,
    /** Premium kullanıcının günlük süresi (saniye). Kötüye kullanıma karşı üst sınır. */
    val premiumSecondsPerDay: Long = 4 * 3600,
    /** Kullanıcı başına dakikada en fazla istek. */
    val requestsPerMinute: Int = 120,
    /** Günlerin hangi saat dilimine göre sıfırlanacağı. */
    val zone: ZoneId = ZoneId.of("Europe/Istanbul"),
    /**
     * Sunucunun anahtarıyla kullanılmasına izin verilen modeller. Başka (ör. pahalı)
     * bir model istenirse reddedilir; kapanmış eski model adları önce güncel karşılığına çevrilir.
     */
    val allowedModels: Set<String> = setOf(
        ModelCatalog.STT, "gpt-live-transcribe", ModelCatalog.TRANSLATE, ModelCatalog.TTS,
    ),
    /** jdbc:postgresql://… — boşsa veriler bellekte tutulur (yalnızca deneme için). */
    val databaseUrl: String = "",
    val databaseUser: String = "",
    val databasePassword: String = "",
) {
    fun validate(): List<String> = buildList {
        if (upstreamApiKey.isBlank()) add("UPSTREAM_API_KEY tanımlı değil")
        if (tokenSecret.length < 32) add("TOKEN_SECRET en az 32 karakter olmalı")
        if (adminToken.length < 24) add("ADMIN_TOKEN en az 24 karakter olmalı")
    }

    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): ServerConfig {
            val d = ServerConfig()
            return ServerConfig(
                port = env["PORT"]?.toIntOrNull() ?: d.port,
                upstreamBaseUrl = env["UPSTREAM_BASE_URL"]?.takeIf { it.isNotBlank() } ?: d.upstreamBaseUrl,
                upstreamApiKey = env["UPSTREAM_API_KEY"].orEmpty(),
                tokenSecret = env["TOKEN_SECRET"].orEmpty(),
                adminToken = env["ADMIN_TOKEN"].orEmpty(),
                freeSecondsPerDay = env["FREE_SECONDS_PER_DAY"]?.toLongOrNull() ?: d.freeSecondsPerDay,
                premiumSecondsPerDay = env["PREMIUM_SECONDS_PER_DAY"]?.toLongOrNull() ?: d.premiumSecondsPerDay,
                requestsPerMinute = env["REQUESTS_PER_MINUTE"]?.toIntOrNull() ?: d.requestsPerMinute,
                zone = env["TIMEZONE"]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: d.zone,
                allowedModels = env["ALLOWED_MODELS"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
                    ?.takeIf { it.isNotEmpty() } ?: d.allowedModels,
                databaseUrl = env["DATABASE_URL"].orEmpty(),
                databaseUser = env["DATABASE_USER"].orEmpty(),
                databasePassword = env["DATABASE_PASSWORD"].orEmpty(),
            )
        }
    }
}
