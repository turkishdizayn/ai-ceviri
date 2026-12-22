package com.aiceviri.core.account

import com.aiceviri.core.util.Json

/** Sunucudaki hesabın durumu (GET /api/v1/me ve kayıt cevabı). */
data class AccountInfo(
    val userId: String,
    val premium: Boolean,
    val premiumUntil: Long?,
    val limitSecondsToday: Long,
    val usedSecondsToday: Long,
    val remainingSecondsToday: Long,
    /** Yalnızca kayıt cevabında gelir. */
    val token: String? = null,
) {
    val remainingMinutes: Long get() = remainingSecondsToday / 60

    /** Premium'un bitimine kalan gün (premium değilse 0). */
    fun premiumDaysLeft(now: Long): Long =
        premiumUntil?.let { maxOf(0L, (it - now + 86_399_999L) / 86_400_000L) } ?: 0L

    companion object {
        fun parse(json: String): AccountInfo {
            val o = Json.parseObject(json)
            fun long(key: String) = (o[key] as? Number)?.toLong() ?: 0L
            return AccountInfo(
                userId = o["userId"] as? String ?: error("userId yok"),
                premium = o["plan"] == "premium",
                premiumUntil = (o["premiumUntil"] as? Number)?.toLong(),
                limitSecondsToday = long("limitSecondsToday"),
                usedSecondsToday = long("usedSecondsToday"),
                remainingSecondsToday = long("remainingSecondsToday"),
                token = o["token"] as? String,
            )
        }

        /** Sunucu adresini normalize eder: https zorunlu (yerel ağ hariç), sondaki / ve /v1 atılır. */
        fun normalizeServerUrl(input: String): String? {
            var url = input.trim().trimEnd('/')
            if (url.isEmpty()) return null
            if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
            if (url.endsWith("/v1")) url = url.removeSuffix("/v1")
            val host = url.substringAfter("://").substringBefore('/').substringBefore(':')
            val local = host == "localhost" || host.startsWith("10.") || host.startsWith("192.168.") || host == "127.0.0.1"
            if (url.startsWith("http://") && !local) return null
            if (host.isEmpty() || (!host.contains('.') && !local)) return null
            return url
        }
    }
}
