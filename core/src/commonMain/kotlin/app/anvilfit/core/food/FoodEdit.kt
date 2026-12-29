// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import app.anvilfit.core.model.MealType
import app.anvilfit.core.model.NutrientCatalog
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.math.round
import kotlin.time.Instant

/**
 * Changing or deleting a food entry, whichever app made it, like the website's food dialog: the
 * stored payload is kept and only what the form shows changes. Another app's entry, once changed,
 * is marked as the person's own so later syncs from that app don't overwrite it.
 */
object FoodEdit {
    const val MAX_NAME = 200

    /** When a meal without a clock time is placed in its day (the website's MEAL_TIMES): hour and minute. */
    val MEAL_CLOCK: Map<MealType, Pair<Int, Int>> = mapOf(
        MealType.BREAKFAST to (8 to 0), MealType.LUNCH to (12 to 30), MealType.DINNER to (19 to 0), MealType.SNACK to (15 to 30),
    )

    /** What the phone's form edits. Null nutrients are "not given"; [servings] scales the rest of the entry. */
    data class Form(
        val name: String,
        val meal: MealType,
        val servings: Double,
        val kcal: Double,
        val proteinG: Double?,
        val carbsG: Double?,
        val fatG: Double?,
    )

    private val EDITED = setOf("kcal", "proteinG", "carbsG", "fatG")
    private val SCALED = NutrientCatalog.all.map { it.key }.toSet() - EDITED

    fun servingsOf(payload: JsonObject): Double = payload.number("servings")?.takeIf { it > 0 } ?: 1.0

    /** The form as the entry is now. */
    fun formOf(payload: JsonObject): Form = Form(
        name = (payload["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty(),
        meal = (payload["mealType"] as? JsonPrimitive)?.content?.let { m -> MealType.entries.firstOrNull { it.name == m } } ?: MealType.UNKNOWN,
        servings = servingsOf(payload),
        kcal = payload.number("kcal") ?: 0.0,
        proteinG = payload.number("proteinG"),
        carbsG = payload.number("carbsG"),
        fatG = payload.number("fatG"),
    )

    /**
     * The form after the servings box changes from [form]'s to [servings]: calories and macros scale by
     * the same factor (what the website does), rounded to what a person would type.
     */
    fun rescale(form: Form, servings: Double): Form {
        if (!(servings > 0) || !(form.servings > 0)) return form
        val f = servings / form.servings
        return form.copy(servings = servings, kcal = tidy(form.kcal * f), proteinG = form.proteinG?.let { tidy(it * f) },
            carbsG = form.carbsG?.let { tidy(it * f) }, fatG = form.fatG?.let { tidy(it * f) })
    }

    /**
     * The change that saves [form] over [r], or null when nothing changes. Other nutrients (and the
     * free-form "other" ones) scale with the servings; a time-less entry moves to the new meal's usual
     * time on its own day ([mealTime]).
     */
    fun change(r: SyncRecord, form: Form, mealTime: (MealType) -> Instant? = { null }): SyncChange? {
        val old = r.payload
        val factor = if (form.servings > 0) form.servings / servingsOf(old) else 1.0
        val p = LinkedHashMap<String, JsonElement>(old)
        if (factor != 1.0) {
            for (k in SCALED) old.number(k)?.let { p[k] = JsonPrimitive(tidy(it * factor)) }
            (old["other"] as? JsonObject)?.let { o ->
                p["other"] = JsonObject(o.mapValues { (_, v) -> (v as? JsonPrimitive)?.doubleOrNull?.let { JsonPrimitive(tidy(it * factor)) } ?: v })
            }
        }
        // Numbers are compared by value, so "250" stored and 250.0 typed isn't a change.
        fun put(k: String, v: Double?) { if (v == null) p.remove(k) else if (old.number(k) != v) p[k] = JsonPrimitive(v) }
        val name = form.name.trim().take(MAX_NAME)
        if (name.isEmpty()) p.remove("name") else p["name"] = JsonPrimitive(name)
        if (form.meal != formOf(old).meal) p["mealType"] = JsonPrimitive(form.meal.name)
        put("servings", form.servings.takeIf { it > 0 && it != 1.0 })
        put("kcal", form.kcal)
        put("proteinG", form.proteinG); put("carbsG", form.carbsG); put("fatG", form.fatG)
        val timeless = (old["timeUnknown"] as? JsonPrimitive)?.content == "true"
        val start = if (timeless && form.meal != formOf(old).meal) mealTime(form.meal) ?: r.startTime else r.startTime
        val payload = JsonObject(p)
        if (payload == old && start == r.startTime) return null
        return SyncChange(r.id, r.kind, r.provenance, start, r.endTime, payload, deleted = false,
            baseVersion = r.version.takeIf { it > 0 }, userEdited = if (r.provenance.isExternal) true else null)
    }

    /** Deletes the entry in AnvilFit (another app keeps its own copy). */
    fun delete(r: SyncRecord): SyncChange = SyncChange(r.id, r.kind, r.provenance, r.startTime, r.endTime, r.payload, deleted = true,
        baseVersion = r.version.takeIf { it > 0 }, userEdited = if (r.provenance.isExternal) true else null)

    /** Nutrients beyond calories and the macros that the entry has, in catalog order, with their amounts. */
    fun others(payload: JsonObject): List<Pair<app.anvilfit.core.model.Nutrient, Double>> =
        NutrientCatalog.all.filter { it.key !in EDITED }.mapNotNull { n -> payload.number(n.key)?.let { n to it } }

    /** Rounded like the website: whole numbers from 100, one decimal from 1, two below. */
    fun tidy(v: Double): Double = when {
        abs(v) >= 100 -> round(v)
        abs(v) >= 1 -> round(v * 10) / 10
        else -> round(v * 100) / 100
    }

    private fun JsonObject.number(k: String): Double? =
        (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() }
}
