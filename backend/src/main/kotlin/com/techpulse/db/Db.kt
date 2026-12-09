package com.techpulse.db

import com.techpulse.config.AppConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.serialization.json.Json
import org.flywaydb.core.Flyway
import org.postgresql.util.PGobject
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Statement
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.sql.DataSource

val DbJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

/** Marker wrapper for values that must be bound as JSONB. */
@JvmInline
value class Jsonb(val json: String)

/** Minimal, explicit JDBC layer. SQL lives next to the code that uses it. */
class Db(val dataSource: DataSource) {

    fun <T> tx(block: Tx.() -> T): T {
        dataSource.connection.use { c ->
            c.autoCommit = false
            try {
                val result = Tx(c).block()
                c.commit()
                return result
            } catch (t: Throwable) {
                runCatching { c.rollback() }
                throw t
            }
        }
    }

    companion object {
        fun connect(cfg: AppConfig): Db = Db(createDataSource(cfg.databaseUrl, cfg.databaseUser, cfg.databasePassword, cfg.dbPoolSize))

        fun createDataSource(url: String, user: String?, password: String?, poolSize: Int): HikariDataSource {
            val hc = HikariConfig().apply {
                driverClassName = "org.postgresql.Driver"
                jdbcUrl = url
                user?.let { username = it }
                password?.let { this.password = it }
                maximumPoolSize = poolSize
                minimumIdle = 0
                idleTimeout = 120_000
                maxLifetime = 600_000           // Neon closes idle connections; keep lifetime short
                connectionTimeout = 15_000
                poolName = "techpulse"
            }
            return HikariDataSource(hc)
        }

        fun migrate(dataSource: DataSource) {
            Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate()
        }
    }
}

class Tx(val conn: Connection) {

    fun exec(sql: String, vararg params: Any?): Int =
        prepare(sql, params).use { it.executeUpdate() }

    fun <T> list(sql: String, vararg params: Any?, map: (Row) -> T): List<T> =
        prepare(sql, params).use { ps ->
            ps.executeQuery().use { rs ->
                val row = Row(rs)
                val out = ArrayList<T>()
                while (rs.next()) out += map(row)
                out
            }
        }

    fun <T> one(sql: String, vararg params: Any?, map: (Row) -> T): T? =
        list(sql, *params, map = map).firstOrNull()

    fun long(sql: String, vararg params: Any?): Long? =
        one(sql, *params) { it.longN(1) }

    /** INSERT ... RETURNING id convenience. */
    fun insertId(sql: String, vararg params: Any?): Long? = long(sql, *params)

    fun batch(sql: String, rows: List<List<Any?>>): IntArray {
        if (rows.isEmpty()) return IntArray(0)
        conn.prepareStatement(sql).use { ps ->
            rows.forEach { r ->
                r.forEachIndexed { idx, v -> bind(ps, idx + 1, v) }
                ps.addBatch()
            }
            return ps.executeBatch()
        }
    }

    private fun prepare(sql: String, params: Array<out Any?>): PreparedStatement {
        val ps = conn.prepareStatement(sql, Statement.NO_GENERATED_KEYS)
        params.forEachIndexed { idx, v -> bind(ps, idx + 1, v) }
        return ps
    }

    private fun bind(ps: PreparedStatement, i: Int, v: Any?) {
        when (v) {
            null -> ps.setObject(i, null)
            is Instant -> ps.setObject(i, OffsetDateTime.ofInstant(v, ZoneOffset.UTC))
            is LocalDate -> ps.setObject(i, v)
            is Jsonb -> ps.setObject(i, PGobject().apply { type = "jsonb"; value = v.json })
            is Enum<*> -> ps.setString(i, v.name)
            is Array<*> -> ps.setArray(i, conn.createArrayOf(arrayType(v), v))
            is Collection<*> -> {
                val arr = v.toTypedArray()
                ps.setArray(i, conn.createArrayOf(arrayType(arr), arr))
            }
            else -> ps.setObject(i, v)
        }
    }

    private fun arrayType(a: Array<*>): String = when (a.firstOrNull()) {
        is Long, is Int -> "bigint"
        else -> "text"
    }
}

class Row(private val rs: ResultSet) {
    fun str(c: String): String = rs.getString(c)
    fun strN(c: String): String? = rs.getString(c)
    fun long(c: String): Long = rs.getLong(c)
    fun longN(c: String): Long? = rs.getLong(c).takeUnless { rs.wasNull() }
    fun longN(idx: Int): Long? = rs.getLong(idx).takeUnless { rs.wasNull() }
    fun int(c: String): Int = rs.getInt(c)
    fun intN(c: String): Int? = rs.getInt(c).takeUnless { rs.wasNull() }
    fun bool(c: String): Boolean = rs.getBoolean(c)
    fun double(c: String): Double = rs.getDouble(c)
    fun instant(c: String): Instant = rs.getObject(c, OffsetDateTime::class.java).toInstant()
    fun instantN(c: String): Instant? = rs.getObject(c, OffsetDateTime::class.java)?.toInstant()
    fun dateN(c: String): LocalDate? = rs.getObject(c, LocalDate::class.java)
    fun stringList(c: String): List<String> =
        rs.getString(c)?.let { DbJson.decodeFromString<List<String>>(it) } ?: emptyList()
}

fun jsonbOf(list: List<String>): Jsonb = Jsonb(DbJson.encodeToString(list))
