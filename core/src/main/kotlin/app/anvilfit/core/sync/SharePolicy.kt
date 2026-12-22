// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.sync

import app.anvilfit.core.model.SHARE_CATEGORIES
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What one account receives from a phone. Shared by every mobile client (the Android app today, an
 * iPhone app later) so they send exactly the same things. Categories are the server's coach-sharing
 * ones ([SHARE_CATEGORIES]); GPS routes are separate and off by default for every account, because a
 * gym rarely needs to know where you run.
 */
@Serializable
data class SharePolicy(
    val categories: Set<String> = DEFAULT_CATEGORIES,
    val routes: Boolean = false,
) {
    /** [c] as this account may receive it (route stripped unless shared), or null if it doesn't get that kind. */
    fun apply(c: SyncChange): SyncChange? {
        val category = SHARE_CATEGORIES.entries.firstOrNull { c.kind in it.value }?.key ?: return null
        if (category !in categories) return null
        if (c.kind == RecordKinds.EXERCISE_SESSION && !routes && !c.deleted) {
            val route = c.payload["route"] as? JsonArray
            if (route != null && route.isNotEmpty()) return c.copy(payload = JsonObject(c.payload - "route"))
            // Not sharing routes: nothing asks the server to keep one either.
            if ("routeWithheld" in c.payload) return c.copy(payload = JsonObject(c.payload - "routeWithheld"))
        }
        return c
    }

    /**
     * [c], queued earlier under another policy, as this account may receive it now. What the person entered
     * in AnvilFit for this account always goes, and so do deletions (they only take data away) and their own
     * changes to another app's records. A route this account doesn't get never goes along: a change keeps the
     * one the server already has.
     */
    fun applyQueued(c: SyncChange): SyncChange? = when {
        c.deleted -> withoutRoute(c, keepServers = false)
        c.provenance.hcRecordId == null -> c
        c.userEdited == true -> withoutRoute(c, keepServers = true)
        else -> apply(c)
    }

    private fun withoutRoute(c: SyncChange, keepServers: Boolean): SyncChange {
        if (c.kind != RecordKinds.EXERCISE_SESSION || routes) return c
        val p = c.payload - "route" - "routeWithheld"
        return c.copy(payload = JsonObject(if (keepServers && !c.deleted) p + ("routeWithheld" to JsonPrimitive(true)) else p))
    }

    companion object {
        val DEFAULT_CATEGORIES = setOf("workouts", "food", "body", "sleep", "heart", "activity")

        /** Categories only entered in AnvilFit itself, never read from the phone's health data. */
        val APP_ONLY = setOf("mood", "fasting")

        /** Read from the phone only when someone ticks them: health details a gym seldom needs. */
        val OPT_IN = setOf("vitals", "mindfulness")

        /** Record kinds [after] sends that [before] didn't: newly ticked categories, and workouts when routes were switched on. */
        fun newlyShared(before: SharePolicy, after: SharePolicy): Set<String> {
            val kinds = (after.categories - before.categories).flatMap { SHARE_CATEGORIES[it].orEmpty() }.toMutableSet()
            if (after.routes && !before.routes && "workouts" in after.categories) kinds += RecordKinds.EXERCISE_SESSION
            return kinds
        }

        /** The categories in the order apps show them, with their labels. */
        val LABELS: List<Pair<String, String>> = listOf(
            "workouts" to "Workouts",
            "activity" to "Daily activity (steps, distance, calories)",
            "heart" to "Heart rate",
            "sleep" to "Sleep",
            "body" to "Weight and body measurements",
            "food" to "Food and water",
            "vitals" to "Vitals (heart-rate variability, blood pressure, glucose, oxygen, breathing, temperature, VO2 max)",
            "mindfulness" to "Mindfulness sessions",
        )
    }
}
