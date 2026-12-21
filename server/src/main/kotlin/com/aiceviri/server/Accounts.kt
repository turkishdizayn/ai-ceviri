package com.aiceviri.server

import java.time.Instant

sealed interface RedeemResult {
    data class Ok(val user: User) : RedeemResult
    data object NotFound : RedeemResult
    data object AlreadyUsed : RedeemResult
}

/** Hesap, plan, kota ve premium kod kuralları. Depolamadan ve HTTP'den bağımsız. */
class Accounts(
    private val store: Store,
    private val config: ServerConfig,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun now(): Long = clock()

    fun today(): String = Instant.ofEpochMilli(clock()).atZone(config.zone).toLocalDate().toString()

    /** Cihaz daha önce kayıtlıysa aynı hesabı döndürür (uygulama yeniden kurulsa bile). */
    fun register(deviceId: String): User {
        store.findUserByDevice(deviceId)?.let { return it }
        val user = User(id = Ids.new("usr"), deviceId = deviceId, createdAt = clock())
        return try {
            store.createUser(user)
            user
        } catch (e: Exception) {
            // Aynı cihazdan eşzamanlı iki kayıt: diğerinin oluşturduğunu kullan
            store.findUserByDevice(deviceId) ?: throw e
        }
    }

    fun isPremium(user: User): Boolean = (user.premiumUntil ?: 0) > clock()

    fun dailyLimit(user: User): Long = if (isPremium(user)) config.premiumSecondsPerDay else config.freeSecondsPerDay

    fun usedToday(user: User): Long = store.usage(user.id, today())

    fun remainingToday(user: User): Long = maxOf(0, dailyLimit(user) - usedToday(user))

    fun charge(user: User, seconds: Long): Long = store.addUsage(user.id, today(), seconds)

    fun redeem(user: User, input: String): RedeemResult {
        val code = CodeGenerator.normalize(input)
        val found = store.findCode(code) ?: return RedeemResult.NotFound
        if (found.redeemedBy != null) {
            return if (found.redeemedBy == user.id) RedeemResult.Ok(user) else RedeemResult.AlreadyUsed
        }
        if (!store.redeemCode(code, user.id, clock())) return RedeemResult.AlreadyUsed
        val start = maxOf(clock(), user.premiumUntil ?: 0)
        val updated = user.copy(
            premiumUntil = start + found.premiumDays * 86_400_000L,
            sellerId = user.sellerId ?: found.sellerId,
        )
        store.updateUser(updated)
        return RedeemResult.Ok(updated)
    }

    // ---- Yönetim ----

    fun createSeller(name: String): Seller {
        val seller = Seller(Ids.new("slr"), name.trim(), clock())
        store.createSeller(seller)
        return seller
    }

    /** Satıcıya bir parti premium kod üretir. */
    fun createBatch(sellerId: String, count: Int, premiumDays: Int): Pair<String, List<String>> {
        require(store.findSeller(sellerId) != null) { "Satıcı bulunamadı" }
        require(count in 1..10_000) { "Adet 1–10000 arasında olmalı" }
        require(premiumDays in 1..3650) { "Gün 1–3650 arasında olmalı" }
        val batchId = Ids.new("bat")
        val codes = generateSequence { CodeGenerator.next() }.distinct()
            .filter { store.findCode(it) == null }
            .take(count)
            .map { PremiumCode(it, sellerId, batchId, premiumDays, clock()) }
            .toList()
        store.insertCodes(codes)
        return batchId to codes.map { it.code }
    }
}
