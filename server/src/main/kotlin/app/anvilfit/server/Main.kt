// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.server.db.Database
import app.anvilfit.server.tools.SeedFake
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val config = Config.fromEnv()
    val ds = Database.connect(config.dbUrl, config.dbUser, config.dbPassword)
    Database.migrate(ds)
    when (args.firstOrNull()) {
        null, "serve" -> embeddedServer(Netty, port = config.port) { anvilfit(config, ds) }.start(wait = true)
        "seed-fake" -> {
            // Usage: seed-fake <email> <password> [days]
            if (args.size < 3) {
                System.err.println("usage: server seed-fake <email> <password> [days]")
                exitProcess(2)
            }
            SeedFake.run(ds, args[1], args[2], args.getOrNull(3)?.toInt() ?: 90)
            ds.close()
        }
        else -> {
            System.err.println("unknown command '${args.first()}'. Commands: serve, seed-fake")
            exitProcess(2)
        }
    }
}
