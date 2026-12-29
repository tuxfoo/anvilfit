// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * Daily nutrient totals for the website's small multiples on the Energy page (one row per nutrient):
 * calories and the main five always, other nutrients once they have a goal or limit.
 */
object NutritionTrends {
    /** Shown whatever is logged, after calories. */
    val MAIN_KEYS = listOf("proteinG", "carbsG", "fatG", "fiberG", "sugarG")

    /**
     * Totals by nutrient key ("kcal" plus catalog keys) for each of [dates]; null for a day with
     * nothing logged, so it shows as a gap rather than a zero. Likewise a nutrient no entry that day recorded is
     * left out (a recorded 0 is kept), so a day without fibre data doesn't chart as 0 g of fibre. Deleted and unreadable entries are skipped.
     */
    fun daily(records: List<SyncRecord>, dates: List<LocalDate>, tz: TimeZone): List<Map<String, Double>?> {
        val byDate = records.asSequence()
            .filter { it.kind == RecordKinds.NUTRITION && !it.deleted }
            .mapNotNull { r -> runCatching { Payloads.decode(Payloads.Nutrition.serializer(), r) }.getOrNull()?.let { r.startTime.toLocalDateTime(tz).date to it } }
            .groupBy({ it.first }, { it.second })
        return dates.map { d ->
            byDate[d]?.let { entries ->
                val out = HashMap<String, Double>()
                out["kcal"] = entries.sumOf { it.kcal }
                for (p in entries) for ((k, v) in p.amounts()) if (v != null) out[k] = (out[k] ?: 0.0) + v
                out
            }
        }
    }

    /** A daily goal (reach at least) or limit (stay under). */
    data class Goal(val value: Double, val limit: Boolean)

    /** Goals and limits by nutrient key, from the macro targets (protein, carbs and fat are goals). */
    fun goals(proteinG: Double?, carbsG: Double?, fatG: Double?, goals: Map<String, Double>, limits: Map<String, Double>): Map<String, Goal> {
        val out = LinkedHashMap<String, Goal>()
        proteinG?.let { out["proteinG"] = Goal(it, false) }
        carbsG?.let { out["carbsG"] = Goal(it, false) }
        fatG?.let { out["fatG"] = Goal(it, false) }
        for ((k, v) in goals) out[k] = Goal(v, false)
        for ((k, v) in limits) out[k] = Goal(v, true)
        return out
    }

    /** The nutrient rows to show, in catalog order: the main five, then any other with a goal or limit. */
    fun rows(goals: Map<String, Goal>): List<app.anvilfit.core.model.Nutrient> =
        app.anvilfit.core.model.NutrientCatalog.all.filter { it.key in MAIN_KEYS || it.key in goals }
}
