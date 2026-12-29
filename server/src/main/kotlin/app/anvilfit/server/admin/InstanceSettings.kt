// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.admin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.sql.DataSource

/** Server-wide settings, changed in the web app. */
@Serializable
data class InstanceSettings(
    /** Anyone can create an account. The very first account (the admin) can always register. Admins only. */
    val registrationOpen: Boolean = false,
    /** How the portal looks. Admins and coaches. */
    val branding: Branding = Branding(),
    /** Where route maps get their tiles. Admins only. */
    val map: MapSettings = MapSettings(),
    /** Photo storage per account in MB (photos, progress photos, comment photos); 0 = no limit. Admins only. */
    val photoQuotaMb: Int = 1024,
    /** Storage for coaches in MB; null = the same as members, 0 = no limit. Admins only. */
    val coachQuotaMb: Int? = null,
    /** Storage for admins in MB; null = the same as coaches, 0 = no limit. Admins only. */
    val adminQuotaMb: Int? = null,
    /**
     * Look up scanned barcodes in Open Food Facts. The server asks (members' devices never do), and
     * only the barcode is sent. Admins only.
     */
    val foodLookup: Boolean = true,
    /** The community rules people agree to before writing to each other. Admins only. */
    val rules: app.anvilfit.server.moderation.RulesSettings = app.anvilfit.server.moderation.RulesSettings(),
    /** Sending email (notifications, password resets). The password is kept apart, encrypted. Admins only. */
    val email: app.anvilfit.server.email.EmailSettings = app.anvilfit.server.email.EmailSettings(),
    /** Coaches publish sessions and members book them (with calendar files and feeds). Admins only. */
    val bookings: Boolean = true,
    /** The largest file that can be attached, in MB (1–25). Admins only. */
    val fileLimitMb: Int = 25,
) {
    /** The storage limit in MB for an account with [role]; 0 = no limit. */
    fun quotaMbFor(role: app.anvilfit.server.auth.Role): Int = when (role) {
        app.anvilfit.server.auth.Role.MEMBER -> photoQuotaMb
        app.anvilfit.server.auth.Role.COACH -> coachQuotaMb ?: photoQuotaMb
        app.anvilfit.server.auth.Role.ADMIN -> adminQuotaMb ?: coachQuotaMb ?: photoQuotaMb
    }
}

/**
 * Route maps load tiles from this server, so it sees which areas members look at. The default is
 * OpenStreetMap's own tile server, which is fine for small use (see its tile usage policy); bigger
 * or more private servers should point this at their own or a paid tile server, or turn maps off.
 */
@Serializable
data class MapSettings(
    val enabled: Boolean = true,
    /** {z}, {x} and {y} are replaced; {s} is not supported. */
    val tileUrl: String = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
    val attribution: String = "© OpenStreetMap contributors",
    val maxZoom: Int = 19,
) {
    fun validationError(): String? = when {
        !Regex("^https?://[^\\s\"'<>]+$").matches(tileUrl) -> "tile URL must be an http(s) address"
        listOf("{z}", "{x}", "{y}").any { it !in tileUrl } -> "tile URL must contain {z}, {x} and {y}"
        attribution.isBlank() || attribution.length > 200 -> "attribution is required (200 characters max)"
        maxZoom !in 1..22 -> "max zoom must be 1–22"
        else -> null
    }
}

/** The portal's own look: shown on the sign-in page and in the app, with "Powered by AnvilFit". */
@Serializable
data class Branding(
    /** e.g. "Iron Gym". Null = "AnvilFit". */
    val name: String? = null,
    /** Short text on the sign-in page, e.g. "Members sign in with the email you gave at the front desk." */
    val welcome: String? = null,
    /** Main colour as #rrggbb. Null = AnvilFit blue. */
    val accentColor: String? = null,
    /** Media id of the uploaded logo. */
    val logoId: String? = null,
) {
    fun validationError(): String? = when {
        (name?.length ?: 0) > 60 -> "name is too long (60 characters max)"
        (welcome?.length ?: 0) > 500 -> "welcome text is too long (500 characters max)"
        accentColor != null && !Regex("^#[0-9a-fA-F]{6}$").matches(accentColor) -> "colour must look like #1a2b3c"
        else -> null
    }
}

/** What anyone (signed in or not) may read about the portal's look. */
@Serializable
data class PublicBranding(val name: String?, val welcome: String?, val accentColor: String?, val logoUrl: String?)

fun Branding.toPublic() = PublicBranding(name, welcome, accentColor, logoId?.let { "/api/v1/branding/logo?v=$it" })

/**
 * Stores [InstanceSettings] in the database. Until an admin saves them, [defaults] apply, which come
 * from environment variables (e.g. ANVILFIT_REGISTRATION_OPEN), so a fresh server starts as configured.
 */
class InstanceSettingsRepository(private val ds: DataSource, private val defaults: InstanceSettings) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Read on most requests (branding, page headers), so kept for a few seconds; saving clears it. */
    @Volatile private var cached: Pair<Long, InstanceSettings>? = null

    fun get(): InstanceSettings {
        cached?.let { (at, s) -> if (System.nanoTime() - at < CACHE_NANOS) return s }
        val s = ds.connection.use { c ->
            c.prepareStatement("SELECT settings FROM instance_settings WHERE id = 1").use { st ->
                st.executeQuery().use { rs ->
                    if (rs.next()) json.decodeFromString(InstanceSettings.serializer(), rs.getString(1)) else defaults
                }
            }
        }
        cached = System.nanoTime() to s
        return s
    }

    /** Reads, changes and saves the settings in one go. */
    @Synchronized
    fun update(by: UUID, change: (InstanceSettings) -> InstanceSettings): InstanceSettings {
        val next = change(get())
        put(next, by)
        return next
    }

    fun put(settings: InstanceSettings, by: UUID) {
        ds.connection.use { c ->
            c.prepareStatement(
                """
                INSERT INTO instance_settings (id, settings, updated_by) VALUES (1, ?::jsonb, ?)
                ON CONFLICT (id) DO UPDATE SET settings = EXCLUDED.settings, updated_at = now(), updated_by = EXCLUDED.updated_by
                """.trimIndent(),
            ).use { st ->
                st.setString(1, json.encodeToString(InstanceSettings.serializer(), settings))
                st.setObject(2, by)
                st.executeUpdate()
            }
        }
        cached = null
    }

    private companion object { const val CACHE_NANOS = 5_000_000_000L }
}
