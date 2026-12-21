package com.aiceviri.server

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory
import kotlin.system.exitProcess

fun main() {
    val log = LoggerFactory.getLogger("ai-ceviri")
    val config = ServerConfig.fromEnv()
    val problems = config.validate()
    if (problems.isNotEmpty()) {
        problems.forEach { log.error("Ayar hatası: $it") }
        log.error("Ortam değişkenleri için docs/SUNUCU.md dosyasına bakın.")
        exitProcess(1)
    }
    val store: Store = if (config.databaseUrl.isNotBlank()) {
        JdbcStore.connect(config.databaseUrl, config.databaseUser, config.databasePassword)
    } else {
        log.warn("DATABASE_URL tanımlı değil: veriler bellekte tutuluyor ve yeniden başlatınca silinir (yalnızca deneme için).")
        InMemoryStore()
    }
    val deps = ServerDeps(config, store, HttpUpstream(config.upstreamBaseUrl, config.upstreamApiKey))
    log.info("AI Çeviri sunucusu :${config.port} portunda başlıyor (servis: ${config.upstreamBaseUrl})")
    embeddedServer(Netty, port = config.port, host = "0.0.0.0") {
        aiCeviriModule(deps)
    }.start(wait = true)
}
