// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.db.Database
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

fun main() {
    val config = Config.fromEnv()
    val ds = Database.connect(config.dbUrl, config.dbUser, config.dbPassword)
    Database.migrate(ds)
    embeddedServer(Netty, port = config.port) { anvilfit(config, ds) }.start(wait = true)
}
