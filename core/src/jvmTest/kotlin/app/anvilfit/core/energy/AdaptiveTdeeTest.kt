// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import app.anvilfit.core.fake.FakeDataGenerator
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import app.anvilfit.core.model.MeasurementType
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdaptiveTdeeTest {
    private val start = LocalDate(2026, 1, 1)

    @Test
    fun `recovers the true TDEE from generated data`() {
        val data = FakeDataGenerator(seed = 7).generate(start, days = 120, trueTdee = 2700.0)
        val tz = TimeZone.UTC
        val intake = data.nutrition
            .groupBy { it.time.toLocalDateTime(tz).date }
            .map { (date, entries) -> IntakeDay(date, entries.sumOf { it.kcal }) }
        val weights = data.measurements
            .filter { it.type == MeasurementType.WEIGHT }
            .associate { it.time.toLocalDateTime(tz).date to it.value }
        val trend = WeightTrend().compute(weights)

        val estimates = AdaptiveTdee().compute(
            intake, trend,
            from = start, to = start.plus(DatePeriod(days = 119)),
            fallback = { 2300.0 }, // deliberately wrong, to prove the estimate moves away from it
        )
        val last = estimates.last()
        assertEquals(TdeeSource.ADAPTIVE, last.source)
        assertTrue(abs(last.kcal - 2700.0) < 150, "estimate ${last.kcal} too far from 2700")
    }

    @Test
    fun `uses fallback without enough logged days`() {
        val intake = (0 until 5).map { IntakeDay(start.plus(DatePeriod(days = it)), 2000.0) }
        val trend = (0 until 30).associate { start.plus(DatePeriod(days = it)) to 80.0 }
        val est = AdaptiveTdee().compute(intake, trend, start.plus(DatePeriod(days = 20)), start.plus(DatePeriod(days = 25))) { 2400.0 }
        assertTrue(est.all { it.source == TdeeSource.FALLBACK && it.kcal == 2400.0 })
    }

    @Test
    fun `incomplete days are ignored`() {
        val days = (0 until 40).map {
            val date = start.plus(DatePeriod(days = it))
            // Every third day is a half-logged day; it must not drag the estimate down.
            if (it % 3 == 0) IntakeDay(date, 800.0, complete = false) else IntakeDay(date, 2500.0)
        }
        val trend = (0 until 40).associate { start.plus(DatePeriod(days = it)) to 80.0 }
        val est = AdaptiveTdee(maxDailyChangeKcal = 10_000.0).compute(days, trend, start.plus(DatePeriod(days = 39)), start.plus(DatePeriod(days = 39))) { 2500.0 }
        assertEquals(2500.0, est.single().rawKcal!!, 0.001)
    }

    @Test
    fun `estimate moves gradually`() {
        val days = (0 until 60).map { IntakeDay(start.plus(DatePeriod(days = it)), 3200.0) }
        val trend = (0 until 60).associate { start.plus(DatePeriod(days = it)) to 80.0 }
        val est = AdaptiveTdee().compute(days, trend, start.plus(DatePeriod(days = 30)), start.plus(DatePeriod(days = 40))) { 2500.0 }
        est.zipWithNext().forEach { (a, b) -> assertTrue(abs(b.kcal - a.kcal) <= 50.0 + 1e-9) }
    }
}
