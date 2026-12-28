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
    /** Start even though the media key doesn't match the stored data (the old key is lost for good). */
    val mediaKeyLost: Boolean = false,
    /** Key pair file for Web Push (VAPID), created on first start. Null = a new key each start (development). */
    val pushKeyFile: String? = null,
    /** Contact push services can reach about this server (VAPID `sub`): a mailto: or https: URL. */
    val pushContact: String = "mailto:admin@example.com",
    /**
     * The address members open the site at, e.g. https://fit.example.org. Passkeys are tied to it.
     * Null = taken from each request's Host (fine unless a proxy changes the Host header).
     */
    val publicUrl: String? = null,
    /** Allow push endpoints on private addresses or plain HTTP (a UnifiedPush distributor on your own network). */
    val pushAllowPrivate: Boolean = false,
    /**
     * A reverse proxy is in front and appends the client's address to X-Forwarded-For. Used for limiting
     * sign-in attempts per address; don't set it without a proxy (clients could pick any address).
     */
    val trustProxy: Boolean = false,
    /** Open Food Facts server for barcode lookups (or a self-hosted copy). */
    val foodDbUrl: String = "https://world.openfoodfacts.org",
    /**
     * A public demo server: the sign-in page says so and offers the shared accounts, which can't have
     * their password, sign-in methods or existence changed. `seed-demo` (which wipes the server) runs
     * only when this is on.
     */
    val demo: Boolean = false,
    /** The demo gym's time zone: its made-up days (morning runs, lunch) happen in it, and its accounts use it. */
    val demoTimeZone: String = "UTC",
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
            mediaKeyLost = env["ANVILFIT_MEDIA_KEY_LOST"]?.toBooleanStrict() ?: false,
            pushKeyFile = env["ANVILFIT_PUSH_KEY_FILE"]?.takeIf { it.isNotBlank() },
            pushContact = env["ANVILFIT_PUSH_CONTACT"]?.takeIf { it.isNotBlank() } ?: "mailto:admin@example.com",
            pushAllowPrivate = env["ANVILFIT_PUSH_ALLOW_PRIVATE"]?.toBooleanStrict() ?: false,
            trustProxy = env["ANVILFIT_TRUST_PROXY"]?.toBooleanStrict() ?: false,
            publicUrl = env["ANVILFIT_PUBLIC_URL"]?.takeIf { it.isNotBlank() }?.trimEnd('/'),
            demo = env["ANVILFIT_DEMO"]?.toBooleanStrict() ?: false,
            demoTimeZone = env["ANVILFIT_DEMO_TIME_ZONE"]?.takeIf { it.isNotBlank() }?.also {
                require(runCatching { kotlinx.datetime.TimeZone.of(it) }.isSuccess) { "ANVILFIT_DEMO_TIME_ZONE: unknown time zone '$it'" }
            } ?: "UTC",
            foodDbUrl = env["ANVILFIT_FOOD_DB_URL"]?.takeIf { it.isNotBlank() }?.trimEnd('/') ?: "https://world.openfoodfacts.org",
        )
    }
}
