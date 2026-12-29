// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.food

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class NutritionTrendsTest {
    private val tz = TimeZone.of("Pacific/Auckland")
    private var n = 0
    private fun food(at: String, p: Payloads.Nutrition, deleted: Boolean = false) = SyncRecord(
        "f${n++}", RecordKinds.NUTRITION, Provenance.anvilfit(), Instant.parse(at), null,
        Payloads.encode(Payloads.Nutrition.serializer(), p), deleted, 1, 1, Instant.parse(at), "test",
    )

    @Test
    fun `days add up in the account's time zone, with gaps for days with nothing`() {
        val dates = (1..3).map { LocalDate(2026, 12, it) }
        val records = listOf(
            food("2026-11-30T20:00:00Z", Payloads.Nutrition(500.0, proteinG = 30.0)), // 9 am on Dec 1 in Auckland
            food("2026-12-01T06:00:00Z", Payloads.Nutrition(700.0, proteinG = 20.0, sodiumMg = 800.0)),
            food("2026-12-01T07:00:00Z", Payloads.Nutrition(9999.0), deleted = true),
            food("2026-12-02T23:00:00Z", Payloads.Nutrition(300.0, sugarG = 0.0)), // Dec 3 there
        )
        val days = NutritionTrends.daily(records, dates, tz)
        assertEquals(1200.0, days[0]!!["kcal"])
        assertEquals(50.0, days[0]!!["proteinG"])
        assertEquals(800.0, days[0]!!["sodiumMg"])
        assertEquals(null, days[0]!!["fiberG"], "a nutrient no entry recorded is a gap, not 0 g")
        assertNull(days[1])
        assertEquals(300.0, days[2]!!["kcal"])
        assertEquals(0.0, days[2]!!["sugarG"], "a recorded 0 is kept")
        assertNull(days[2]!!["sodiumMg"], "other nutrients only when an entry reported them")
    }

    @Test
    fun `rows are the main five plus nutrients with a goal or limit, limits win over goals`() {
        val goals = NutritionTrends.goals(120.0, 200.0, 60.0, mapOf("ironMg" to 18.0, "sodiumMg" to 1.0), mapOf("sodiumMg" to 2300.0))
        assertEquals(NutritionTrends.Goal(2300.0, true), goals["sodiumMg"])
        assertEquals(NutritionTrends.Goal(120.0, false), goals["proteinG"])
        assertEquals(listOf("proteinG", "carbsG", "fatG", "fiberG", "sugarG", "sodiumMg", "ironMg"), NutritionTrends.rows(goals).map { it.key })
    }
}
