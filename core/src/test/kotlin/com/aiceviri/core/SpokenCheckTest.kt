package com.aiceviri.core

import com.aiceviri.core.openai.OpenAiTextToSpeech
import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenCheckTest {
    @Test
    fun ignoresCaseAndPunctuation() {
        assertEquals(0, OpenAiTextToSpeech.spokenDistance("Thank you, I'm fine. How are you?", "thank you i'm fine how are you"))
    }

    @Test
    fun countsRepeatedLeadingWord() {
        assertEquals(1, OpenAiTextToSpeech.spokenDistance("Thank you, I'm fine. How are you?", "You? Thank you, I'm fine. How are you?"))
        assertEquals(2, OpenAiTextToSpeech.spokenDistance("Bugün nasılsınız?", "Sure. Okay, bugün nasılsınız?"))
    }

    @Test
    fun readsTranscriptFromResponse() {
        val json = """{"choices":[{"message":{"audio":{"data":"","transcript":"Hello there."}}}]}"""
        assertEquals("Hello there.", OpenAiTextToSpeech.extractChatTranscript(json))
    }
}
