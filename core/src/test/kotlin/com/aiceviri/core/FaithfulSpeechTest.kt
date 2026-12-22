package com.aiceviri.core

import com.aiceviri.core.model.Languages
import com.aiceviri.core.model.Tone
import com.aiceviri.core.openai.HttpResponse
import com.aiceviri.core.openai.HttpTransport
import com.aiceviri.core.openai.OpenAiConfig
import com.aiceviri.core.openai.OpenAiTextToSpeech
import com.aiceviri.core.openai.UnfaithfulSpeechException
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 22 Aralık 2026 kullanıcı videosu: uygulama çeviriyi okumak yerine ona cevap veriyordu. */
class FaithfulSpeechTest {
    private val before = LocalDate.of(2026, 12, 22)
    private val after = LocalDate.of(2027, 1, 6)
    private val urls = mutableListOf<String>()

    private fun tts(day: LocalDate, readerCode: Int = 200, spoken: String = "", base: String = OpenAiConfig.DEFAULT_BASE_URL) =
        OpenAiTextToSpeech({ OpenAiConfig("k", baseUrl = base) }, object : HttpTransport {
            override suspend fun post(url: String, headers: Map<String, String>, body: ByteArray, contentType: String): HttpResponse {
                urls += url.substringAfter("/v1")
                if (url.endsWith("/audio/speech")) return HttpResponse(readerCode, "MP3".toByteArray())
                val data = java.util.Base64.getEncoder().encodeToString(ByteArray(64))
                return HttpResponse(200, """{"choices":[{"message":{"audio":{"data":"$data","transcript":"$spoken"}}}]}""".toByteArray())
            }
        }, { day })

    private fun OpenAiTextToSpeech.say(t: String) = runBlocking { synthesize(t, Languages.ENGLISH, Tone.NATURAL) }

    @Test
    fun repliesFromTheVideoAreRejected() {
        val cases = mapOf(
            "Hi, how are you?" to "I'm doing well, thanks for asking. How are you doing today?",
            "Merhaba, nasılsın?" to "Merhaba! İyiyim, teşekkürler. Sen nasılsın?",
            "You can't speak Turkish well at all." to "I'm here to help in Turkish as best I can.",
            "Evet." to "Hayır.",
        )
        for ((text, reply) in cases) {
            assertFalse(OpenAiTextToSpeech.isFaithful(text, reply), text)
            assertFailsWith<UnfaithfulSpeechException> { tts(after, spoken = reply).say(text) }
        }
    }

    @Test
    fun exactReadingIsAccepted() {
        assertEquals("audio/wav", tts(after, spoken = "Hi! How are you?").say("Hi, how are you?").mimeType)
        assertTrue(OpenAiTextToSpeech.isFaithful("你好，你好吗？", "你好你好吗"))
        assertFalse(OpenAiTextToSpeech.isFaithful("你好吗？", "我很好，谢谢"))
    }

    @Test
    fun missingTranscriptIsNotPlayed() {
        assertFailsWith<UnfaithfulSpeechException> { tts(after, spoken = "").say("Hello") }
    }

    @Test
    fun dedicatedReaderIsUsedUntilShutdown() {
        assertEquals("audio/mpeg", tts(before).say("Hello").mimeType)
        assertEquals(listOf("/audio/speech"), urls)
        urls.clear()
        tts(after, spoken = "Hello").say("Hello")
        assertEquals(listOf("/chat/completions"), urls)
    }

    @Test
    fun rejectedReaderIsNotRetriedEverySentence() {
        val t = tts(before, readerCode = 404, spoken = "Hello")
        t.say("Hello"); t.say("Hello")
        assertEquals(listOf("/audio/speech", "/chat/completions", "/chat/completions"), urls)
    }

    @Test
    fun ownServerDoesNotGetTheOldModel() {
        tts(before, spoken = "Hello", base = "https://api.tercumo.com/v1").say("Hello")
        assertEquals(listOf("/chat/completions"), urls)
    }
}
