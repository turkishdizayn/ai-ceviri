package com.aiceviri.server

import com.aiceviri.core.audio.AudioClip
import com.aiceviri.core.audio.WavEncoder
import com.aiceviri.core.openai.MultipartBuilder
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerLogicTest {

    private var now = 1_766_000_000_000L // Aralık 2025 civarı, sabit saat
    private val clock = { now }
    private val secret = "x".repeat(40)

    @Test
    fun tokensRoundTripAndRejectTamperingAndExpiry() {
        val tokens = TokenService(secret, clock)
        val t = tokens.issue("usr_abc", validDays = 1)
        assertEquals("usr_abc", tokens.verify(t))
        assertNull(tokens.verify(t.replace("usr_abc", "usr_xyz")))
        assertNull(TokenService("y".repeat(40), clock).verify(t), "başka anahtarla imzalanmış")
        assertNull(tokens.verify("çöp"))
        now += 2 * 86_400_000L
        assertNull(tokens.verify(t), "süresi dolmuş")
    }

    @Test
    fun codesAreReadableAndNormalized() {
        val c = CodeGenerator.next()
        assertTrue(Regex("^ACV-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}$").matches(c), c)
        assertTrue(c.none { it in "01IOL" || it.isLowerCase() })
        assertEquals("ACV-ABCD-EFGH-JKMN", CodeGenerator.normalize(" acv abcd efgh jkmn "))
        assertEquals("ACV-ABCD-EFGH-JKMN", CodeGenerator.normalize("ABCDEFGHJKMN"))
        assertNotEquals(CodeGenerator.next(), CodeGenerator.next())
    }

    @Test
    fun audioDurationIsReadFromMultipartWav() {
        val clip = AudioClip(ShortArray(16_000 * 3), 16_000) // 3 sn
        val body = MultipartBuilder().field("model", "gpt-transcribe")
            .file("file", "speech.wav", "audio/wav", WavEncoder.encode(clip)).build()
        assertEquals(3.0, AudioDuration.seconds(body), 0.01)
        assertEquals(3L, AudioDuration.billableSeconds(body))
        assertEquals(1L, AudioDuration.billableSeconds(ByteArray(100)), "en az 1 sn")
    }

    @Test
    fun multipartModelIsReadAndReplacedKeepingBytes() {
        val wav = WavEncoder.encode(AudioClip(shortArrayOf(-1, 2, -32768, 255), 16_000))
        val body = MultipartBuilder(boundary = "B").field("model", "gpt-4o-transcribe").field("language", "tr")
            .file("file", "speech.wav", "audio/wav", wav).build()
        assertEquals("gpt-4o-transcribe", MultipartModel.read(body))
        val replaced = MultipartModel.replace(body, "gpt-4o-transcribe", "gpt-transcribe")
        assertEquals("gpt-transcribe", MultipartModel.read(replaced))
        val expected = MultipartBuilder(boundary = "B").field("model", "gpt-transcribe").field("language", "tr")
            .file("file", "speech.wav", "audio/wav", wav).build()
        assertTrue(expected.contentEquals(replaced), "ses baytları bozulmamalı")
        assertNull(MultipartModel.read("model yok".toByteArray()))
    }

    private fun accounts(store: Store = InMemoryStore()) =
        Accounts(store, ServerConfig(freeSecondsPerDay = 60, premiumSecondsPerDay = 600), clock)

    @Test
    fun registrationIsIdempotentPerDevice() {
        val a = accounts()
        val u1 = a.register("device-12345")
        assertEquals(u1.id, a.register("device-12345").id)
        assertNotEquals(u1.id, a.register("device-67890").id)
    }

    @Test
    fun freeQuotaResetsDaily() {
        val a = accounts()
        val u = a.register("device-12345")
        assertEquals(60, a.remainingToday(u))
        a.charge(u, 45); a.charge(u, 30)
        assertEquals(0, a.remainingToday(u))
        assertEquals(75, a.usedToday(u))
        now += 86_400_000L
        assertEquals(60, a.remainingToday(u), "ertesi gün sıfırlanır")
    }

    @Test
    fun premiumCodeFlow() {
        val store = InMemoryStore()
        val a = accounts(store)
        val seller = a.createSeller("Teknolife")
        val (batch, codes) = a.createBatch(seller.id, 3, premiumDays = 30)
        assertEquals(3, codes.toSet().size)
        assertTrue(batch.startsWith("bat_"))

        val u = a.register("device-12345")
        val ok = a.redeem(u, codes[0].lowercase().replace("-", " "))
        assertIs<RedeemResult.Ok>(ok)
        val premium = ok.user
        assertTrue(a.isPremium(premium))
        assertEquals(seller.id, premium.sellerId)
        assertEquals(600, a.dailyLimit(premium))
        assertEquals(now + 30 * 86_400_000L, premium.premiumUntil)

        // İkinci kod süreyi uzatır
        val extended = (a.redeem(premium, codes[1]) as RedeemResult.Ok).user
        assertEquals(now + 60 * 86_400_000L, extended.premiumUntil)

        // Aynı kodu başkası kullanamaz; sahibi tekrar girerse hata almaz
        val other = a.register("device-67890")
        assertEquals(RedeemResult.AlreadyUsed, a.redeem(other, codes[0]))
        assertIs<RedeemResult.Ok>(a.redeem(extended, codes[0]))
        assertEquals(RedeemResult.NotFound, a.redeem(other, "ACV-ZZZZ-ZZZZ-ZZZZ"))

        a.charge(extended, 120)
        val report = store.sellerReport(seller.id)
        assertEquals(SellerReport(seller.id, 3, 2, 1, 120), report)

        now += 61 * 86_400_000L
        assertFalse(a.isPremium(store.findUser(u.id)!!), "süre bitince ücretsize döner")
    }

    @Test
    fun batchValidation() {
        val a = accounts()
        val s = a.createSeller("X")
        runCatching { a.createBatch("slr_yok", 1, 30) }.let { assertTrue(it.isFailure) }
        runCatching { a.createBatch(s.id, 0, 30) }.let { assertTrue(it.isFailure) }
        runCatching { a.createBatch(s.id, 1, 0) }.let { assertTrue(it.isFailure) }
    }

    @Test
    fun rateLimiterSlidingWindow() {
        val rl = RateLimiter(3, clock)
        repeat(3) { assertTrue(rl.allow("u")) }
        assertFalse(rl.allow("u"))
        assertTrue(rl.allow("başka"))
        now += 60_001
        assertTrue(rl.allow("u"))
    }

    @Test
    fun configFromEnvAndValidation() {
        val cfg = ServerConfig.fromEnv(
            mapOf(
                "PORT" to "9000", "UPSTREAM_API_KEY" to "sk-x", "TOKEN_SECRET" to secret,
                "ADMIN_TOKEN" to "a".repeat(30), "ALLOWED_MODELS" to "gpt-transcribe, gpt-6-luna",
                "FREE_SECONDS_PER_DAY" to "120",
            )
        )
        assertEquals(9000, cfg.port)
        assertEquals(setOf("gpt-transcribe", "gpt-6-luna"), cfg.allowedModels)
        assertEquals(120, cfg.freeSecondsPerDay)
        assertTrue(cfg.validate().isEmpty())
        assertEquals(3, ServerConfig().validate().size)
    }
}
