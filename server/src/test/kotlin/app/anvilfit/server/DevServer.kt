// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.db.Database
import app.anvilfit.server.tools.SeedFake
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres

/**
 * Local development server: an embedded PostgreSQL (no Docker needed), a demo account with 120 days
 * of fake data, and the API plus the built web app on http://localhost:8080.
 *
 *     ./gradlew :server:runDev
 *
 * Demo login: demo@example.com / demo password
 * Data is thrown away when it stops.
 */
fun main() {
    val pg = EmbeddedPostgres.start()
    Database.migrate(pg.postgresDatabase)
    SeedFake.run(pg.postgresDatabase, "demo@example.com", "demo password", days = 120)
    val config = Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true, webDir = "web/dist")
    Runtime.getRuntime().addShutdownHook(Thread { pg.close() })
    println("AnvilFit dev server: http://localhost:8080  (demo@example.com / demo password)")
    embeddedServer(Netty, port = 8080) { anvilfit(config, pg.postgresDatabase) }.start(wait = true)
}
