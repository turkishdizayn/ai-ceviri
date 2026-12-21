package com.aiceviri.server

import com.aiceviri.core.audio.AudioClip
import com.aiceviri.core.audio.WavEncoder
import com.aiceviri.core.openai.MultipartBuilder
import com.aiceviri.core.util.Json
import com.aiceviri.core.util.path
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerApiTest {

    private val adminToken = "admin-".repeat(5)

    private class FakeUpstream : Upstream {
        data class Call(val path: String, val contentType: String, val body: ByteArray)
        val calls = mutableListOf<Call>()
        var status = 200
        override suspend fun post(path: String, contentType: String, body: ByteArray): UpstreamResponse {
            calls += Call(path, contentType, body)
            val reply = when (path) {
                "/audio/transcriptions" -> """{"text":"Merhaba"}"""
                "/chat/completions" -> """{"choices":[{"message":{"content":"Hello"}}]}"""
                else -> "AUDIO"
            }
            return UpstreamResponse(status, if (path == "/audio/speech") "audio/mpeg" else "application/json", reply.toByteArray())
        }
    }

    private fun withServer(
        config: ServerConfig = ServerConfig(
            upstreamApiKey = "sk-server", tokenSecret = "s".repeat(40), adminToken = adminToken,
            freeSecondsPerDay = 5, premiumSecondsPerDay = 3600,
        ),
        block: suspend ApplicationTestBuilder.(FakeUpstream, ServerDeps) -> Unit,
    ) {
        val upstream = FakeUpstream()
        val deps = ServerDeps(config, InMemoryStore(), upstream)
        testApplication {
            application { aiCeviriModule(deps) }
            block(upstream, deps)
        }
    }

    private suspend fun ApplicationTestBuilder.register(device: String = "device-12345"): String {
        val r = client.post("/api/v1/devices") { setBody("""{"deviceId":"$device"}""") }
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        return Json.parse(r.bodyAsText()).path("token") as String
    }

    private fun wavMultipart(seconds: Int, model: String = "gpt-transcribe"): Pair<ByteArray, String> {
        val b = MultipartBuilder().field("model", model)
            .file("file", "speech.wav", "audio/wav", WavEncoder.encode(AudioClip(ShortArray(16_000 * seconds), 16_000)))
        return b.build() to b.contentType
    }

    private suspend fun ApplicationTestBuilder.transcribe(token: String, seconds: Int, model: String = "gpt-transcribe"): HttpResponse {
        val (body, type) = wavMultipart(seconds, model)
        return client.post("/v1/audio/transcriptions") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.parse(type))
            setBody(body)
        }
    }

    private fun errorMessage(text: String) = Json.parse(text).path("error", "message") as String

    @Test
    fun healthAndRegistration() = withServer { _, _ ->
        assertEquals("ok", client.get("/health").bodyAsText())
        val r = client.post("/api/v1/devices") { setBody("""{"deviceId":"device-12345"}""") }
        val me = Json.parse(r.bodyAsText())
        assertEquals("free", me.path("plan"))
        assertEquals(5L, me.path("limitSecondsToday"))
        assertTrue((me.path("token") as String).startsWith("u1."))
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/devices") { setBody("""{"deviceId":"x"}""") }.status)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/devices") { setBody("bozuk") }.status)
    }

    @Test
    fun proxyRequiresValidToken() = withServer { upstream, _ ->
        assertEquals(HttpStatusCode.Unauthorized, client.post("/v1/chat/completions") { setBody("{}") }.status)
        val r = client.post("/v1/chat/completions") {
            header(HttpHeaders.Authorization, "Bearer u1.sahte.9999999999.imza")
            setBody("""{"model":"gpt-6-luna"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, r.status)
        assertTrue(upstream.calls.isEmpty())
    }

    @Test
    fun transcriptionIsForwardedAndChargedUntilQuotaRunsOut() = withServer { upstream, _ ->
        val token = register()
        val r = transcribe(token, 3)
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("""{"text":"Merhaba"}""", r.bodyAsText())
        assertEquals("/audio/transcriptions", upstream.calls.single().path)
        assertTrue(upstream.calls.single().contentType.startsWith("multipart/form-data"))

        val me = Json.parse(client.get("/api/v1/me") { header(HttpHeaders.Authorization, "Bearer $token") }.bodyAsText())
        assertEquals(3L, me.path("usedSecondsToday"))
        assertEquals(2L, me.path("remainingSecondsToday"))

        assertEquals(HttpStatusCode.OK, transcribe(token, 3).status) // 6 sn, sınır aşıldı
        val blocked = transcribe(token, 1)
        assertEquals(HttpStatusCode.TooManyRequests, blocked.status)
        assertTrue(errorMessage(blocked.bodyAsText()).contains("ücretsiz süreniz doldu"))
        assertEquals(2, upstream.calls.size, "sınır aşılınca servise gidilmez")
    }

    @Test
    fun failedUpstreamCallsAreNotCharged() = withServer { upstream, _ ->
        val token = register()
        upstream.status = 500
        assertEquals(HttpStatusCode.InternalServerError, transcribe(token, 3).status)
        val me = Json.parse(client.get("/api/v1/me") { header(HttpHeaders.Authorization, "Bearer $token") }.bodyAsText())
        assertEquals(0L, me.path("usedSecondsToday"))
    }

    @Test
    fun retiredModelsAreUpgradedAndUnknownModelsRejected() = withServer { upstream, _ ->
        val token = register()
        // Eski STT modeli → gpt-transcribe
        assertEquals(HttpStatusCode.OK, transcribe(token, 1, model = "gpt-4o-transcribe").status)
        assertEquals("gpt-transcribe", MultipartModel.read(upstream.calls.last().body))

        // Eski çeviri modeli → gpt-6-luna; kullanıcı etiketi eklenir
        val chat = client.post("/v1/chat/completions") {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody("""{"model":"gpt-4o-mini","messages":[{"role":"user","content":"Merhaba"}]}""")
        }
        assertEquals(HttpStatusCode.OK, chat.status)
        val sent = Json.parse(String(upstream.calls.last().body))
        assertEquals("gpt-6-luna", sent.path("model"))
        assertEquals("Merhaba", sent.path("messages", 0, "content"))
        assertTrue((sent.path("user") as String).startsWith("usr_"))

        // İzin verilmeyen (pahalı) model reddedilir
        val callsBefore = upstream.calls.size
        val expensive = client.post("/v1/chat/completions") {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody("""{"model":"gpt-6.2-sol","messages":[]}""")
        }
        assertEquals(HttpStatusCode.Forbidden, expensive.status)
        val oldTts = client.post("/v1/audio/speech") {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody("""{"model":"gpt-4o-mini-tts","input":"hi","voice":"alloy"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, oldTts.status)
        assertEquals(callsBefore, upstream.calls.size)
    }

    @Test
    fun speechIsRelayedWithContentType() = withServer(
        ServerConfig(
            upstreamApiKey = "k", tokenSecret = "s".repeat(40), adminToken = adminToken,
            allowedModels = setOf("tts-1"),
        )
    ) { _, _ ->
        val token = register()
        val r = client.post("/v1/audio/speech") {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody("""{"model":"tts-1","input":"hi","voice":"alloy"}""")
        }
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("audio/mpeg", r.headers[HttpHeaders.ContentType])
        assertEquals("AUDIO", String(r.readRawBytes()))
    }

    @Test
    fun adminCreatesSellerCodesAndReports() = withServer { _, _ ->
        assertEquals(HttpStatusCode.Unauthorized, client.post("/admin/v1/sellers") { setBody("""{"name":"X"}""") }.status)
        assertEquals(
            HttpStatusCode.Unauthorized,
            client.post("/admin/v1/sellers") { header("X-Admin-Token", "yanlis"); setBody("""{"name":"X"}""") }.status,
        )

        val seller = Json.parse(
            client.post("/admin/v1/sellers") { header("X-Admin-Token", adminToken); setBody("""{"name":"Teknolife"}""") }.bodyAsText()
        )
        val sellerId = seller.path("id") as String
        val batch = client.post("/admin/v1/sellers/$sellerId/codes") {
            header("X-Admin-Token", adminToken)
            setBody("""{"count":2,"premiumDays":365}""")
        }
        assertEquals(HttpStatusCode.Created, batch.status)
        @Suppress("UNCHECKED_CAST")
        val codes = Json.parse(batch.bodyAsText()).path("codes") as List<String>
        assertEquals(2, codes.size)

        val bad = client.post("/admin/v1/sellers/$sellerId/codes") { header("X-Admin-Token", adminToken); setBody("""{"count":0}""") }
        assertEquals(HttpStatusCode.BadRequest, bad.status)

        // Kullanıcı kodu kullanır → premium
        val token = register()
        val redeem = client.post("/api/v1/codes/redeem") {
            header(HttpHeaders.Authorization, "Bearer $token")
            setBody("""{"code":"${codes[0].lowercase()}"}""")
        }
        assertEquals(HttpStatusCode.OK, redeem.status, redeem.bodyAsText())
        assertEquals("premium", Json.parse(redeem.bodyAsText()).path("plan"))
        assertEquals(3600L, Json.parse(redeem.bodyAsText()).path("limitSecondsToday"))

        val other = register("device-67890")
        val reuse = client.post("/api/v1/codes/redeem") {
            header(HttpHeaders.Authorization, "Bearer $other")
            setBody("""{"code":"${codes[0]}"}""")
        }
        assertEquals(HttpStatusCode.Conflict, reuse.status)
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/api/v1/codes/redeem") {
                header(HttpHeaders.Authorization, "Bearer $other"); setBody("""{"code":"ACV-AAAA-BBBB-CCCC"}""")
            }.status,
        )

        transcribe(token, 120)
        val report = Json.parse(
            client.get("/admin/v1/sellers/$sellerId/report") { header("X-Admin-Token", adminToken) }.bodyAsText()
        )
        assertEquals(2L, report.path("codesIssued"))
        assertEquals(1L, report.path("codesRedeemed"))
        assertEquals(1L, report.path("users"))
        assertEquals(2L, report.path("usageMinutes"))

        val list = Json.parse(client.get("/admin/v1/sellers") { header("X-Admin-Token", adminToken) }.bodyAsText()) as List<*>
        assertEquals(1, list.size)
    }

    @Test
    fun rateLimitApplies() = withServer(
        ServerConfig(upstreamApiKey = "k", tokenSecret = "s".repeat(40), adminToken = adminToken, requestsPerMinute = 2)
    ) { _, _ ->
        val token = register()
        repeat(2) {
            assertEquals(HttpStatusCode.OK, client.get("/api/v1/me") { header(HttpHeaders.Authorization, "Bearer $token") }.status)
        }
        assertEquals(
            HttpStatusCode.TooManyRequests,
            client.get("/api/v1/me") { header(HttpHeaders.Authorization, "Bearer $token") }.status,
        )
    }
}
