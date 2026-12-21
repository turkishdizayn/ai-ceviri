package com.aiceviri.server

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Kullanıcı jetonları: "u1.<kullanıcıId>.<sonGeçerlilikSn>.<imza>".
 * İmza HMAC-SHA256'dır; jeton sunucuda saklanmaz, her istekte imzası doğrulanır.
 */
class TokenService(secret: String, private val clock: () -> Long = System::currentTimeMillis) {
    private val key = SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256")

    fun issue(userId: String, validDays: Long = 365): String {
        val exp = clock() / 1000 + validDays * 86_400
        val payload = "$userId.$exp"
        return "u1.$payload.${sign(payload)}"
    }

    /** Geçerliyse kullanıcı kimliğini, değilse null döndürür. */
    fun verify(token: String): String? {
        val parts = token.split('.')
        if (parts.size != 4 || parts[0] != "u1") return null
        val (_, userId, expText, sig) = parts
        val exp = expText.toLongOrNull() ?: return null
        if (exp < clock() / 1000) return null
        val expected = sign("$userId.$expText")
        if (!MessageDigest.isEqual(expected.toByteArray(), sig.toByteArray())) return null
        return userId
    }

    private fun sign(payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payload.toByteArray(Charsets.UTF_8)))
    }
}

object Ids {
    private val random = SecureRandom()
    private const val ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"

    fun new(prefix: String, length: Int = 16): String =
        prefix + "_" + (1..length).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
}

/**
 * Premium kodları: "ACV-XXXX-XXXX-XXXX". Karışan harfler (0/O, 1/I/L) kullanılmaz;
 * kullanıcı kutudaki kartı elle yazarken hata yapmasın.
 */
object CodeGenerator {
    private val random = SecureRandom()
    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    fun next(): String = "ACV-" + (1..3).joinToString("-") {
        (1..4).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
    }

    /** Kullanıcının yazdığını standart biçime getirir: boşluk/küçük harf/eksik tire toleransı. */
    fun normalize(input: String): String {
        val raw = input.uppercase().filter { it.isLetterOrDigit() }.removePrefix("ACV")
        if (raw.length != 12) return input.trim().uppercase()
        return "ACV-" + raw.chunked(4).joinToString("-")
    }
}

/** Sabit zamanlı karşılaştırma (yönetici anahtarı için). */
fun secureEquals(a: String, b: String): Boolean =
    MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
