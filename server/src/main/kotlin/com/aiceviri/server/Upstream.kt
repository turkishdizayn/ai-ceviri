package com.aiceviri.server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

class UpstreamResponse(val status: Int, val contentType: String?, val body: ByteArray)

/** Yapay zekâ servisine (OpenAI uyumlu) giden istekler. Testlerde sahtesi kullanılır. */
interface Upstream {
    /** @param path "/audio/transcriptions" gibi, servis adresinin sonuna eklenir. */
    suspend fun post(path: String, contentType: String, body: ByteArray): UpstreamResponse
}

class HttpUpstream(baseUrl: String, private val apiKey: String) : Upstream {
    private val base = baseUrl.trim().trimEnd('/')
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .version(HttpClient.Version.HTTP_1_1)
        .build()

    override suspend fun post(path: String, contentType: String, body: ByteArray): UpstreamResponse =
        withContext(Dispatchers.IO) {
            val request = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(90))
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", contentType)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
            UpstreamResponse(
                status = response.statusCode(),
                contentType = response.headers().firstValue("content-type").orElse(null),
                body = response.body(),
            )
        }
}

/** Gönderilen WAV sesinin süresi (kota için). */
object AudioDuration {
    /**
     * multipart gövdesindeki WAV dosyasının başlığından süreyi okur.
     * Başlık bulunamazsa 16 kHz, 16 bit, mono varsayılır (uygulamanın gönderdiği biçim).
     */
    fun seconds(body: ByteArray): Double {
        val riff = indexOf(body, "RIFF".toByteArray(), 0)
        if (riff >= 0 && riff + 44 <= body.size && String(body, riff + 8, 4, Charsets.US_ASCII) == "WAVE") {
            val byteRate = int32(body, riff + 28)
            val data = indexOf(body, "data".toByteArray(), riff + 12)
            if (byteRate > 0 && data >= 0 && data + 8 <= body.size) {
                val declared = int32(body, data + 4).toLong() and 0xFFFFFFFFL
                val available = (body.size - data - 8).toLong()
                return minOf(declared, available).toDouble() / byteRate
            }
        }
        return body.size / 32_000.0
    }

    /** Ücretlendirilecek tam saniye (en az 1). */
    fun billableSeconds(body: ByteArray): Long = maxOf(1L, kotlin.math.ceil(seconds(body)).toLong())

    private fun int32(b: ByteArray, at: Int) =
        (b[at].toInt() and 0xFF) or (b[at + 1].toInt() and 0xFF shl 8) or
            (b[at + 2].toInt() and 0xFF shl 16) or (b[at + 3].toInt() and 0xFF shl 24)

    private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        outer@ for (i in from..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
}

/** Kullanıcı başına dakikalık istek sınırı (kayan pencere, bellekte). */
class RateLimiter(private val perMinute: Int, private val clock: () -> Long) {
    private val windows = ConcurrentHashMap<String, ArrayDeque<Long>>()

    fun allow(key: String): Boolean {
        val now = clock()
        val q = windows.computeIfAbsent(key) { ArrayDeque() }
        synchronized(q) {
            while (q.isNotEmpty() && q.first() <= now - 60_000) q.removeFirst()
            if (q.size >= perMinute) return false
            q.addLast(now)
            return true
        }
    }
}
