// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Changing or deleting a workout, whichever app made it (the website does the same). */
object WorkoutEdit {
    const val MAX_TITLE = 200

    /** The workout with another type and title ("" for none), everything else in it kept. Null when that changes nothing. */
    fun change(r: SyncRecord, type: ExerciseType, title: String, shareRoute: Boolean): SyncChange? {
        val t = title.trim().take(MAX_TITLE)
        val route = (r.payload["route"] as? JsonArray).orEmpty().isNotEmpty()
        val p: Map<String, JsonElement> = r.payload - "title" - "shareRoute" + buildMap {
            put("type", JsonPrimitive(type.name))
            if (t.isNotEmpty()) put("title", JsonPrimitive(t))
            if (route && shareRoute) put("shareRoute", JsonPrimitive(true))
        }
        val old = r.payload.filterNot { (k, v) -> k == "title" && (v as? JsonPrimitive)?.contentOrNull.isNullOrBlank() || k == "shareRoute" && v != JsonPrimitive(true) }
        return if (p == old) null else changed(r, JsonObject(p), deleted = false)
    }

    /** Without the route: a deletion has no use for it, and it mustn't carry one the account doesn't get. */
    fun delete(r: SyncRecord): SyncChange = changed(r, JsonObject(r.payload - "route" - "routeWithheld"), deleted = true)

    /** Marked as the person's own, so it also holds when the app's version is still on its way to the server. */
    private fun changed(r: SyncRecord, payload: JsonObject, deleted: Boolean) = SyncChange(
        r.id, r.kind, r.provenance, r.startTime, r.endTime, payload, deleted, baseVersion = r.version.takeIf { it > 0 }, userEdited = if (r.provenance.isExternal) true else null,
    )
}
