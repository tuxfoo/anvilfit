// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

data class Config(
    val port: Int = 8080,
    val dbUrl: String,
    val dbUser: String,
    val dbPassword: String,
    /** When false, only the first account (the admin) can self-register. */
    val registrationOpen: Boolean = false,
    val tokenLifetime: Duration = 90.days,
    /** Directory holding the built web app (web/dist). Not served when null or missing. */
    val webDir: String? = null,
    /**
     * Key file for encrypting stored images (created on first start if missing). Keep it out of the
     * database's backups and back it up separately: without it, stored photos can't be read.
     * Null = images stored unencrypted (development and tests).
     */
    val mediaKeyFile: String? = null,
) {
    companion object {
        fun fromEnv(env: Map<String, String> = System.getenv()): Config = Config(
            port = env["ANVILFIT_PORT"]?.toInt() ?: 8080,
            dbUrl = env["ANVILFIT_DB_URL"] ?: "jdbc:postgresql://localhost:5432/anvilfit",
            dbUser = env["ANVILFIT_DB_USER"] ?: "anvilfit",
            dbPassword = env["ANVILFIT_DB_PASSWORD"] ?: error("ANVILFIT_DB_PASSWORD is required"),
            registrationOpen = env["ANVILFIT_REGISTRATION_OPEN"]?.toBooleanStrict() ?: false,
            webDir = env["ANVILFIT_WEB_DIR"] ?: "web/dist",
            mediaKeyFile = env["ANVILFIT_MEDIA_KEY_FILE"]?.takeIf { it.isNotBlank() },
        )
    }
}
