package com.aiceviri.core

import com.aiceviri.core.openai.ModelCatalog
import com.aiceviri.core.openai.OpenAiConfig
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ModelCatalogTest {

    private val openAi = OpenAiConfig.DEFAULT_BASE_URL

    @Test
    fun retiredOpenAiModelsAreUpgraded() {
        val old = ModelCatalog.Models("gpt-4o-transcribe", "gpt-4o-mini", "gpt-4o-mini-tts", "nova")
        val new = ModelCatalog.upgrade(openAi, old)
        assertEquals(ModelCatalog.Models("gpt-transcribe", "gpt-6-luna", "gpt-audio-1.5", "alloy"), new)
        assertEquals("gpt-transcribe", ModelCatalog.upgrade(openAi, old.copy(stt = "whisper-1")).stt)
        assertEquals("gpt-6-luna", ModelCatalog.upgrade(openAi, old.copy(translate = "gpt-4.1-mini")).translate)
    }

    @Test
    fun currentModelsAndDeviceVoiceAreKept() {
        val current = ModelCatalog.Models("gpt-transcribe", "gpt-6-luna", "", "")
        assertSame(current, ModelCatalog.upgrade(openAi, current))
        val customVoice = ModelCatalog.Models("gpt-transcribe", "gpt-6-luna", "gpt-4o-mini-tts", "marin")
        assertEquals("marin", ModelCatalog.upgrade(openAi, customVoice).voice)
    }

    @Test
    fun otherProvidersAreNotTouched() {
        val groq = ModelCatalog.Models("whisper-large-v3-turbo", "openai/gpt-oss-120b", "", "")
        assertSame(groq, ModelCatalog.upgrade("https://api.groq.com/openai/v1", groq))
        val proxy = ModelCatalog.Models("whisper-1", "gpt-4o-mini", "tts-1", "alloy")
        assertSame(proxy, ModelCatalog.upgrade("https://benim-sunucum.com/v1", proxy))
    }

    @Test
    fun defaultsAreCurrentAndNotScheduledForShutdown() {
        val cfg = OpenAiConfig("k")
        assertNull(ModelCatalog.sttRetirement(cfg.sttModel))
        assertNull(ModelCatalog.translateRetirement(cfg.translateModel))
        assertNull(ModelCatalog.ttsRetirement(cfg.ttsModel))
        assertTrue(ModelCatalog.isNewTranscribe(cfg.sttModel))
        assertTrue(ModelCatalog.isChatAudio(cfg.ttsModel))
        assertEquals("none", cfg.reasoningEffort)
        assertEquals("low", cfg.copy(translateModel = "openai/gpt-oss-120b").reasoningEffort)
        assertNull(cfg.copy(translateModel = "llama-3.3-70b-versatile").reasoningEffort)
    }
}
