// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import java.sql.Connection
import java.sql.Timestamp
import javax.sql.DataSource
import kotlin.time.Instant

object Database {
    fun connect(url: String, user: String, password: String): HikariDataSource =
        HikariDataSource(HikariConfig().apply {
            jdbcUrl = url
            username = user
            this.password = password
            maximumPoolSize = 10
            isAutoCommit = true
        })

    fun migrate(dataSource: DataSource) {
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate()
    }
}

/** Runs [block] in a transaction, rolling back on any exception. */
fun <T> DataSource.transaction(block: (Connection) -> T): T = connection.use { c ->
    c.autoCommit = false
    try {
        block(c).also { c.commit() }
    } catch (e: Throwable) {
        c.rollback()
        throw e
    }
}

fun Instant.toSql(): Timestamp = Timestamp.from(java.time.Instant.ofEpochSecond(epochSeconds, nanosecondsOfSecond.toLong()))

fun Timestamp.toKotlin(): Instant = toInstant().let { Instant.fromEpochSeconds(it.epochSecond, it.nano) }
