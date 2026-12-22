package com.aiceviri.core

import com.aiceviri.core.account.AccountInfo
import com.aiceviri.core.evo.EvoAction
import com.aiceviri.core.evo.EvoMood
import com.aiceviri.core.evo.EvoScript
import com.aiceviri.core.model.ApiHttpException
import com.aiceviri.core.model.ApiKeyMissingException
import com.aiceviri.core.model.NetworkException
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EvoAndAccountTest {

    @Test
    fun greetingsFollowTimeOfDay() {
        assertTrue(EvoScript.greeting(8).text.startsWith("Günaydın"))
        assertTrue(EvoScript.greeting(14).text.startsWith("Merhaba"))
        assertTrue(EvoScript.greeting(20).text.startsWith("İyi akşamlar"))
        assertTrue(EvoScript.greeting(3).text.startsWith("Geç oldu"))
        assertTrue(EvoScript.greeting(9, "Yusuf").text.startsWith("Günaydın, Yusuf!"))
    }

    @Test
    fun linesStayShort() {
        val all = EvoScript.welcome() + listOf(
            EvoScript.greeting(10), EvoScript.headset("P-Q16"), EvoScript.headset(null), EvoScript.notUnderstood(),
            EvoScript.noMicSignal(true), EvoScript.noMicSignal(false), EvoScript.cloudVoiceFallback(),
            EvoScript.premiumActivated(365),
        ) + listOf("FACE_TO_FACE", "HEADSET", "LISTEN", "PHOTO", "RECORDS", "?").map { EvoScript.emptyConversation(it, "Türkçe", "English") }
        for (line in all) {
            val sentences = line.text.split(Regex("[.!?]+\\s")).count { it.isNotBlank() }
            assertTrue(sentences <= 2, "En fazla iki cümle: ${line.text}")
            assertTrue(line.text.length <= 120, "Kısa olmalı: ${line.text}")
        }
    }

    @Test
    fun errorsBecomeOneActionEach() {
        assertEquals(EvoAction.OPEN_SETTINGS, EvoScript.forError(ApiKeyMissingException()).action)
        assertEquals(EvoAction.RETRY, EvoScript.forError(NetworkException(RuntimeException())).action)
        assertEquals(EvoAction.OPEN_SETTINGS, EvoScript.forError(ApiHttpException(401, "")).action)
        val quota = EvoScript.forError(ApiHttpException(429, """{"error":{"message":"Bugünkü ücretsiz süreniz doldu."}}"""))
        assertEquals("Bugünkü ücretsiz süreniz doldu.", quota.text)
        assertEquals(EvoAction.ENTER_CODE, quota.action)
        assertEquals(EvoAction.RETRY, EvoScript.forError(ApiHttpException(429, "rate")).action)
        assertEquals(EvoMood.WORRIED, EvoScript.forError(ApiHttpException(503, "")).mood)
        assertTrue(EvoScript.forError(ApiHttpException(404, "")).text.contains("404"))
    }

    @Test
    fun quotaWarnings() {
        assertNull(EvoScript.quotaLow(600))
        assertEquals(EvoAction.ENTER_CODE, EvoScript.quotaLow(30)!!.action)
        assertEquals(EvoMood.WORRIED, EvoScript.quotaLow(0)!!.mood)
    }

    @Test
    fun accountParsing() {
        val a = AccountInfo.parse(
            """{"userId":"usr_1","plan":"premium","premiumUntil":172800000,"limitSecondsToday":14400,
               "usedSecondsToday":120,"remainingSecondsToday":14280,"token":"u1.x.y.z"}"""
        )
        assertTrue(a.premium)
        assertEquals(238, a.remainingMinutes)
        assertEquals("u1.x.y.z", a.token)
        assertEquals(2, a.premiumDaysLeft(0))
        assertEquals(1, a.premiumDaysLeft(86_400_000L + 1))
        val free = AccountInfo.parse("""{"userId":"usr_2","plan":"free","premiumUntil":null,"limitSecondsToday":300,"usedSecondsToday":0,"remainingSecondsToday":300}""")
        assertTrue(!free.premium); assertNull(free.premiumUntil); assertNull(free.token)
        assertEquals(0, free.premiumDaysLeft(0))
    }

    @Test
    fun serverUrlNormalization() {
        assertEquals("https://api.tercumo.com", AccountInfo.normalizeServerUrl("api.tercumo.com/"))
        assertEquals("https://api.tercumo.com", AccountInfo.normalizeServerUrl(" https://api.tercumo.com/v1 "))
        assertEquals("http://192.168.1.20:8080", AccountInfo.normalizeServerUrl("http://192.168.1.20:8080"))
        assertNull(AccountInfo.normalizeServerUrl("http://api.tercumo.com"), "internette http kabul edilmez")
        assertNull(AccountInfo.normalizeServerUrl(""))
        assertNull(AccountInfo.normalizeServerUrl("sadecekelime"))
    }
}
