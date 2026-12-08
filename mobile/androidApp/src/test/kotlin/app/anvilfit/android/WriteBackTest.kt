// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import app.anvilfit.android.hc.HcWriter
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/** Fake entries only: AnvilFit records → Health Connect records for write-back. */
class WriteBackTest {
    private val at = Instant.parse("2026-12-01T08:00:00Z")
    private fun rec(kind: String, payload: JsonObject, end: Instant? = null, version: Long = 3) =
        SyncRecord("rec-1", kind, Provenance.anvilfit(), at, end, payload, version = version, seq = 1, updatedAt = at, updatedBy = "u")

    @Test
    fun `water gets a minute, our client id and version`() {
        val r = HcWriter.toHc(HcWriter.Kind.WATER, rec(RecordKinds.HYDRATION, Payloads.encode(Payloads.Hydration.serializer(), Payloads.Hydration(250.0))), "anvilfit:rec-1") as HydrationRecord
        assertEquals(250.0, r.volume.inMilliliters, 0.001)
        assertEquals(60, java.time.Duration.between(r.startTime, r.endTime).seconds)
        assertEquals("anvilfit:rec-1", r.metadata.clientRecordId)
        assertEquals(3, r.metadata.clientRecordVersion)
        assertNull(HcWriter.toHc(HcWriter.Kind.WATER, rec(RecordKinds.HYDRATION, Payloads.encode(Payloads.Hydration.serializer(), Payloads.Hydration(0.0))), "c"))
    }

    @Test
    fun `food keeps its meal, energy and nutrients`() {
        val p = Payloads.Nutrition(kcal = 420.0, proteinG = 30.0, carbsG = 45.0, fatG = 12.0, name = "Oats", mealType = app.anvilfit.core.model.MealType.BREAKFAST, sodiumMg = 150.0)
        val r = HcWriter.toHc(HcWriter.Kind.FOOD, rec(RecordKinds.NUTRITION, Payloads.encode(Payloads.Nutrition.serializer(), p)), "c") as NutritionRecord
        assertEquals(420.0, r.energy!!.inKilocalories, 0.001)
        assertEquals(30.0, r.protein!!.inGrams, 0.001)
        assertEquals(150.0, r.sodium!!.inMilligrams, 0.001)
        assertEquals(MealType.MEAL_TYPE_BREAKFAST, r.mealType)
        assertEquals("Oats", r.name)
    }

    @Test
    fun `mindfulness needs an end and keeps its type`() {
        val m = Payloads.encode(Payloads.Mindfulness.serializer(), Payloads.Mindfulness("BREATHING", "Box breathing"))
        val r = HcWriter.toHc(HcWriter.Kind.MINDFULNESS, rec(RecordKinds.MINDFULNESS, m, end = Instant.parse("2026-12-01T08:10:00Z")), "c") as MindfulnessSessionRecord
        assertEquals(MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING, r.mindfulnessSessionType)
        assertEquals("Box breathing", r.title)
        assertNull(HcWriter.toHc(HcWriter.Kind.MINDFULNESS, rec(RecordKinds.MINDFULNESS, m), "c"))
    }
}
