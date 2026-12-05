// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.admin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.sql.DataSource

/** Server-wide settings, changed by an admin in the web app. */
@Serializable
data class InstanceSettings(
    /** Anyone can create an account. The very first account (the admin) can always register. */
    val registrationOpen: Boolean = false,
)

/**
 * Stores [InstanceSettings] in the database. Until an admin saves them, [defaults] apply, which come
 * from environment variables (e.g. ANVILFIT_REGISTRATION_OPEN), so a fresh server starts as configured.
 */
class InstanceSettingsRepository(private val ds: DataSource, private val defaults: InstanceSettings) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun get(): InstanceSettings = ds.connection.use { c ->
        c.prepareStatement("SELECT settings FROM instance_settings WHERE id = 1").use { st ->
            st.executeQuery().use { rs ->
                if (rs.next()) json.decodeFromString(InstanceSettings.serializer(), rs.getString(1)) else defaults
            }
        }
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
    }
}
