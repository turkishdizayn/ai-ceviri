package com.aiceviri.core.openai

import com.aiceviri.core.audio.AudioClip
import com.aiceviri.core.audio.WavEncoder
import com.aiceviri.core.audio.WavRepair
import com.aiceviri.core.model.ApiHttpException
import com.aiceviri.core.model.ApiKeyMissingException
import com.aiceviri.core.model.Language
import com.aiceviri.core.model.Languages
import com.aiceviri.core.model.Tone
import com.aiceviri.core.model.TranslationParseException
import com.aiceviri.core.pipeline.SpeechToText
import com.aiceviri.core.pipeline.SynthesizedAudio
import com.aiceviri.core.pipeline.TextToSpeech
import com.aiceviri.core.pipeline.Transcript
import com.aiceviri.core.pipeline.TranslationPrompt
import com.aiceviri.core.pipeline.TranslationRequest
import com.aiceviri.core.pipeline.TranslationResult
import com.aiceviri.core.pipeline.Translator
import com.aiceviri.core.util.Json
import com.aiceviri.core.util.JsonException
import com.aiceviri.core.util.path

/**
 * OpenAI uyumlu API ayarları. baseUrl değiştirilerek OpenAI uyumlu başka
 * servisler (Azure OpenAI proxy'si, Groq, OpenRouter, kendi sunucunuz vb.) kullanılabilir.
 * Model adları Ayarlar ekranından değiştirilebilir.
 */
data class OpenAiConfig(
    val apiKey: String,
    val baseUrl: String = DEFAULT_BASE_URL,
    val sttModel: String = ModelCatalog.STT,
    val translateModel: String = ModelCatalog.TRANSLATE,
    val ttsModel: String = ModelCatalog.TTS,
    val ttsVoice: String = ModelCatalog.TTS_VOICE,
    /** Bazı akıl yürütme modelleri temperature kabul etmez; null ise gönderilmez. */
    val temperature: Double? = 0.3,
) {
    val normalizedBaseUrl: String get() = baseUrl.trim().trimEnd('/')

    fun authHeaders(): Map<String, String> {
        if (apiKey.isBlank()) throw ApiKeyMissingException()
        return mapOf("Authorization" to "Bearer ${apiKey.trim()}")
    }

    /**
     * Akıl yürüten (reasoning) çeviri modeli mi? (gpt-6, gpt-5, gpt-oss, o-serisi…)
     * Bunlarda "düşünme" süresi kısaltılır (hız) ve temperature gönderilmez.
     */
    val isReasoningModel: Boolean
        get() {
            val m = translateModel.lowercase().substringAfterLast('/')
            return m.startsWith("gpt-oss") || m.startsWith("gpt-5") || m.startsWith("gpt-6") ||
                Regex("^o\\d").containsMatchIn(m)
        }

    /**
     * Çeviri için düşünme seviyesi. gpt-6 ailesi "none" destekler (en hızlı);
     * diğer akıl yürüten modeller için "low".
     */
    val reasoningEffort: String?
        get() {
            if (!isReasoningModel) return null
            val m = translateModel.lowercase().substringAfterLast('/')
            return if (m.startsWith("gpt-6")) "none" else "low"
        }

    /** "instructions" (ses tonu talimatı) alanını destekleyen /audio/speech modeli mi? */
    val ttsSupportsInstructions: Boolean get() = ttsModel.startsWith("gpt-")

    companion object {
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
    }
}

private fun HttpResponse.requireOk(step: String): HttpResponse {
    if (!isSuccessful) throw ApiHttpException(code, bodyText(), step)
    return this
}

class OpenAiSpeechToText(
    private val config: () -> OpenAiConfig,
    private val http: HttpTransport,
) : SpeechToText {

    override suspend fun transcribe(
        clip: AudioClip,
        hint: Language?,
        prompt: String?,
        candidates: List<Language>,
    ): Transcript {
        val cfg = config()
        val wav = WavEncoder.encode(clip)
        var response = post(cfg, buildBody(cfg, wav, hint, prompt, candidates, minimal = false))
        if (response.code == 400) {
            // Servis/model bazı alanları tanımıyorsa yalnızca model + dosya ile tekrar dene
            response = post(cfg, buildBody(cfg, wav, hint, prompt, candidates, minimal = true))
        }
        response.requireOk("Konuşma tanıma")
        return parseTranscription(response.bodyText(), hint)
    }

    private suspend fun post(cfg: OpenAiConfig, body: MultipartBuilder) = http.post(
        url = "${cfg.normalizedBaseUrl}/audio/transcriptions",
        headers = cfg.authHeaders(),
        body = body.build(),
        contentType = body.contentType,
    )

    companion object {
        /**
         * İki istek biçimi:
         *  - Yeni nesil (gpt-transcribe, gpt-live-transcribe): "languages[]" ile birden fazla
         *    dil ipucu (konuşma çiftinin iki dili), "prompt"; tekil "language" ve temperature YOK.
         *  - Klasik (whisper, Groq vb.): "language", "prompt", temperature=0, response_format=json.
         */
        fun buildBody(
            cfg: OpenAiConfig,
            wav: ByteArray,
            hint: Language?,
            prompt: String?,
            candidates: List<Language>,
            minimal: Boolean,
        ): MultipartBuilder {
            val b = MultipartBuilder().field("model", cfg.sttModel)
            if (!minimal) {
                if (ModelCatalog.isNewTranscribe(cfg.sttModel)) {
                    val langs = (listOfNotNull(hint) + candidates).map { it.code }.distinct()
                    langs.forEach { b.field("languages[]", it) }
                    if (!prompt.isNullOrBlank()) b.field("prompt", prompt)
                } else {
                    b.field("response_format", "json")
                    // 0: en olası metin; uydurma (halüsinasyon) riskini azaltır
                    b.field("temperature", "0")
                    if (hint != null) b.field("language", hint.code)
                    if (!prompt.isNullOrBlank()) b.field("prompt", prompt)
                }
            }
            return b.file("file", "speech.wav", "audio/wav", wav)
        }

        fun parseTranscription(json: String, hint: Language?): Transcript {
            val obj = try {
                Json.parseObject(json)
            } catch (e: JsonException) {
                // response_format=text dönen servisler için
                return Transcript(json.trim(), hint)
            }
            val text = obj["text"] as? String ?: ""
            // Klasik: "language": "turkish"; yeni nesil: "languages": ["tr", …] veya [{"language":"tr",…}]
            val fromList = (obj["languages"] as? List<*>)?.firstNotNullOfOrNull { item ->
                when (item) {
                    is String -> Languages.resolve(item)
                    is Map<*, *> -> Languages.resolve((item["language"] ?: item["code"]) as? String)
                    else -> null
                }
            }
            val detected = Languages.resolve(obj["language"] as? String) ?: fromList
            return Transcript(text.trim(), detected ?: hint)
        }
    }
}

class OpenAiTranslator(
    private val config: () -> OpenAiConfig,
    private val http: HttpTransport,
) : Translator {

    /** JSON modunu / ek parametreleri reddettiği görülen modeller: bir daha denenmez (hız). */
    private val minimalModels = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    override suspend fun translate(request: TranslationRequest): TranslationResult {
        val cfg = config()
        val key = cfg.normalizedBaseUrl + "|" + cfg.translateModel
        var response = if (key in minimalModels) {
            post(cfg, buildRequestBody(cfg, request, jsonMode = false, minimal = true))
        } else {
            post(cfg, buildRequestBody(cfg, request, jsonMode = true))
        }
        if (response.code == 400 && key !in minimalModels) {
            // Bazı model/servisler JSON modunu veya reasoning_effort'u desteklemez:
            // sade istekle bir kez daha dene (cevap ayrıştırıcı düz metni de kabul eder).
            response = post(cfg, buildRequestBody(cfg, request, jsonMode = false, minimal = true))
            if (response.isSuccessful) minimalModels += key
        }
        response.requireOk("Çeviri")
        val content = extractContent(response.bodyText())
        return TranslationPrompt.parseResponse(content, request)
    }

    private suspend fun post(cfg: OpenAiConfig, payload: String) = http.post(
        url = "${cfg.normalizedBaseUrl}/chat/completions",
        headers = cfg.authHeaders(),
        body = payload.toByteArray(Charsets.UTF_8),
        contentType = "application/json; charset=utf-8",
    )

    companion object {
        fun buildRequestBody(
            cfg: OpenAiConfig,
            request: TranslationRequest,
            jsonMode: Boolean = true,
            minimal: Boolean = false,
        ): String {
            val body = linkedMapOf<String, Any?>(
                "model" to cfg.translateModel,
                "messages" to listOf(
                    mapOf("role" to "system", "content" to TranslationPrompt.systemPrompt(request)),
                    mapOf("role" to "user", "content" to TranslationPrompt.userPrompt(request)),
                ),
            )
            if (jsonMode) body["response_format"] = mapOf("type" to "json_object")
            if (!minimal) {
                val effort = cfg.reasoningEffort
                if (effort != null) {
                    // Çeviri için uzun düşünmeye gerek yok: gecikmeyi ciddi şekilde azaltır
                    body["reasoning_effort"] = effort
                } else {
                    cfg.temperature?.let { body["temperature"] = it }
                }
            }
            return Json.stringify(body)
        }

        fun extractContent(json: String): String {
            val obj = try {
                Json.parse(json)
            } catch (e: JsonException) {
                throw TranslationParseException("Geçersiz JSON cevabı")
            }
            return obj.path("choices", 0, "message", "content") as? String
                ?: throw TranslationParseException("Cevapta içerik yok")
        }
    }
}

class OpenAiTextToSpeech(
    private val config: () -> OpenAiConfig,
    private val http: HttpTransport,
) : TextToSpeech {

    override suspend fun synthesize(text: String, language: Language, tone: Tone): SynthesizedAudio {
        val cfg = config()
        return if (ModelCatalog.isChatAudio(cfg.ttsModel)) {
            // Yeni yol: ses modeli Chat Completions üzerinden metni okur (wav, base64).
            // Ses modeli bazen metne kelime ekler/tekrarlar; cevaptaki "transcript" ile
            // istenen metni karşılaştırıp sapma varsa bir kez daha okutur, en yakınını seçer.
            var best: Pair<ByteArray, Int>? = null
            for (attempt in 0 until 2) {
                val response = http.post(
                    url = "${cfg.normalizedBaseUrl}/chat/completions",
                    headers = cfg.authHeaders(),
                    body = buildChatAudioBody(cfg, text, language, tone).toByteArray(Charsets.UTF_8),
                    contentType = "application/json; charset=utf-8",
                ).requireOk("Seslendirme")
                val json = response.bodyText()
                val audio = extractChatAudio(json)
                val transcript = extractChatTranscript(json)
                val distance = if (transcript == null) 0 else spokenDistance(text, transcript)
                if (best == null || distance < best.second) best = audio to distance
                if (distance == 0) break
            }
            SynthesizedAudio(best!!.first, "audio/wav")
        } else {
            // Klasik /audio/speech (OpenAI uyumlu diğer servisler, eski modeller)
            val response = http.post(
                url = "${cfg.normalizedBaseUrl}/audio/speech",
                headers = cfg.authHeaders(),
                body = buildRequestBody(cfg, text, language, tone).toByteArray(Charsets.UTF_8),
                contentType = "application/json; charset=utf-8",
            ).requireOk("Seslendirme")
            SynthesizedAudio(response.body, "audio/mpeg")
        }
    }

    companion object {
        fun buildRequestBody(cfg: OpenAiConfig, text: String, language: Language, tone: Tone): String {
            val body = linkedMapOf<String, Any?>(
                "model" to cfg.ttsModel,
                "voice" to cfg.ttsVoice,
                "input" to text,
                "response_format" to "mp3",
            )
            if (cfg.ttsSupportsInstructions) {
                body["instructions"] = "Speak in ${language.nativeName} with a native accent. " +
                    "Sound like a real person in a live conversation: warm, clear, natural pacing. Register: ${tone.promptHint}."
            }
            return Json.stringify(body)
        }

        /**
         * Ses modeli bir sohbet modeli olduğu için metni "cevaplamaması", yalnızca
         * aynen okuması gerektiği açıkça söylenir.
         */
        fun buildChatAudioBody(cfg: OpenAiConfig, text: String, language: Language, tone: Tone): String {
            val system = "You are a text-to-speech voice for a live interpreter app. " +
                "Read the user's message aloud EXACTLY as written, word for word, in ${language.nativeName} " +
                "Start with its first word and stop after its last word; never repeat, preface or echo any word. " +
                "with a native accent. Do not answer it, translate it, comment on it, or add anything. " +
                "Sound like a real person: warm, clear, natural pacing. Register: ${tone.promptHint}."
            val body = linkedMapOf<String, Any?>(
                "model" to cfg.ttsModel,
                "modalities" to listOf("text", "audio"),
                "audio" to mapOf("voice" to cfg.ttsVoice.ifBlank { ModelCatalog.TTS_VOICE }, "format" to "wav"),
                "store" to false,
                "messages" to listOf(
                    mapOf("role" to "system", "content" to system),
                    mapOf("role" to "user", "content" to text),
                ),
            )
            return Json.stringify(body)
        }

        /** Ses modelinin gerçekte söylediği metin (message.audio.transcript). */
        fun extractChatTranscript(json: String): String? = runCatching {
            Json.parse(json).path("choices", 0, "message", "audio", "transcript") as? String
        }.getOrNull()?.takeIf { it.isNotBlank() }

        /**
         * İstenen metin ile söylenen metin arasındaki kelime farkı (eklenen/eksik/değişen kelime sayısı).
         * Büyük/küçük harf ve noktalama yok sayılır.
         */
        fun spokenDistance(expected: String, spoken: String): Int {
            fun words(t: String) = t.lowercase().replace('’', '\'').replace(Regex("[^\\p{L}\\p{N}' ]"), " ")
                .split(Regex("\\s+")).filter { it.isNotBlank() }
            val a = words(expected)
            val b = words(spoken)
            val dp = IntArray(b.size + 1) { it }
            for (i in 1..a.size) {
                var prev = dp[0]
                dp[0] = i
                for (j in 1..b.size) {
                    val cur = dp[j]
                    dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                    prev = cur
                }
            }
            return dp[b.size]
        }

        fun extractChatAudio(json: String): ByteArray {
            val obj = try {
                Json.parse(json)
            } catch (e: JsonException) {
                throw IllegalStateException("Seslendirme cevabı okunamadı")
            }
            val data = obj.path("choices", 0, "message", "audio", "data") as? String
                ?: throw IllegalStateException("Seslendirme cevabında ses yok")
            return WavRepair.repair(java.util.Base64.getDecoder().decode(data))
        }
    }
}
