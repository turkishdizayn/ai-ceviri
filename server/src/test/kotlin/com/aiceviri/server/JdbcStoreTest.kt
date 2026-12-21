package com.aiceviri.server

import org.h2.jdbcx.JdbcDataSource
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** PostgreSQL deposunun aynı SQL'i H2 (PostgreSQL modu) üzerinde sınanır. */
class JdbcStoreTest {

    private fun store(): JdbcStore {
        val ds = JdbcDataSource().apply {
            setURL("jdbc:h2:mem:t${System.nanoTime()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
        }
        return JdbcStore(ds)
    }

    @Test
    fun usersSellersCodesAndUsage() {
        val s = store()
        s.createUser(User("usr_1", "device-1", null, null, 10))
        assertEquals("usr_1", s.findUserByDevice("device-1")!!.id)
        assertNull(s.findUser("usr_x"))
        assertTrue(runCatching { s.createUser(User("usr_2", "device-1", null, null, 11)) }.isFailure, "cihaz tekil")

        s.createSeller(Seller("slr_1", "Teknolife", 1))
        s.createSeller(Seller("slr_2", "Başka", 2))
        assertEquals(listOf("slr_1", "slr_2"), s.listSellers().map { it.id })

        s.insertCodes(listOf(
            PremiumCode("ACV-AAAA-AAAA-AAAA", "slr_1", "bat_1", 30, 5),
            PremiumCode("ACV-BBBB-BBBB-BBBB", "slr_1", "bat_1", 30, 5),
        ))
        assertTrue(s.redeemCode("ACV-AAAA-AAAA-AAAA", "usr_1", 100))
        assertFalse(s.redeemCode("ACV-AAAA-AAAA-AAAA", "usr_1", 101), "ikinci kullanım")
        assertFalse(s.redeemCode("ACV-YOK", "usr_1", 101))
        assertEquals("usr_1", s.findCode("ACV-AAAA-AAAA-AAAA")!!.redeemedBy)
        assertEquals(100L, s.findCode("ACV-AAAA-AAAA-AAAA")!!.redeemedAt)

        s.updateUser(s.findUser("usr_1")!!.copy(premiumUntil = 999, sellerId = "slr_1"))
        assertEquals(999L, s.findUser("usr_1")!!.premiumUntil)
        s.updateUser(s.findUser("usr_1")!!.copy(premiumUntil = null))
        assertNull(s.findUser("usr_1")!!.premiumUntil)

        assertEquals(0, s.usage("usr_1", "2026-12-21"))
        assertEquals(30, s.addUsage("usr_1", "2026-12-21", 30))
        assertEquals(75, s.addUsage("usr_1", "2026-12-21", 45))
        assertEquals(10, s.addUsage("usr_1", "2026-12-22", 10))

        assertEquals(SellerReport("slr_1", 2, 1, 1, 85), s.sellerReport("slr_1"))
        assertEquals(SellerReport("slr_2", 0, 0, 0, 0), s.sellerReport("slr_2"))
    }

    @Test
    fun accountsWorkOnJdbcStore() {
        val s = store()
        val accounts = Accounts(s, ServerConfig(freeSecondsPerDay = 60), { 1_766_000_000_000L })
        val seller = accounts.createSeller("X")
        val (_, codes) = accounts.createBatch(seller.id, 5, 30)
        val u = accounts.register("device-12345")
        val r = accounts.redeem(u, codes[2])
        assertTrue(r is RedeemResult.Ok && accounts.isPremium(r.user))
        assertEquals(seller.id, s.findUser(u.id)!!.sellerId)
    }
}
