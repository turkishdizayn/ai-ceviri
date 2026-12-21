package com.aiceviri.server

import com.aiceviri.core.openai.ModelCatalog
import com.aiceviri.core.util.Json
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

class ServerDeps(
    val config: ServerConfig,
    val store: Store,
    val upstream: Upstream,
    val clock: () -> Long = System::currentTimeMillis,
) {
    val tokens = TokenService(config.tokenSecret, clock)
    val accounts = Accounts(store, config, clock)
    val limiter = RateLimiter(config.requestsPerMinute, clock)
    val upstreamIsOpenAi = ModelCatalog.isOpenAi(config.upstreamBaseUrl)
}

private val log = LoggerFactory.getLogger("ai-ceviri")

/** OpenAI uyumlu hata gövdesi: uygulama "error.message"ı kullanıcıya olduğu gibi gösterir. */
fun errorJson(message: String): String = Json.stringify(mapOf("error" to mapOf("message" to message)))

private suspend fun ApplicationCall.json(status: HttpStatusCode, body: Any?) =
    respondText(Json.stringify(body), ContentType.Application.Json, status)

private suspend fun ApplicationCall.fail(status: HttpStatusCode, message: String) =
    respondText(errorJson(message), ContentType.Application.Json, status)

private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

fun Application.aiCeviriModule(deps: ServerDeps) {
    val accounts = deps.accounts

    install(StatusPages) {
        exception<Throwable> { call, cause ->
            // Konuşma içeriği asla günlüğe yazılmaz; yalnızca hata türü
            log.error("İstek hatası: ${cause::class.simpleName}: ${cause.message?.take(200)}")
            call.respondText(errorJson("Sunucu hatası, lütfen tekrar deneyin."), ContentType.Application.Json, HttpStatusCode.InternalServerError)
        }
    }

    /** Bearer jetonundan kullanıcıyı bulur; geçersizse 401 döndürüp null verir. */
    suspend fun ApplicationCall.authUser(): User? {
        val header = request.headers["Authorization"].orEmpty()
        val token = header.removePrefix("Bearer ").trim()
        val userId = deps.tokens.verify(token)
        val user = userId?.let { io { deps.store.findUser(it) } }
        if (user == null) {
            fail(HttpStatusCode.Unauthorized, "Oturum geçersiz. Uygulamayı yeniden başlatın.")
            return null
        }
        if (!deps.limiter.allow(user.id)) {
            fail(HttpStatusCode.TooManyRequests, "Çok fazla istek. Lütfen biraz bekleyin.")
            return null
        }
        return user
    }

    suspend fun ApplicationCall.authAdmin(): Boolean {
        val given = request.headers["X-Admin-Token"].orEmpty()
        if (deps.config.adminToken.isBlank() || !secureEquals(given, deps.config.adminToken)) {
            fail(HttpStatusCode.Unauthorized, "Yetkisiz")
            return false
        }
        return true
    }

    suspend fun ApplicationCall.readJson(): Map<String, Any?>? =
        runCatching { Json.parseObject(receiveText()) }.getOrNull()
            ?: run { fail(HttpStatusCode.BadRequest, "Geçersiz JSON"); null }

    suspend fun ApplicationCall.relay(response: UpstreamResponse) {
        val type = response.contentType?.let { runCatching { ContentType.parse(it) }.getOrNull() }
            ?: ContentType.Application.OctetStream
        respondBytes(response.body, type, HttpStatusCode.fromValue(response.status))
    }

    fun meJson(user: User): Map<String, Any?> = mapOf(
        "userId" to user.id,
        "plan" to if (accounts.isPremium(user)) "premium" else "free",
        "premiumUntil" to user.premiumUntil,
        "limitSecondsToday" to accounts.dailyLimit(user),
        "usedSecondsToday" to accounts.usedToday(user),
        "remainingSecondsToday" to accounts.remainingToday(user),
    )

    routing {
        get("/health") { call.respondText("ok") }

        // ---------------- Uygulama: hesap ----------------

        post("/api/v1/devices") {
            val body = call.readJson() ?: return@post
            val deviceId = (body["deviceId"] as? String)?.trim().orEmpty()
            if (deviceId.length !in 8..128 || !deviceId.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                return@post call.fail(HttpStatusCode.BadRequest, "Geçersiz cihaz kimliği")
            }
            val user = io { accounts.register(deviceId) }
            call.json(HttpStatusCode.OK, meJson(user) + ("token" to deps.tokens.issue(user.id)))
        }

        get("/api/v1/me") {
            val user = call.authUser() ?: return@get
            call.json(HttpStatusCode.OK, io { meJson(user) })
        }

        post("/api/v1/codes/redeem") {
            val user = call.authUser() ?: return@post
            val body = call.readJson() ?: return@post
            val code = (body["code"] as? String).orEmpty()
            when (val r = io { accounts.redeem(user, code) }) {
                is RedeemResult.Ok -> call.json(HttpStatusCode.OK, io { meJson(r.user) })
                RedeemResult.NotFound -> call.fail(HttpStatusCode.NotFound, "Kod bulunamadı. Kartdaki kodu kontrol edin.")
                RedeemResult.AlreadyUsed -> call.fail(HttpStatusCode.Conflict, "Bu kod daha önce kullanılmış.")
            }
        }

        // ---------------- Uygulama: yapay zekâ (OpenAI uyumlu) ----------------
        // Uygulama "Servis adresi"ni bu sunucuya, "API anahtarı"nı jetona ayarlar; başka değişiklik gerekmez.

        post("/v1/audio/transcriptions") {
            val user = call.authUser() ?: return@post
            val remaining = io { accounts.remainingToday(user) }
            if (remaining <= 0) {
                return@post call.fail(
                    HttpStatusCode.TooManyRequests,
                    if (accounts.isPremium(user)) "Bugünkü kullanım sınırına ulaştınız. Yarın tekrar deneyin."
                    else "Bugünkü ücretsiz süreniz doldu. Premium kod ile sınırsız gibi kullanın ya da yarın tekrar deneyin.",
                )
            }
            val contentType = call.request.headers["Content-Type"].orEmpty()
            var body = call.receive<ByteArray>()
            val model = MultipartModel.read(body)
            val upgraded = model?.let { m ->
                if (deps.upstreamIsOpenAi) ModelCatalog.sttRetirement(m)?.replacement ?: m else m
            }
            if (upgraded == null || upgraded !in deps.config.allowedModels) {
                return@post call.fail(HttpStatusCode.Forbidden, "Bu model bu sunucuda kullanılamıyor: ${model ?: "-"}")
            }
            if (upgraded != model) body = MultipartModel.replace(body, model!!, upgraded)
            val seconds = AudioDuration.billableSeconds(body)
            val response = deps.upstream.post("/audio/transcriptions", contentType, body)
            if (response.status in 200..299) io { accounts.charge(user, seconds) }
            call.relay(response)
        }

        post("/v1/chat/completions") {
            val user = call.authUser() ?: return@post
            if (io { accounts.remainingToday(user) } <= 0) {
                return@post call.fail(HttpStatusCode.TooManyRequests, "Bugünkü kullanım süreniz doldu.")
            }
            val raw = call.receiveText()
            @Suppress("UNCHECKED_CAST")
            val obj = runCatching { Json.parseObject(raw) as MutableMap<String, Any?> }.getOrNull()
                ?: return@post call.fail(HttpStatusCode.BadRequest, "Geçersiz JSON")
            val model = obj["model"] as? String
            val upgraded = model?.let { m ->
                if (deps.upstreamIsOpenAi) ModelCatalog.translateRetirement(m)?.replacement ?: m else m
            }
            if (upgraded == null || upgraded !in deps.config.allowedModels) {
                return@post call.fail(HttpStatusCode.Forbidden, "Bu model bu sunucuda kullanılamıyor: ${model ?: "-"}")
            }
            obj["model"] = upgraded
            // Kullanıcıyı servis tarafında ayırt etmek (kötüye kullanım takibi) için kimliksiz etiket
            obj["user"] = user.id
            val response = deps.upstream.post(
                "/chat/completions", "application/json; charset=utf-8", Json.stringify(obj).toByteArray(Charsets.UTF_8),
            )
            call.relay(response)
        }

        post("/v1/audio/speech") {
            val user = call.authUser() ?: return@post
            val raw = call.receiveText()
            val model = runCatching { Json.parseObject(raw)["model"] as? String }.getOrNull()
            if (model == null || model !in deps.config.allowedModels) {
                // Uygulama bu durumda telefonun kendi sesine geçer
                return@post call.fail(HttpStatusCode.Forbidden, "Bu ses modeli bu sunucuda kullanılamıyor: ${model ?: "-"}")
            }
            val response = deps.upstream.post("/audio/speech", "application/json; charset=utf-8", raw.toByteArray(Charsets.UTF_8))
            call.relay(response)
        }

        // ---------------- Yönetim (satıcılar, kodlar, raporlar) ----------------

        post("/admin/v1/sellers") {
            if (!call.authAdmin()) return@post
            val body = call.readJson() ?: return@post
            val name = (body["name"] as? String)?.trim().orEmpty()
            if (name.isEmpty() || name.length > 200) return@post call.fail(HttpStatusCode.BadRequest, "Satıcı adı gerekli")
            val seller = io { accounts.createSeller(name) }
            call.json(HttpStatusCode.Created, mapOf("id" to seller.id, "name" to seller.name, "createdAt" to seller.createdAt))
        }

        get("/admin/v1/sellers") {
            if (!call.authAdmin()) return@get
            val sellers = io { deps.store.listSellers() }
            call.json(HttpStatusCode.OK, sellers.map { mapOf("id" to it.id, "name" to it.name, "createdAt" to it.createdAt) })
        }

        post("/admin/v1/sellers/{id}/codes") {
            if (!call.authAdmin()) return@post
            val sellerId = call.parameters["id"].orEmpty()
            val body = call.readJson() ?: return@post
            val count = (body["count"] as? Number)?.toInt() ?: 0
            val days = (body["premiumDays"] as? Number)?.toInt() ?: 365
            val result = try {
                io { accounts.createBatch(sellerId, count, days) }
            } catch (e: IllegalArgumentException) {
                return@post call.fail(HttpStatusCode.BadRequest, e.message ?: "Geçersiz istek")
            }
            call.json(HttpStatusCode.Created, mapOf("batchId" to result.first, "premiumDays" to days, "codes" to result.second))
        }

        get("/admin/v1/sellers/{id}/report") {
            if (!call.authAdmin()) return@get
            val sellerId = call.parameters["id"].orEmpty()
            if (io { deps.store.findSeller(sellerId) } == null) return@get call.fail(HttpStatusCode.NotFound, "Satıcı bulunamadı")
            val r = io { deps.store.sellerReport(sellerId) }
            call.json(
                HttpStatusCode.OK,
                mapOf(
                    "sellerId" to r.sellerId,
                    "codesIssued" to r.codesIssued,
                    "codesRedeemed" to r.codesRedeemed,
                    "users" to r.users,
                    "usageMinutes" to r.usageSeconds / 60,
                ),
            )
        }
    }
}
