package com.aiceviri.server

import java.util.concurrent.ConcurrentHashMap

data class User(
    val id: String,
    val deviceId: String,
    val premiumUntil: Long? = null,
    /** Kullanıcıyı getiren satıcı (ilk kullandığı kodun sahibi). */
    val sellerId: String? = null,
    val createdAt: Long,
)

data class Seller(val id: String, val name: String, val createdAt: Long)

data class PremiumCode(
    val code: String,
    val sellerId: String,
    val batchId: String,
    val premiumDays: Int,
    val createdAt: Long,
    val redeemedBy: String? = null,
    val redeemedAt: Long? = null,
)

data class SellerReport(
    val sellerId: String,
    val codesIssued: Int,
    val codesRedeemed: Int,
    val users: Int,
    val usageSeconds: Long,
)

/**
 * Veri katmanı. Konuşma içeriği (ses, metin, çeviri) HİÇBİR ZAMAN saklanmaz;
 * yalnızca hesap, kod ve günlük kullanım süresi tutulur (KVKK).
 */
interface Store {
    fun findUser(id: String): User?
    fun findUserByDevice(deviceId: String): User?
    fun createUser(user: User)
    fun updateUser(user: User)

    fun createSeller(seller: Seller)
    fun findSeller(id: String): Seller?
    fun listSellers(): List<Seller>

    fun insertCodes(codes: List<PremiumCode>)
    fun findCode(code: String): PremiumCode?
    /** Kod kullanılmamışsa kullanıcıya bağlar ve true döner; kullanılmışsa false (eşzamanlı güvenli). */
    fun redeemCode(code: String, userId: String, at: Long): Boolean

    /** Günlük kullanımı artırır, yeni toplamı döndürür. */
    fun addUsage(userId: String, day: String, seconds: Long): Long
    fun usage(userId: String, day: String): Long

    fun sellerReport(sellerId: String): SellerReport
}

/** Bellekte tutan uygulama: testler ve yerel deneme için. Sunucu yeniden başlayınca veriler silinir. */
class InMemoryStore : Store {
    private val users = ConcurrentHashMap<String, User>()
    private val sellers = ConcurrentHashMap<String, Seller>()
    private val codes = ConcurrentHashMap<String, PremiumCode>()
    private val usage = ConcurrentHashMap<String, Long>()

    override fun findUser(id: String) = users[id]
    override fun findUserByDevice(deviceId: String) = users.values.firstOrNull { it.deviceId == deviceId }
    @Synchronized override fun createUser(user: User) {
        require(findUserByDevice(user.deviceId) == null) { "Cihaz zaten kayıtlı" }
        users[user.id] = user
    }
    override fun updateUser(user: User) { users[user.id] = user }

    override fun createSeller(seller: Seller) { sellers[seller.id] = seller }
    override fun findSeller(id: String) = sellers[id]
    override fun listSellers() = sellers.values.sortedBy { it.createdAt }

    override fun insertCodes(codes: List<PremiumCode>) {
        codes.forEach { require(this.codes.putIfAbsent(it.code, it) == null) { "Kod çakışması" } }
    }
    override fun findCode(code: String) = codes[code]
    @Synchronized override fun redeemCode(code: String, userId: String, at: Long): Boolean {
        val c = codes[code] ?: return false
        if (c.redeemedBy != null) return false
        codes[code] = c.copy(redeemedBy = userId, redeemedAt = at)
        return true
    }

    override fun addUsage(userId: String, day: String, seconds: Long): Long =
        usage.merge("$userId|$day", seconds) { a, b -> a + b }!!
    override fun usage(userId: String, day: String) = usage["$userId|$day"] ?: 0L

    override fun sellerReport(sellerId: String): SellerReport {
        val sellerCodes = codes.values.filter { it.sellerId == sellerId }
        val sellerUsers = users.values.filter { it.sellerId == sellerId }.map { it.id }.toSet()
        val seconds = usage.entries.filter { it.key.substringBefore('|') in sellerUsers }.sumOf { it.value }
        return SellerReport(sellerId, sellerCodes.size, sellerCodes.count { it.redeemedBy != null }, sellerUsers.size, seconds)
    }
}
