package com.aiceviri.core.openai

import java.time.LocalDate

/**
 * OpenAI model takvimi: hangi model ne zaman kapanıyor, yerine ne geçiyor.
 * Kaynak: developers.openai.com/api/docs/deprecations (Aralık 2026 itibarıyla).
 *
 * Uygulama açılışta kayıtlı ayarları buradan geçirir; kapanan/kapanacak bir
 * model kullanılıyorsa güncel karşılığına taşınır. Böylece kullanıcı hiçbir
 * şey yapmadan 6 Ocak / 14 Ocak / 26 Şubat 2027 kapanışlarından etkilenmez.
 */
object ModelCatalog {

    /** Güncel önerilen OpenAI modelleri. */
    const val STT = "gpt-transcribe"
    const val TRANSLATE = "gpt-6-luna"
    const val TTS = "gpt-audio-1.5"
    const val TTS_VOICE = "alloy"

    /** Metni aynen okuyan asıl seslendirme modeli; kapanana kadar [TTS] yerine tercih edilir. */
    const val TTS_READER = "gpt-4o-mini-tts"

    data class Retirement(val shutdown: LocalDate, val replacement: String)

    private val stt = mapOf(
        "whisper-1" to Retirement(LocalDate.of(2027, 2, 26), STT),
        "gpt-4o-transcribe" to Retirement(LocalDate.of(2027, 2, 26), STT),
        "gpt-4o-mini-transcribe" to Retirement(LocalDate.of(2027, 2, 26), STT),
        "gpt-4o-mini-transcribe-2025-12-15" to Retirement(LocalDate.of(2027, 2, 26), STT),
        "gpt-4o-mini-transcribe-2025-03-20" to Retirement(LocalDate.of(2027, 1, 20), STT),
        "gpt-4o-transcribe-diarize" to Retirement(LocalDate.of(2027, 2, 26), STT),
    )

    private val translate = mapOf(
        "gpt-4o" to Retirement(LocalDate.of(2027, 1, 14), TRANSLATE),
        "gpt-4o-mini" to Retirement(LocalDate.of(2027, 1, 14), TRANSLATE),
        "gpt-4.1" to Retirement(LocalDate.of(2027, 1, 14), TRANSLATE),
        "gpt-4.1-mini" to Retirement(LocalDate.of(2027, 1, 14), TRANSLATE),
        "gpt-5" to Retirement(LocalDate.of(2026, 12, 11), TRANSLATE),
        "gpt-5-mini" to Retirement(LocalDate.of(2026, 12, 11), TRANSLATE),
        "gpt-5-nano" to Retirement(LocalDate.of(2026, 12, 11), TRANSLATE),
        "o4-mini" to Retirement(LocalDate.of(2026, 10, 23), TRANSLATE),
        "o3-mini" to Retirement(LocalDate.of(2026, 10, 23), TRANSLATE),
    )

    private val tts = mapOf(
        "tts-1" to Retirement(LocalDate.of(2027, 1, 6), TTS),
        "tts-1-hd" to Retirement(LocalDate.of(2027, 1, 6), TTS),
        "gpt-4o-mini-tts" to Retirement(LocalDate.of(2027, 1, 6), TTS),
    )

    fun sttRetirement(model: String) = stt[model.trim().lowercase()]
    fun translateRetirement(model: String) = translate[model.trim().lowercase()]
    fun ttsRetirement(model: String) = tts[model.trim().lowercase()]

    /** [TTS_READER] bu serviste ve bu tarihte kullanılabilir mi? */
    fun readerAvailable(baseUrl: String, today: LocalDate): Boolean =
        isOpenAi(baseUrl) && today.isBefore(tts.getValue(TTS_READER).shutdown)

    data class Models(val stt: String, val translate: String, val tts: String, val voice: String)

    /**
     * Kapanmış ya da kapanacak OpenAI modellerini güncel karşılıklarıyla değiştirir.
     * Yalnızca OpenAI'ın kendi adresi kullanılıyorsa uygulanır (Groq vb. dokunulmaz).
     * Değişiklik yoksa aynı nesneyi döndürür.
     */
    fun upgrade(baseUrl: String, models: Models): Models {
        if (!isOpenAi(baseUrl)) return models
        val newTts = models.tts.takeIf { it.isNotBlank() }?.let { ttsRetirement(it)?.replacement } ?: models.tts
        // Yeni ses modelinde olmayabilecek eski sesleri güvenli olana çevir
        val newVoice = if (newTts != models.tts && models.voice.lowercase() in setOf("fable", "nova", "onyx", "")) TTS_VOICE else models.voice
        val upgraded = Models(
            stt = sttRetirement(models.stt)?.replacement ?: models.stt,
            translate = translateRetirement(models.translate)?.replacement ?: models.translate,
            tts = newTts,
            voice = newVoice,
        )
        return if (upgraded == models) models else upgraded
    }

    fun isOpenAi(baseUrl: String): Boolean = baseUrl.contains("api.openai.com", ignoreCase = true)

    /** Yeni nesil transkripsiyon modeli mi? (tek "language" yerine "languages[]" alır, temperature almaz) */
    fun isNewTranscribe(model: String): Boolean {
        val m = model.lowercase()
        return m.startsWith("gpt-transcribe") || m.startsWith("gpt-live-transcribe")
    }

    /** Sesi Chat Completions (modalities: audio) ile üreten model mi? */
    fun isChatAudio(model: String): Boolean {
        val m = model.lowercase()
        return m.startsWith("gpt-audio") || m.startsWith("gpt-realtime")
    }
}
