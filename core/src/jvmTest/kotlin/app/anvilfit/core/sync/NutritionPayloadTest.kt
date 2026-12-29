// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.sync

import app.anvilfit.core.model.MealType
import app.anvilfit.core.model.NutrientCatalog
import app.anvilfit.core.model.Provenance
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

class NutritionPayloadTest {
    private val t = Instant.parse("2026-12-01T12:00:00Z")

    private fun obj(json: String) = Json.parseToJsonElement(json) as JsonObject

    private fun record(payload: String) = SyncRecord(
        id = "00000000-0000-0000-0000-000000000001", kind = RecordKinds.NUTRITION, provenance = Provenance("anvilfit"),
        startTime = t, payload = obj(payload), version = 1, seq = 1, updatedAt = t, updatedBy = "test",
    )

    @Test
    fun `payloads written before meal types still decode`() {
        val e = Payloads.nutrition(record("""{"kcal":500,"proteinG":30}"""))
        assertEquals(500.0, e.kcal)
        assertEquals(MealType.UNKNOWN, e.mealType)
        assertNull(e.fiberG)
    }

    @Test
    fun `full payload validates and decodes`() {
        val json = """{"kcal":88,"proteinG":5.6,"carbsG":13.2,"fatG":2,"name":"Cappuccino","mealType":"LUNCH",
            "fiberG":0,"sugarG":7.6,"sodiumMg":95,"other":{"zinc":0.4}}"""
        assertNull(Payloads.validate(RecordKinds.NUTRITION, obj(json)))
        val e = Payloads.nutrition(record(json))
        assertEquals(MealType.LUNCH, e.mealType)
        assertEquals("Cappuccino", e.name)
        assertEquals(7.6, e.sugarG)
    }

    @Test
    fun `absurd amounts for one entry are rejected`() {
        assertNull(Payloads.validate(RecordKinds.NUTRITION, obj("""{"kcal":20000,"proteinG":5000}""")))
        assertNotNull(Payloads.validate(RecordKinds.NUTRITION, obj("""{"kcal":20001}""")))
        assertNotNull(Payloads.validate(RecordKinds.NUTRITION, obj("""{"kcal":500,"fatG":1501300310}""")))
    }

    @Test
    fun `unknown meal type is rejected`() {
        assertNotNull(Payloads.validate(RecordKinds.NUTRITION, obj("""{"kcal":1,"mealType":"BRUNCH"}""")))
    }

    @Test
    fun `every catalog nutrient is a payload field and vice versa`() {
        assertEquals(NutrientCatalog.all.map { it.key }.toSet(), Payloads.Nutrition(0.0).amounts().keys)
    }

    @Test
    fun `vitamins and minerals decode into micros`() {
        val e = Payloads.nutrition(record("""{"kcal":88,"calciumMg":152,"ironMg":0.4,"vitaminDUg":1.1,"sodiumMg":95}"""))
        assertEquals(mapOf("calciumMg" to 152.0, "ironMg" to 0.4, "vitaminDUg" to 1.1, "sodiumMg" to 95.0), e.micros)
    }

    @Test
    fun `photos are a short list of ids on any kind`() {
        val id = "0b6f1c2e-5d4a-4f7e-9a1b-2c3d4e5f6a7b"
        assertNull(Payloads.validate(RecordKinds.NUTRITION, obj("""{"kcal":1,"photos":["$id"],"timeUnknown":true}""")))
        assertNull(Payloads.validate(RecordKinds.EXERCISE_SESSION, obj("""{"type":"RUNNING","photos":["$id"]}""")))
        assertEquals(listOf(id), Payloads.photoIds(obj("""{"photos":["$id"]}""")))
        assertNotNull(Payloads.validate(RecordKinds.NUTRITION, obj("""{"kcal":1,"photos":["../etc/passwd"]}""")))
        assertNotNull(Payloads.validate(RecordKinds.NUTRITION, obj("""{"kcal":1,"photos":"$id"}""")))
        val many = (1..11).joinToString(",") { "\"$id\"" }
        assertNotNull(Payloads.validate(RecordKinds.NUTRITION, obj("""{"kcal":1,"photos":[$many]}""")))
    }

    @Test
    fun `negative amounts are rejected`() {
        assertNotNull(Payloads.validate(RecordKinds.NUTRITION, obj("""{"kcal":100,"fatG":-1}""")))
    }

    @Test
    fun `entries without a meal type are grouped by time of day`() {
        assertEquals(MealType.BREAKFAST, MealType.forTime(LocalTime(7, 30)))
        assertEquals(MealType.SNACK, MealType.forTime(LocalTime(10, 45)))
        assertEquals(MealType.LUNCH, MealType.forTime(LocalTime(12, 0)))
        assertEquals(MealType.SNACK, MealType.forTime(LocalTime(15, 30)))
        assertEquals(MealType.DINNER, MealType.forTime(LocalTime(19, 0)))
        assertEquals(MealType.SNACK, MealType.forTime(LocalTime(23, 0)))
        assertEquals(MealType.SNACK, MealType.forTime(LocalTime(2, 0)))
    }
}
