// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.food

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.toKotlinInstant

class FavouriteException(message: String) : Exception(message)

/**
 * A member's favourite foods: copies of their own food entries to log again with one tap, kept
 * when the entry they came from is deleted. Listed in the shape of a food entry (a [SyncRecord] of
 * kind nutrition, id = the favourite's), so the apps fill their forms from them like recent foods.
 */
class FoodFavourites(private val ds: DataSource) {
    private val json = Json { ignoreUnknownKeys = true }

    fun list(userId: UUID): List<SyncRecord> = ds.connection.use { c ->
        c.prepareStatement("SELECT id, payload::text, created_at FROM food_favourites WHERE user_id = ? ORDER BY lower(payload ->> 'name'), created_at").use { st ->
            st.setObject(1, userId)
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        val at = rs.getTimestamp(3).toInstant().toKotlinInstant()
                        add(SyncRecord(
                            id = rs.getObject(1, UUID::class.java).toString(), kind = RecordKinds.NUTRITION,
                            provenance = Provenance(Provenance.ORIGIN_ANVILFIT), startTime = at,
                            payload = json.parseToJsonElement(rs.getString(2)) as JsonObject,
                            version = 1, seq = 0, updatedAt = at, updatedBy = userId.toString(),
                        ))
                    }
                }
            }
        }
    }

    /**
     * Keeps the member's food entry [entryId] as a favourite (replacing one for the same food) and
     * gives its id. Only their own, live food entries; at most [MAX] favourites.
     */
    fun add(userId: UUID, entryId: UUID): String = ds.connection.use { c ->
        val payload = c.prepareStatement("SELECT payload::text FROM records WHERE id = ? AND user_id = ? AND kind = ? AND NOT deleted").use { st ->
            st.setObject(1, entryId); st.setObject(2, userId); st.setString(3, RecordKinds.NUTRITION)
            st.executeQuery().use { rs -> if (rs.next()) json.parseToJsonElement(rs.getString(1)) as JsonObject else null }
        } ?: throw FavouriteException("no such food entry")
        val kept = JsonObject(payload.filterKeys { it !in DROPPED })
        val key = key(kept) ?: throw FavouriteException("give the food a name first")
        c.autoCommit = false
        try {
            // Locks the member's favourites so two adds can't both slip under the limit.
            c.prepareStatement("SELECT id FROM users WHERE id = ? FOR UPDATE").use { it.setObject(1, userId); it.executeQuery().close() }
            val count = c.prepareStatement("SELECT count(*) FILTER (WHERE food_key <> ?) FROM food_favourites WHERE user_id = ?").use { st ->
                st.setString(1, key); st.setObject(2, userId)
                st.executeQuery().use { rs -> rs.next(); rs.getInt(1) }
            }
            if (count >= MAX) throw FavouriteException("you can keep up to $MAX favourite foods: remove one first")
            val id = c.prepareStatement(
                "INSERT INTO food_favourites (id, user_id, food_key, payload) VALUES (?, ?, ?, ?::jsonb) " +
                    "ON CONFLICT (user_id, food_key) DO UPDATE SET payload = EXCLUDED.payload RETURNING id",
            ).use { st ->
                st.setObject(1, UUID.randomUUID()); st.setObject(2, userId); st.setString(3, key); st.setString(4, kept.toString())
                st.executeQuery().use { rs -> rs.next(); rs.getObject(1, UUID::class.java).toString() }
            }
            c.commit()
            id
        } catch (e: Exception) { c.rollback(); throw e } finally { c.autoCommit = true }
    }

    /**
     * Favourites from an account export (food-favourites.jsonl): each kept unless the payload isn't a
     * valid food entry or the limit is reached; one for the same food is replaced. Gives how many were kept.
     */
    fun import(userId: UUID, payloads: List<JsonObject>): Int = ds.connection.use { c ->
        var kept = 0
        for (p in payloads) {
            val clean = JsonObject(p.filterKeys { it !in DROPPED })
            if (app.anvilfit.core.sync.Payloads.validate(RecordKinds.NUTRITION, clean) != null) continue
            val key = key(clean) ?: continue
            val n = c.prepareStatement(
                "INSERT INTO food_favourites (id, user_id, food_key, payload) " +
                    "SELECT ?, ?, ?, ?::jsonb WHERE (SELECT count(*) FROM food_favourites WHERE user_id = ? AND food_key <> ?) < ? " +
                    "ON CONFLICT (user_id, food_key) DO UPDATE SET payload = EXCLUDED.payload",
            ).use { st ->
                st.setObject(1, UUID.randomUUID()); st.setObject(2, userId); st.setString(3, key); st.setString(4, clean.toString())
                st.setObject(5, userId); st.setString(6, key); st.setInt(7, MAX)
                st.executeUpdate()
            }
            kept += n
        }
        kept
    }

    fun remove(userId: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM food_favourites WHERE id = ? AND user_id = ?").use { st ->
            st.setObject(1, id); st.setObject(2, userId); st.executeUpdate() > 0
        }
    }

    companion object {
        const val MAX = 50
        /** Belong to the one entry, not the food. */
        private val DROPPED = setOf("photos", "note", "meal")

        /** One favourite per barcode, or per name (case and spaces ignored) without one. */
        fun key(p: JsonObject): String? {
            val s = { k: String -> (p[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } }
            return s("barcode")?.let { "barcode:$it" } ?: s("name")?.lowercase()?.replace(Regex("\\s+"), " ")?.let { "name:$it" }
        }
    }
}
