package com.aiceviri.core

import com.aiceviri.core.openai.KeyHints
import com.aiceviri.core.openai.KeyHints.Provider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class KeyHintsTest {
    @Test
    fun detectsProviderFromKey() {
        assertEquals(Provider.OPENAI, KeyHints.providerOf("sk-proj-abcdefghijklmnopqrstuvwxyz"))
        assertEquals(Provider.GROQ, KeyHints.providerOf(" gsk_abcdefghijklmnopqrstuvwxyz "))
        assertNull(KeyHints.providerOf("u1.123.456.sig"))
    }

    @Test
    fun findsKeyUrlMismatch() {
        assertEquals(Provider.OPENAI, KeyHints.mismatch("sk-proj-xyz", "https://api.groq.com/openai/v1"))
        assertEquals(Provider.GROQ, KeyHints.mismatch("gsk_xyz", "https://api.openai.com/v1"))
        assertNull(KeyHints.mismatch("sk-proj-xyz", "https://api.openai.com/v1"))
        assertNull(KeyHints.mismatch("sk-proj-xyz", "https://my.server.com/v1"))
    }

    @Test
    fun catchesPasteProblems() {
        assertNotNull(KeyHints.formatProblem("sk-proj abc defghijklmnopqrstuv"))
        assertNotNull(KeyHints.formatProblem("\"sk-proj-abcdefghijklmnopqrstuv\""))
        assertNotNull(KeyHints.formatProblem("sk-123"))
        assertNull(KeyHints.formatProblem("sk-proj-abcdefghijklmnopqrstuvwxyz"))
    }
}
