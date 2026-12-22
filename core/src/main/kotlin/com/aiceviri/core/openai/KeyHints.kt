package com.aiceviri.core.openai

/**
 * API anahtarının biçiminden hangi servise ait olduğunu tahmin eder.
 * En sık hata: OpenAI anahtarını Groq adresine (ya da tersini) girmek → 401.
 */
object KeyHints {
    enum class Provider { OPENAI, GROQ }

    fun providerOf(key: String): Provider? {
        val k = key.trim()
        return when {
            k.startsWith("gsk_") -> Provider.GROQ
            k.startsWith("sk-") -> Provider.OPENAI
            else -> null
        }
    }

    fun providerOfUrl(baseUrl: String): Provider? {
        val u = baseUrl.lowercase()
        return when {
            "api.openai.com" in u -> Provider.OPENAI
            "api.groq.com" in u -> Provider.GROQ
            else -> null
        }
    }

    /** Anahtar başka bir servise aitse o servisi döner; uyumluysa ya da bilinmiyorsa null. */
    fun mismatch(key: String, baseUrl: String): Provider? {
        val byKey = providerOf(key) ?: return null
        val byUrl = providerOfUrl(baseUrl) ?: return null
        return if (byKey != byUrl) byKey else null
    }

    /** Anahtarda sık görülen yapıştırma hataları. */
    fun formatProblem(key: String): String? {
        val k = key.trim()
        return when {
            k.isEmpty() -> "Anahtar boş."
            k.any { it.isWhitespace() } -> "Anahtarın içinde boşluk var; tek parça olarak yapıştırın."
            k.startsWith("\"") || k.endsWith("\"") -> "Anahtarı tırnak işaretleri olmadan yapıştırın."
            k.length < 20 -> "Anahtar çok kısa; eksik kopyalanmış olabilir."
            providerOf(k) == null && !k.startsWith("ey") -> null
            else -> null
        }
    }
}
