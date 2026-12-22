// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.settings

import app.anvilfit.core.model.NutrientCatalog
import app.anvilfit.core.model.PUSH_CATEGORIES
import app.anvilfit.core.model.UserSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.util.UUID
import javax.sql.DataSource

/**
 * A change to some of the settings, leaving the rest as they are now. Sending a whole copy back would
 * undo whatever another device changed since that copy was read (a sharing choice, for example).
 * [set] replaces top-level settings; [merge] replaces single fields inside one of them (the macro switch but
 * not the nutrient limits next to it); [add] and [remove] change single entries of the settings that are
 * sets of words (hiddenFromCoaches, pushOff, mutedMemberKinds, email.off).
 * For example, {"add":{"email.off":["comments"]}} disables comment emails.
 */
@Serializable
data class SettingsChange(
    val set: JsonObject = JsonObject(emptyMap()),
    val merge: Map<String, JsonObject> = emptyMap(),
    val add: Map<String, Set<String>> = emptyMap(),
    val remove: Map<String, Set<String>> = emptyMap(),
    /** Per-nutrient changes. Null clears one entry. Existing merge.macros callers replace whole maps. */
    val nutrientGoals: Map<String, Double?> = emptyMap(),
    val nutrientLimits: Map<String, Double?> = emptyMap(),
) {
    fun applyWords(settings: UserSettings): UserSettings {
        var next = settings
        for (key in add.keys + remove.keys) {
            require(key !in set) { "a setting can be replaced or changed in part, not both" }
            val added = add[key].orEmpty()
            val removed = remove[key].orEmpty()
            fun patch(current: Set<String>) = (current + added) - removed
            next = when (key) {
                "hiddenFromCoaches" -> next.copy(hiddenFromCoaches = patch(next.hiddenFromCoaches))
                "pushOff" -> next.copy(pushOff = patch(next.pushOff))
                "mutedMemberKinds" -> next.copy(mutedMemberKinds = patch(next.mutedMemberKinds))
                "email.off" -> {
                    require("email" !in set && "off" !in merge["email"].orEmpty()) { "can't replace and patch email.off together" }
                    // Validate removals too, since unknown kinds wouldn't appear in the result.
                    require(PUSH_CATEGORIES.containsAll(added + removed)) { "unknown email category" }
                    next.copy(email = next.email.copy(off = patch(next.email.off)))
                }
                else -> throw IllegalArgumentException("can't add to or remove from $key")
            }
        }
        return next
    }

    fun applyNutrients(settings: UserSettings): UserSettings {
        if (nutrientGoals.isEmpty() && nutrientLimits.isEmpty()) return settings
        fun patch(field: String, current: Map<String, Double>, changes: Map<String, Double?>): Map<String, Double> {
            if (changes.isEmpty()) return current
            require("macros" !in set && field !in merge["macros"].orEmpty()) { "can't replace and patch nutrient $field together" }
            return current.toMutableMap().apply {
                for ((key, value) in changes) {
                    require(key in NutrientCatalog.byKey) { "unknown nutrient '$key'" }
                    if (value == null) remove(key) else put(key, value)
                }
            }
        }
        val macros = settings.macros
        return settings.copy(macros = macros.copy(
            goals = patch("goals", macros.goals, nutrientGoals),
            limits = patch("limits", macros.limits, nutrientLimits),
        ))
    }

    companion object {
        /** Anything unknown is refused: a misspelled change mustn't look saved. */
        fun read(body: JsonObject): SettingsChange = Json.decodeFromJsonElement(serializer(), body)
    }
}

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
        ds.connection.use { put(it, userId, settings) }
    }

    internal fun put(c: java.sql.Connection, userId: UUID, settings: UserSettings) {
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

    /** Changes the settings as they are at this moment; nobody else's change can come in between. */
    fun update(userId: UUID, change: (UserSettings) -> UserSettings): UserSettings = ds.connection.use { c ->
        val auto = c.autoCommit
        c.autoCommit = false
        try {
            // An account that never saved any has no row yet, and there must be one to lock.
            c.prepareStatement("INSERT INTO user_settings (user_id, settings) VALUES (?, ?::jsonb) ON CONFLICT (user_id) DO NOTHING").use { st ->
                st.setObject(1, userId)
                st.setString(2, json.encodeToString(UserSettings.serializer(), UserSettings()))
                st.executeUpdate()
            }
            val now = c.prepareStatement("SELECT settings FROM user_settings WHERE user_id = ? FOR UPDATE").use { st ->
                st.setObject(1, userId)
                st.executeQuery().use { rs -> rs.next(); json.decodeFromString(UserSettings.serializer(), rs.getString(1)) }
            }
            val next = change(now)
            next.validationError()?.let { throw IllegalArgumentException(it) }
            c.prepareStatement("UPDATE user_settings SET settings = ?::jsonb, updated_at = now() WHERE user_id = ?").use { st ->
                st.setString(1, json.encodeToString(UserSettings.serializer(), next))
                st.setObject(2, userId)
                st.executeUpdate()
            }
            c.commit()
            next
        } catch (e: Throwable) {
            c.rollback()
            throw e
        } finally {
            c.autoCommit = auto
        }
    }

    fun update(userId: UUID, change: SettingsChange): UserSettings {
        require(change.merge.keys.none { it in change.set }) { "a setting can be replaced or changed in part, not both" }
        return update(userId) { now ->
            val before = json.encodeToJsonElement(UserSettings.serializer(), now).jsonObject
            val merged = change.merge.mapValues { (key, fields) ->
                val have = before[key]
                require(have == null || have is JsonObject || have is JsonNull) { "$key has no fields to change" }
                JsonObject((have as? JsonObject).orEmpty() + fields)
            }
            // Strictly: what was there has only known fields, so an unknown one is a mistake in the change.
            val settings = try { Json.decodeFromJsonElement(UserSettings.serializer(), JsonObject(before + change.set + merged)) }
            catch (e: SerializationException) { throw IllegalArgumentException("these settings can't be read") }
            change.applyNutrients(change.applyWords(settings))
        }
    }
}
