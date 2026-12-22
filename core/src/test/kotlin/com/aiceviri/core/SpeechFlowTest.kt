package com.aiceviri.core

import com.aiceviri.core.audio.AudioClip
import com.aiceviri.core.model.Language
import com.aiceviri.core.model.LanguagePair
import com.aiceviri.core.model.Languages
import com.aiceviri.core.model.Speaker
import com.aiceviri.core.model.Tone
import com.aiceviri.core.pipeline.AudioOutput
import com.aiceviri.core.pipeline.CloudVoiceTimeoutException
import com.aiceviri.core.pipeline.PipelineConfig
import com.aiceviri.core.pipeline.PipelineEvent
import com.aiceviri.core.pipeline.SpeechToText
import com.aiceviri.core.pipeline.SwitchingTextToSpeech
import com.aiceviri.core.pipeline.SynthesizedAudio
import com.aiceviri.core.pipeline.TextToSpeech
import com.aiceviri.core.pipeline.Transcript
import com.aiceviri.core.pipeline.TranslationPipeline
import com.aiceviri.core.pipeline.TranslationRequest
import com.aiceviri.core.pipeline.TranslationResult
import com.aiceviri.core.pipeline.Translator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SpeechFlowTest {
    private val pair = LanguagePair(Languages.TURKISH, Languages.ENGLISH)
    private val clip = AudioClip(ShortArray(16_000), 16_000)

    private class Stt(val text: String) : SpeechToText {
        override suspend fun transcribe(clip: AudioClip, hint: Language?, prompt: String?, candidates: List<Language>) =
            Transcript(text, hint)
    }

    private class Echo : Translator {
        override suspend fun translate(request: TranslationRequest) =
            TranslationResult(request.source!!, request.pair.otherOf(request.pair.speakerFor(request.source!!)!!), "T:" + request.text)
    }

    private class SlowTts(val waitMs: Long, val tag: String = "cloud") : TextToSpeech {
        var calls = 0
        override suspend fun synthesize(text: String, language: Language, tone: Tone): SynthesizedAudio {
            calls++
            delay(waitMs)
            return SynthesizedAudio(tag.toByteArray(), "audio/wav")
        }
    }

    private class Recorder : AudioOutput {
        val played = mutableListOf<String>()
        override suspend fun play(audio: SynthesizedAudio, target: Speaker) {
            played += String(audio.bytes)
        }
    }

    // ---- 5: bulut sesi gecikirse telefon sesine geç ----

    @Test
    fun slowCloudVoiceFallsBackToDeviceQuickly() = runBlocking<Unit> {
        val fallbacks = mutableListOf<Throwable>()
        val tts = SwitchingTextToSpeech(
            useDevice = { false },
            cloud = SlowTts(60_000),
            device = SlowTts(0, "device"),
            onFallback = { fallbacks += it },
            cloudTimeoutMs = { 200 },
        )
        val started = System.currentTimeMillis()
        val audio = tts.synthesize("Merhaba", Languages.TURKISH, Tone.NATURAL)
        assertEquals("device", String(audio.bytes))
        assertTrue(System.currentTimeMillis() - started < 5_000)
        assertIs<CloudVoiceTimeoutException>(fallbacks.single())
    }

    @Test
    fun fastCloudVoiceIsUsed() = runBlocking<Unit> {
        val tts = SwitchingTextToSpeech({ false }, SlowTts(10), SlowTts(0, "device"), cloudTimeoutMs = { 2_000 })
        assertEquals("cloud", String(tts.synthesize("Hi", Languages.ENGLISH, Tone.NATURAL).bytes))
    }

    @Test
    fun cloudTimeoutIsShortButGrowsWithText() {
        assertTrue(SwitchingTextToSpeech.defaultCloudTimeoutMs("Merhaba") in 5_000..5_500)
        assertTrue(SwitchingTextToSpeech.defaultCloudTimeoutMs("x".repeat(2_000)) <= 10_000)
    }

    // ---- 3: "Yeni" / ekrandan çıkış sonrası bekleyen ses çalmasın ----

    @Test
    fun cancelledSpeechIsNeverPlayed() = runBlocking<Unit> {
        val out = Recorder()
        val pipeline = TranslationPipeline(Stt("Merhaba"), Echo(), SlowTts(300), out)
        val job = async { pipeline.process(clip, Speaker.A, PipelineConfig(pair), {}) }
        delay(100) // çeviri bitti, ses hazırlanıyor
        pipeline.cancelPendingSpeech()
        job.await()
        assertTrue(out.played.isEmpty(), "İptal edilen ses çalındı: ${out.played}")

        // Sonraki konuşmalar normal okunur
        pipeline.process(clip, Speaker.A, PipelineConfig(pair), {})
        assertEquals(1, out.played.size)
    }

    // ---- 6: ses hazırlanırken durum "Çevriliyor" değil ----

    @Test
    fun reportsPreparingSpeechBeforeSpeaking() = runBlocking<Unit> {
        val events = mutableListOf<PipelineEvent>()
        val pipeline = TranslationPipeline(Stt("Merhaba"), Echo(), SlowTts(150), Recorder())
        pipeline.process(clip, Speaker.A, PipelineConfig(pair)) { events += it }
        val names = events.map { it::class.simpleName }
        val translated = names.indexOf("Translated")
        val preparing = names.indexOf("PreparingSpeech")
        val speaking = names.indexOf("Speaking")
        assertTrue(translated in 0 until preparing && preparing < speaking, names.toString())
    }

    // ---- 1: bas-konuş sırasında ses bekler, sonra çalar ----

    @Test
    fun speechWaitsWhileSomeoneIsTalking() = runBlocking<Unit> {
        val talking = MutableStateFlow(true)
        val out = Recorder()
        val pipeline = TranslationPipeline(
            Stt("Merhaba"), Echo(), SlowTts(0), out,
            speechGate = { talking.first { !it } },
        )
        val job = async { pipeline.process(clip, Speaker.A, PipelineConfig(pair), {}) }
        delay(200)
        assertTrue(out.played.isEmpty(), "Konuşurken ses çaldı")
        talking.value = false
        withTimeout(2_000) { job.await() }
        assertEquals(1, out.played.size)
    }
}
