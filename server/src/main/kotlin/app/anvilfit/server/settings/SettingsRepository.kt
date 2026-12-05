// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.settings

import app.anvilfit.core.model.UserSettings
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.sql.DataSource

class SettingsRepository(private val ds: DataSource) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun get(userId: UUID): UserSettings = ds.connection.use { c ->
        c.prepareStatement("SELECT settings FROM user_settings WHERE user_id = ?").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { rs ->
                if (rs.next()) json.decodeFromString(UserSettings.serializer(), rs.getString(1)) else UserSettings()
            }
        }
    }

    fun put(userId: UUID, settings: UserSettings) {
        ds.connection.use { c ->
            c.prepareStatement(
                """
                INSERT INTO user_settings (user_id, settings) VALUES (?, ?::jsonb)
                ON CONFLICT (user_id) DO UPDATE SET settings = EXCLUDED.settings, updated_at = now()
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, userId)
                st.setString(2, json.encodeToString(UserSettings.serializer(), settings))
                st.executeUpdate()
            }
        }
    }
}
