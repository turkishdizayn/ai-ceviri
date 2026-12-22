package com.aiceviri.core

import com.aiceviri.core.audio.AudioClip
import com.aiceviri.core.model.ApiHttpException
import com.aiceviri.core.model.ApiKeyMissingException
import com.aiceviri.core.model.Language
import com.aiceviri.core.model.LanguagePair
import com.aiceviri.core.model.Languages
import com.aiceviri.core.model.Speaker
import com.aiceviri.core.model.Tone
import com.aiceviri.core.model.userMessage
import com.aiceviri.core.openai.HttpResponse
import com.aiceviri.core.openai.HttpTransport
import com.aiceviri.core.openai.MultipartBuilder
import com.aiceviri.core.openai.OpenAiConfig
import com.aiceviri.core.openai.OpenAiSpeechToText
import com.aiceviri.core.openai.OpenAiTextToSpeech
import com.aiceviri.core.openai.OpenAiTranslator
import com.aiceviri.core.pipeline.AudioOutput
import com.aiceviri.core.pipeline.PipelineConfig
import com.aiceviri.core.pipeline.PipelineEvent
import com.aiceviri.core.pipeline.SpeechToText
import com.aiceviri.core.pipeline.SynthesizedAudio
import com.aiceviri.core.pipeline.TextToSpeech
import com.aiceviri.core.pipeline.Transcript
import com.aiceviri.core.pipeline.TranslationPipeline
import com.aiceviri.core.pipeline.TranslationRequest
import com.aiceviri.core.pipeline.TranslationResult
import com.aiceviri.core.pipeline.Translator
import com.aiceviri.core.util.Json
import com.aiceviri.core.util.path
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PipelineTest {

    private val tr = Languages.TURKISH
    private val en = Languages.ENGLISH
    private val pair = LanguagePair(tr, en)
    private val clip = AudioClip(ShortArray(16_000), 16_000)

    private class FakeStt(var text: String, var lang: Language? = null) : SpeechToText {
        var lastHint: Language? = null
        var lastPrompt: String? = null
        var lastCandidates: List<Language> = emptyList()
        override suspend fun transcribe(clip: AudioClip, hint: Language?, prompt: String?, candidates: List<Language>): Transcript {
            lastCandidates = candidates
            lastHint = hint
            lastPrompt = prompt
            return Transcript(text, lang)
        }
    }

    private class FakeTranslator(val detect: Language) : Translator {
        val requests = mutableListOf<TranslationRequest>()
        override suspend fun translate(request: TranslationRequest): TranslationResult {
            requests += request
            val src = request.source ?: detect
            val target = request.pair.otherOf(request.pair.speakerFor(src)!!)
            return TranslationResult(src, target, "[${target.code}] ${request.text}")
        }
    }

    private class FakeTts : TextToSpeech {
        override suspend fun synthesize(text: String, language: Language, tone: Tone) =
            SynthesizedAudio(text.toByteArray(), "audio/mpeg")
    }

    @Test
    fun fullFlowWithKnownSpeaker() = runBlocking<Unit> {
        val stt = FakeStt("Merhaba, nasılsınız?")
        val translator = FakeTranslator(detect = en)
        val played = mutableListOf<Pair<String, Speaker>>()
        val pipeline = TranslationPipeline(stt, translator, FakeTts(), AudioOutput { a, s -> played += String(a.bytes) to s })
        val events = mutableListOf<PipelineEvent>()

        val turn = pipeline.process(clip, Speaker.A, PipelineConfig(pair)) { events += it }

        assertNotNull(turn)
        assertEquals(tr, stt.lastHint)
        assertEquals("[en] Merhaba, nasılsınız?", turn.translated)
        assertEquals(listOf("[en] Merhaba, nasılsınız?" to Speaker.B), played) // karşı tarafa çalındı
        // "Ses hazırlanıyor" olayı, sesin hazır olup olmamasına göre gelebilir; sıralamayı etkilemez.
        events.removeAll { it is PipelineEvent.PreparingSpeech }
        assertIs<PipelineEvent.Transcribing>(events[0])
        assertIs<PipelineEvent.Transcribed>(events[1])
        assertIs<PipelineEvent.Translated>(events[2])
        assertIs<PipelineEvent.Speaking>(events[3])
        assertIs<PipelineEvent.Idle>(events[4])
    }

    @Test
    fun autoModeUsesDetectedDirectionAndBuildsContext() = runBlocking<Unit> {
        val stt = FakeStt("Where is the station?")
        val translator = FakeTranslator(detect = en)
        val pipeline = TranslationPipeline(stt, translator, null, null)
        val cfg = PipelineConfig(pair, contextTurns = 1)

        val t1 = pipeline.process(clip, null, cfg) {}
        assertEquals(Speaker.B, t1!!.speaker)
        assertNull(stt.lastHint)

        stt.text = "Second"; stt.lang = tr
        val t2 = pipeline.process(clip, null, cfg) {}
        assertEquals(Speaker.A, t2!!.speaker) // STT dili çiftteyse kaynak o kabul edilir
        assertEquals(tr, translator.requests[1].source)
        assertEquals(listOf(t1), translator.requests[1].context)
        assertEquals(2, pipeline.history.all.size)
    }

    @Test
    fun noiseAndEmptyTranscriptsAreSkipped() = runBlocking<Unit> {
        val stt = FakeStt("  ")
        val translator = FakeTranslator(en)
        val pipeline = TranslationPipeline(stt, translator, null, null)
        val events = mutableListOf<PipelineEvent>()
        assertNull(pipeline.process(clip, Speaker.A, PipelineConfig(pair)) { events += it })
        assertTrue(events.any { it is PipelineEvent.Discarded }, "boş sonuç bildirilmeli")
        stt.text = "Altyazı M.K."
        assertNull(pipeline.process(clip, Speaker.A, PipelineConfig(pair)) {})
        stt.text = "..."
        assertNull(pipeline.process(clip, Speaker.A, PipelineConfig(pair)) {})
        assertTrue(translator.requests.isEmpty())
        assertTrue(!TranslationPipeline.isNoise("Thank you."))
    }

    @Test
    fun errorsAreReportedNotThrown() = runBlocking<Unit> {
        val failing = object : SpeechToText {
            override suspend fun transcribe(clip: AudioClip, hint: Language?, prompt: String?, candidates: List<Language>): Transcript = throw ApiHttpException(401, "bad key")
        }
        val pipeline = TranslationPipeline(failing, FakeTranslator(en), null, null)
        var failure: Throwable? = null
        assertNull(pipeline.process(clip, Speaker.A, PipelineConfig(pair)) { if (it is PipelineEvent.Failed) failure = it.error })
        assertEquals("API anahtarı geçersiz (401).", failure!!.userMessage())
    }

    @Test
    fun httpErrorMessageShowsStepAndServiceDetail() = runBlocking<Unit> {
        val body = """{"error":{"message":"The model `llama-3.1-8b-instant` does not exist or you do not have access to it.","type":"invalid_request_error","code":"model_not_found"}}"""
        val http = RecordingHttp(ArrayDeque(listOf(HttpResponse(404, body.toByteArray()))))
        val e = assertFailsWith<ApiHttpException> {
            OpenAiTranslator({ OpenAiConfig("k") }, http).translate(TranslationRequest("a", null, pair))
        }
        val msg = e.userMessage()
        assertTrue(msg.startsWith("Çeviri: Model veya servis adresi bulunamadı (404)."), msg)
        assertTrue("llama-3.1-8b-instant" in msg, msg)
    }

    @Test
    fun nextUtteranceIsTranslatedWhilePreviousIsPlaying() = runBlocking<Unit> {
        val releasePlayback = kotlinx.coroutines.CompletableDeferred<Unit>()
        val firstPlaying = kotlinx.coroutines.CompletableDeferred<Unit>()
        val played = mutableListOf<String>()
        val output = AudioOutput { a, _ ->
            val text = String(a.bytes)
            if (played.isEmpty()) { firstPlaying.complete(Unit); releasePlayback.await() }
            played += text
        }
        val stt = FakeStt("Bir")
        val pipeline = TranslationPipeline(stt, FakeTranslator(en), FakeTts(), output)
        val cfg = PipelineConfig(pair)
        val first = launch { pipeline.process(clip, Speaker.A, cfg) {} }
        firstPlaying.await()
        // İlk çeviri hâlâ okunurken ikinci cümle çevrilebilmeli
        stt.text = "İki"
        val second = async { pipeline.process(clip, Speaker.A, cfg) { } }
        kotlinx.coroutines.withTimeout(2_000) {
            while (pipeline.history.all.size < 2) kotlinx.coroutines.delay(10)
        }
        assertEquals(listOf("[en] Bir", "[en] İki"), pipeline.history.all.map { it.translated })
        assertTrue(played.isEmpty(), "ikinci ses, ilki bitmeden çalmamalı")
        releasePlayback.complete(Unit)
        first.join(); second.await()
        assertEquals(listOf("[en] Bir", "[en] İki"), played) // sıra korunur
    }

    @Test
    fun sttGetsPromptFromSameLanguageContextAndDomain() = runBlocking<Unit> {
        val stt = FakeStt("Rezervasyonum var")
        val pipeline = TranslationPipeline(stt, FakeTranslator(en), null, null)
        val cfg = PipelineConfig(pair, domain = "otel resepsiyonu")
        pipeline.process(clip, Speaker.A, cfg) {}
        assertEquals("otel resepsiyonu", stt.lastPrompt)
        stt.text = "Adım Ayşe Yılmaz"
        pipeline.process(clip, Speaker.A, cfg) {}
        assertEquals("otel resepsiyonu. Rezervasyonum var", stt.lastPrompt)
        pipeline.process(clip, null, cfg) {}
        assertNull(stt.lastPrompt, "dil bilinmiyorsa ipucu verilmez")
    }

    @Test
    fun reasoningModelsGetLowEffortAndNoTemperature() {
        val gptOss = OpenAiConfig("k", translateModel = "openai/gpt-oss-120b")
        assertTrue(gptOss.isReasoningModel)
        val body = Json.parse(OpenAiTranslator.buildRequestBody(gptOss, TranslationRequest("a", null, pair)))
        assertEquals("low", body.path("reasoning_effort"))
        assertNull(body.path("temperature"))
        assertTrue(OpenAiConfig("k", translateModel = "o4-mini").isReasoningModel)
        assertTrue(!OpenAiConfig("k", translateModel = "gpt-4o-mini").isReasoningModel)
        assertTrue(!OpenAiConfig("k", translateModel = "llama-3.3-70b-versatile").isReasoningModel)
    }

    @Test
    fun translatorRetriesWithoutJsonModeOn400() = runBlocking<Unit> {
        val http = RecordingHttp(ArrayDeque(listOf(
            HttpResponse(400, """{"error":{"message":"response_format not supported"}}""".toByteArray()),
            ok("""{"choices":[{"message":{"content":"Hello"}}]}"""),
        )))
        val r = OpenAiTranslator({ OpenAiConfig("k", translateModel = "openai/gpt-oss-20b") }, http)
            .translate(TranslationRequest("Merhaba", tr, pair))
        assertEquals("Hello", r.text)
        val retry = Json.parse(String(http.calls[1].body))
        assertNull(retry.path("response_format")); assertNull(retry.path("reasoning_effort"))
    }

    @Test
    fun repeatedWordNoiseIsFiltered() {
        assertTrue(TranslationPipeline.isNoise("ve ve ve ve ve ve ve"))
        assertTrue(!TranslationPipeline.isNoise("Bu çok ama çok ama çok güzel bir yer"))
    }

    @Test
    fun textInputSkipsStt() = runBlocking<Unit> {
        val pipeline = TranslationPipeline(FakeStt("unused"), FakeTranslator(en), null, null)
        val turn = pipeline.processText("Hesap lütfen", Speaker.A, PipelineConfig(pair, speak = false)) {}
        assertEquals("[en] Hesap lütfen", turn!!.translated)
    }

    // ---- OpenAI protokol katmanı (sahte HTTP ile) ----

    private class RecordingHttp(val responses: ArrayDeque<HttpResponse>) : HttpTransport {
        data class Call(val url: String, val headers: Map<String, String>, val body: ByteArray, val contentType: String)
        val calls = mutableListOf<Call>()
        override suspend fun post(url: String, headers: Map<String, String>, body: ByteArray, contentType: String): HttpResponse {
            calls += Call(url, headers, body, contentType)
            return responses.removeFirst()
        }
    }

    private fun ok(json: String) = HttpResponse(200, json.toByteArray())

    @Test
    fun openAiEndToEndWithCurrentModels() = runBlocking<Unit> {
        val wav = byteArrayOf(82, 73, 70, 70) // "RIFF"
        val b64 = java.util.Base64.getEncoder().encodeToString(wav)
        val http = RecordingHttp(ArrayDeque(listOf(
            ok("""{"text":"Merhaba","languages":["tr"]}"""),
            ok("""{"choices":[{"message":{"role":"assistant","content":"{\"src\":\"tr\",\"text\":\"Hello\"}"}}]}"""),
            ok("""{"choices":[{"message":{"role":"assistant","content":null,"audio":{"id":"a1","data":"$b64","transcript":"Hello"}}}]}"""),
        )))
        val cfg = { OpenAiConfig(apiKey = "sk-test", baseUrl = "https://example.com/v1/") }
        var played: SynthesizedAudio? = null
        val pipeline = TranslationPipeline(
            OpenAiSpeechToText(cfg, http), OpenAiTranslator(cfg, http), OpenAiTextToSpeech(cfg, http),
            AudioOutput { a, _ -> played = a },
        )
        val turn = pipeline.process(clip, Speaker.A, PipelineConfig(pair)) {}

        assertEquals("Hello", turn!!.translated)
        assertEquals(listOf(
            "https://example.com/v1/audio/transcriptions",
            "https://example.com/v1/chat/completions",
            "https://example.com/v1/chat/completions",
        ), http.calls.map { it.url })
        assertTrue(http.calls.all { it.headers["Authorization"] == "Bearer sk-test" })

        // gpt-transcribe: languages[] (iki dil), tekil language ve temperature YOK
        val multipart = String(http.calls[0].body, Charsets.ISO_8859_1)
        assertTrue("name=\"model\"\r\n\r\ngpt-transcribe\r\n" in multipart, multipart.take(400))
        assertTrue("name=\"languages[]\"\r\n\r\ntr\r\n" in multipart)
        assertTrue("name=\"languages[]\"\r\n\r\nen\r\n" in multipart)
        assertTrue("name=\"language\"" !in multipart && "name=\"temperature\"" !in multipart)
        assertTrue("filename=\"speech.wav\"" in multipart && "RIFF" in multipart)

        // gpt-6-luna: reasoning_effort=none, temperature yok
        val chat = Json.parse(String(http.calls[1].body))
        assertEquals("gpt-6-luna", chat.path("model"))
        assertEquals("none", chat.path("reasoning_effort"))
        assertNull(chat.path("temperature"))
        assertEquals("Merhaba", chat.path("messages", 1, "content"))

        // gpt-audio-1.5: Chat Completions + modalities audio, wav
        val speech = Json.parse(String(http.calls[2].body))
        assertEquals("gpt-audio-1.5", speech.path("model"))
        assertEquals(listOf("text", "audio"), speech.path("modalities"))
        assertEquals("wav", speech.path("audio", "format"))
        assertEquals("<script>Hello</script>", speech.path("messages", 1, "content"))
        assertTrue((speech.path("messages", 0, "content") as String).contains("never answer it"))
        assertEquals(wav.toList(), played!!.bytes.toList())
        assertEquals("audio/wav", played!!.mimeType)
    }

    @Test
    fun legacyCompatibleServicesKeepClassicRequests() = runBlocking<Unit> {
        // Groq / eski OpenAI modelleri: language + temperature, /audio/speech
        val http = RecordingHttp(ArrayDeque(listOf(
            ok("""{"text":"Merhaba"}"""),
            ok("""{"choices":[{"message":{"content":"{\"src\":\"tr\",\"text\":\"Hello\"}"}}]}"""),
            HttpResponse(200, byteArrayOf(1, 2, 3)),
        )))
        val cfg = { OpenAiConfig("k", baseUrl = "https://api.groq.com/openai/v1", sttModel = "whisper-large-v3-turbo",
            translateModel = "llama-3.3-70b-versatile", ttsModel = "tts-1") }
        var played: SynthesizedAudio? = null
        val pipeline = TranslationPipeline(
            OpenAiSpeechToText(cfg, http), OpenAiTranslator(cfg, http), OpenAiTextToSpeech(cfg, http),
            AudioOutput { a, _ -> played = a },
        )
        pipeline.process(clip, Speaker.A, PipelineConfig(pair)) {}
        val multipart = String(http.calls[0].body, Charsets.ISO_8859_1)
        assertTrue("name=\"language\"\r\n\r\ntr\r\n" in multipart)
        assertTrue("name=\"temperature\"" in multipart && "languages[]" !in multipart)
        assertEquals(0.3, Json.parse(String(http.calls[1].body)).path("temperature"))
        assertEquals("https://api.groq.com/openai/v1/audio/speech", http.calls[2].url)
        assertEquals("audio/mpeg", played!!.mimeType)
    }

    @Test
    fun sttRetriesMinimalOn400AndParsesLanguageObjects() = runBlocking<Unit> {
        val http = RecordingHttp(ArrayDeque(listOf(
            HttpResponse(400, """{"error":{"message":"Unknown parameter: 'languages[]'"}}""".toByteArray()),
            ok("""{"text":"Hello","languages":[{"language":"en","probability":0.98}]}"""),
        )))
        val t = OpenAiSpeechToText({ OpenAiConfig("k") }, http).transcribe(clip, null, "konu", listOf(tr, en))
        assertEquals("Hello", t.text); assertEquals(en, t.language)
        val retry = String(http.calls[1].body, Charsets.ISO_8859_1)
        assertTrue("languages[]" !in retry && "prompt" !in retry && "gpt-transcribe" in retry)
    }

    @Test
    fun pipelinePassesPairAsSttCandidates() = runBlocking<Unit> {
        val stt = FakeStt("Hi")
        TranslationPipeline(stt, FakeTranslator(en), null, null).process(clip, null, PipelineConfig(pair)) {}
        assertEquals(listOf(tr, en), stt.lastCandidates)
    }

    @Test
    fun translatorRemembersModelsThatNeedMinimalRequests() = runBlocking<Unit> {
        val http = RecordingHttp(ArrayDeque(listOf(
            HttpResponse(400, """{"error":{"message":"response_format not supported"}}""".toByteArray()),
            ok("""{"choices":[{"message":{"content":"Hello"}}]}"""),
            ok("""{"choices":[{"message":{"content":"Bye"}}]}"""),
        )))
        val translator = OpenAiTranslator({ OpenAiConfig("k") }, http)
        translator.translate(TranslationRequest("Merhaba", tr, pair))
        assertEquals("Bye", translator.translate(TranslationRequest("Hoşça kal", tr, pair)).text)
        assertEquals(3, http.calls.size, "ikinci çeviride 400 tekrar denenmemeli")
        assertNull(Json.parse(String(http.calls[2].body)).path("response_format"))
    }

    @Test
    fun ttsInstructionsOnlyForSupportedModelsAndTemperatureOptional() {
        val cfg = OpenAiConfig("k", ttsModel = "tts-1", temperature = null)
        val tts = Json.parse(OpenAiTextToSpeech.buildRequestBody(cfg, "hi", en, Tone.NATURAL))
        assertNull(tts.path("instructions"))
        val chat = Json.parse(OpenAiTranslator.buildRequestBody(cfg, TranslationRequest("a", null, pair)))
        assertNull(chat.path("temperature"))
    }

    @Test
    fun transcriptionParsingHandlesLanguageAndPlainText() {
        assertEquals(en, OpenAiSpeechToText.parseTranscription("""{"text":" Hi ","language":"english"}""", null).language)
        assertEquals("Hi", OpenAiSpeechToText.parseTranscription("""{"text":" Hi "}""", tr).text)
        assertEquals(tr, OpenAiSpeechToText.parseTranscription("düz metin", tr).language)
    }

    @Test
    fun httpErrorsAndMissingKey() = runBlocking<Unit> {
        val http = RecordingHttp(ArrayDeque(listOf(HttpResponse(429, "rate".toByteArray()))))
        val e = assertFailsWith<ApiHttpException> {
            OpenAiTranslator({ OpenAiConfig("k") }, http).translate(TranslationRequest("a", null, pair))
        }
        assertEquals(429, e.code)
        assertFailsWith<ApiKeyMissingException> {
            OpenAiTranslator({ OpenAiConfig("  ") }, http).translate(TranslationRequest("a", null, pair))
        }
        Unit
    }

    @Test
    fun multipartIsWellFormed() {
        val b = MultipartBuilder(boundary = "XYZ").field("model", "m").file("file", "a.wav", "audio/wav", byteArrayOf(65, 66))
        val body = String(b.build())
        assertEquals("--XYZ\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\nm\r\n" +
            "--XYZ\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.wav\"\r\nContent-Type: audio/wav\r\n\r\nAB\r\n--XYZ--\r\n", body)
    }
}
