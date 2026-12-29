// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import app.anvilfit.core.model.MealType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class FoodEditTest {
    private val at = Instant.parse("2026-11-04T19:00:00Z")
    private fun food(payload: String, origin: String = "app.example.food", version: Long = 2) =
        SyncRecord("f", RecordKinds.NUTRITION, Provenance(origin), at, null, Json.parseToJsonElement(payload).jsonObject, false, version, 1, at, "test")
    private fun json(s: String) = Json.parseToJsonElement(s) as JsonObject

    @Test fun `the form reads what the entry holds`() {
        val f = FoodEdit.formOf(json("""{"kcal":250,"proteinG":10.5,"name":"Toast","mealType":"BREAKFAST","servings":2}"""))
        assertEquals(FoodEdit.Form("Toast", MealType.BREAKFAST, 2.0, 250.0, 10.5, null, null), f)
    }

    @Test fun `nothing changed is no change, whatever way numbers were written`() {
        val r = food("""{"kcal":250,"proteinG":10,"name":"Toast","mealType":"BREAKFAST","sodiumMg":400}""")
        assertNull(FoodEdit.change(r, FoodEdit.formOf(r.payload)))
        val noMeal = food("""{"kcal":90}""")
        assertNull(FoodEdit.change(noMeal, FoodEdit.formOf(noMeal.payload)))
    }

    @Test fun `servings scale every other nutrient, and the rest is kept`() {
        val r = food("""{"kcal":200,"proteinG":10,"sodiumMg":400,"vitaminCMg":0.5,"barcode":"123","other":{"caffeineMg":50,"label":"x"}}""")
        val form = FoodEdit.rescale(FoodEdit.formOf(r.payload), 2.0)
        assertEquals(400.0, form.kcal); assertEquals(20.0, form.proteinG)
        val c = assertNotNull(FoodEdit.change(r, form))
        assertEquals(800.0, c.payload["sodiumMg"].toString().toDouble())
        assertEquals(1.0, c.payload["vitaminCMg"].toString().toDouble())
        assertEquals(json("""{"caffeineMg":100.0,"label":"x"}"""), c.payload["other"])
        assertEquals("\"123\"", c.payload["barcode"].toString())
        assertEquals(2.0, c.payload["servings"].toString().toDouble())
        // Back to one serving drops the field.
        val back = assertNotNull(FoodEdit.change(r.copy(payload = c.payload), FoodEdit.rescale(FoodEdit.formOf(c.payload), 1.0)))
        assertTrue("servings" !in back.payload)
        assertEquals(400.0, back.payload["sodiumMg"].toString().toDouble())
    }

    @Test fun `another app entry becomes the person's own, an AnvilFit one needn't`() {
        val r = food("""{"kcal":100,"name":"Apple"}""")
        val c = assertNotNull(FoodEdit.change(r, FoodEdit.formOf(r.payload).copy(name = " Green apple ", proteinG = null, meal = MealType.SNACK)))
        assertEquals(true, c.userEdited); assertEquals(2L, c.baseVersion)
        assertEquals("\"Green apple\"", c.payload["name"].toString())
        assertEquals("\"SNACK\"", c.payload["mealType"].toString())
        val own = assertNotNull(FoodEdit.change(food("""{"kcal":100}""", "anvilfit", 0), FoodEdit.Form("", MealType.UNKNOWN, 1.0, 120.0, 1.0, null, null)))
        assertNull(own.userEdited); assertNull(own.baseVersion)
        assertEquals(json("""{"kcal":120.0,"proteinG":1.0}"""), own.payload)
    }

    @Test fun `a time-less entry moves to its new meal time, a timed one stays`() {
        val lunch = Instant.parse("2026-11-04T00:30:00Z")
        val timeless = food("""{"kcal":100,"mealType":"DINNER","timeUnknown":true}""")
        assertEquals(lunch, FoodEdit.change(timeless, FoodEdit.formOf(timeless.payload).copy(meal = MealType.LUNCH)) { lunch }!!.startTime)
        val timed = food("""{"kcal":100,"mealType":"DINNER"}""")
        assertEquals(at, FoodEdit.change(timed, FoodEdit.formOf(timed.payload).copy(meal = MealType.LUNCH)) { lunch }!!.startTime)
    }

    @Test fun `deleting another app's entry is kept as the person's`() {
        val c = FoodEdit.delete(food("""{"kcal":100}"""))
        assertTrue(c.deleted && c.userEdited == true)
    }

    @Test fun `rounding is what a person would type`() {
        assertEquals(123.0, FoodEdit.tidy(123.4)); assertEquals(12.3, FoodEdit.tidy(12.34)); assertEquals(0.12, FoodEdit.tidy(0.123))
    }
}
