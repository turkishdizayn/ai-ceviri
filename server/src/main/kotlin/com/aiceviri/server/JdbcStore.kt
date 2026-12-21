package com.aiceviri.server

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import javax.sql.DataSource

/**
 * PostgreSQL'de tutan uygulama. Standart SQL kullanır; testlerde H2 ile çalışır.
 * Tablolar yoksa açılışta oluşturulur.
 */
class JdbcStore(private val ds: DataSource) : Store {

    init {
        tx { c ->
            c.createStatement().use { st ->
                st.execute(
                    """CREATE TABLE IF NOT EXISTS sellers (
                        id VARCHAR(64) PRIMARY KEY,
                        name VARCHAR(200) NOT NULL,
                        created_at BIGINT NOT NULL)"""
                )
                st.execute(
                    """CREATE TABLE IF NOT EXISTS users (
                        id VARCHAR(64) PRIMARY KEY,
                        device_id VARCHAR(128) NOT NULL UNIQUE,
                        premium_until BIGINT,
                        seller_id VARCHAR(64),
                        created_at BIGINT NOT NULL)"""
                )
                st.execute(
                    """CREATE TABLE IF NOT EXISTS premium_codes (
                        code VARCHAR(32) PRIMARY KEY,
                        seller_id VARCHAR(64) NOT NULL,
                        batch_id VARCHAR(64) NOT NULL,
                        premium_days INT NOT NULL,
                        created_at BIGINT NOT NULL,
                        redeemed_by VARCHAR(64),
                        redeemed_at BIGINT)"""
                )
                st.execute(
                    """CREATE TABLE IF NOT EXISTS usage_daily (
                        user_id VARCHAR(64) NOT NULL,
                        usage_day VARCHAR(10) NOT NULL,
                        seconds BIGINT NOT NULL,
                        PRIMARY KEY (user_id, usage_day))"""
                )
                st.execute("CREATE INDEX IF NOT EXISTS idx_codes_seller ON premium_codes (seller_id)")
                st.execute("CREATE INDEX IF NOT EXISTS idx_users_seller ON users (seller_id)")
            }
        }
    }

    private fun <T> tx(block: (Connection) -> T): T = ds.connection.use { c ->
        c.autoCommit = false
        try {
            block(c).also { c.commit() }
        } catch (e: Exception) {
            c.rollback()
            throw e
        }
    }

    private fun java.sql.PreparedStatement.setLongOrNull(i: Int, v: Long?) {
        if (v == null) setNull(i, java.sql.Types.BIGINT) else setLong(i, v)
    }

    private fun ResultSet.longOrNull(col: String): Long? = getLong(col).let { if (wasNull()) null else it }

    private fun ResultSet.toUser() = User(
        id = getString("id"),
        deviceId = getString("device_id"),
        premiumUntil = longOrNull("premium_until"),
        sellerId = getString("seller_id"),
        createdAt = getLong("created_at"),
    )

    private fun ResultSet.toCode() = PremiumCode(
        code = getString("code"),
        sellerId = getString("seller_id"),
        batchId = getString("batch_id"),
        premiumDays = getInt("premium_days"),
        createdAt = getLong("created_at"),
        redeemedBy = getString("redeemed_by"),
        redeemedAt = longOrNull("redeemed_at"),
    )

    private fun <T> queryOne(sql: String, vararg args: Any?, map: (ResultSet) -> T): T? = tx { c ->
        c.prepareStatement(sql).use { ps ->
            args.forEachIndexed { i, a -> ps.setObject(i + 1, a) }
            ps.executeQuery().use { rs -> if (rs.next()) map(rs) else null }
        }
    }

    override fun findUser(id: String) = queryOne("SELECT * FROM users WHERE id = ?", id) { it.toUser() }
    override fun findUserByDevice(deviceId: String) =
        queryOne("SELECT * FROM users WHERE device_id = ?", deviceId) { it.toUser() }

    override fun createUser(user: User) = tx { c ->
        c.prepareStatement("INSERT INTO users (id, device_id, premium_until, seller_id, created_at) VALUES (?, ?, ?, ?, ?)").use { ps ->
            ps.setString(1, user.id); ps.setString(2, user.deviceId)
            ps.setLongOrNull(3, user.premiumUntil); ps.setString(4, user.sellerId); ps.setLong(5, user.createdAt)
            ps.executeUpdate()
        }
        Unit
    }

    override fun updateUser(user: User) = tx { c ->
        c.prepareStatement("UPDATE users SET premium_until = ?, seller_id = ? WHERE id = ?").use { ps ->
            ps.setLongOrNull(1, user.premiumUntil); ps.setString(2, user.sellerId); ps.setString(3, user.id)
            ps.executeUpdate()
        }
        Unit
    }

    override fun createSeller(seller: Seller) = tx { c ->
        c.prepareStatement("INSERT INTO sellers (id, name, created_at) VALUES (?, ?, ?)").use { ps ->
            ps.setString(1, seller.id); ps.setString(2, seller.name); ps.setLong(3, seller.createdAt)
            ps.executeUpdate()
        }
        Unit
    }

    override fun findSeller(id: String) = queryOne("SELECT * FROM sellers WHERE id = ?", id) {
        Seller(it.getString("id"), it.getString("name"), it.getLong("created_at"))
    }

    override fun listSellers(): List<Seller> = tx { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT * FROM sellers ORDER BY created_at").use { rs ->
                buildList { while (rs.next()) add(Seller(rs.getString("id"), rs.getString("name"), rs.getLong("created_at"))) }
            }
        }
    }

    override fun insertCodes(codes: List<PremiumCode>) = tx { c ->
        c.prepareStatement(
            "INSERT INTO premium_codes (code, seller_id, batch_id, premium_days, created_at) VALUES (?, ?, ?, ?, ?)"
        ).use { ps ->
            for (code in codes) {
                ps.setString(1, code.code); ps.setString(2, code.sellerId); ps.setString(3, code.batchId)
                ps.setInt(4, code.premiumDays); ps.setLong(5, code.createdAt)
                ps.addBatch()
            }
            ps.executeBatch()
        }
        Unit
    }

    override fun findCode(code: String) = queryOne("SELECT * FROM premium_codes WHERE code = ?", code) { it.toCode() }

    override fun redeemCode(code: String, userId: String, at: Long): Boolean = tx { c ->
        c.prepareStatement(
            "UPDATE premium_codes SET redeemed_by = ?, redeemed_at = ? WHERE code = ? AND redeemed_by IS NULL"
        ).use { ps ->
            ps.setString(1, userId); ps.setLong(2, at); ps.setString(3, code)
            ps.executeUpdate() == 1
        }
    }

    override fun addUsage(userId: String, day: String, seconds: Long): Long {
        // UPDATE, yoksa INSERT; eşzamanlı ilk kayıt çakışırsa bir kez daha UPDATE
        repeat(2) {
            try {
                return tx { c ->
                    val updated = c.prepareStatement(
                        "UPDATE usage_daily SET seconds = seconds + ? WHERE user_id = ? AND usage_day = ?"
                    ).use { ps -> ps.setLong(1, seconds); ps.setString(2, userId); ps.setString(3, day); ps.executeUpdate() }
                    if (updated == 0) {
                        c.prepareStatement("INSERT INTO usage_daily (user_id, usage_day, seconds) VALUES (?, ?, ?)").use { ps ->
                            ps.setString(1, userId); ps.setString(2, day); ps.setLong(3, seconds); ps.executeUpdate()
                        }
                    }
                    c.prepareStatement("SELECT seconds FROM usage_daily WHERE user_id = ? AND usage_day = ?").use { ps ->
                        ps.setString(1, userId); ps.setString(2, day)
                        ps.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
                    }
                }
            } catch (e: SQLException) {
                if (it == 1) throw e
            }
        }
        error("unreachable")
    }

    override fun usage(userId: String, day: String): Long =
        queryOne("SELECT seconds FROM usage_daily WHERE user_id = ? AND usage_day = ?", userId, day) { it.getLong(1) } ?: 0L

    override fun sellerReport(sellerId: String): SellerReport = tx { c ->
        val (issued, redeemed) = c.prepareStatement(
            "SELECT COUNT(*), COUNT(redeemed_by) FROM premium_codes WHERE seller_id = ?"
        ).use { ps ->
            ps.setString(1, sellerId)
            ps.executeQuery().use { rs -> rs.next(); rs.getInt(1) to rs.getInt(2) }
        }
        val users = c.prepareStatement("SELECT COUNT(*) FROM users WHERE seller_id = ?").use { ps ->
            ps.setString(1, sellerId)
            ps.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
        }
        val seconds = c.prepareStatement(
            "SELECT COALESCE(SUM(u.seconds), 0) FROM usage_daily u JOIN users s ON s.id = u.user_id WHERE s.seller_id = ?"
        ).use { ps ->
            ps.setString(1, sellerId)
            ps.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
        }
        SellerReport(sellerId, issued, redeemed, users, seconds)
    }

    companion object {
        fun connect(url: String, user: String, password: String): JdbcStore {
            val cfg = HikariConfig().apply {
                jdbcUrl = url
                if (user.isNotBlank()) username = user
                if (password.isNotBlank()) this.password = password
                maximumPoolSize = 10
                poolName = "ai-ceviri"
            }
            return JdbcStore(HikariDataSource(cfg))
        }
    }
}
