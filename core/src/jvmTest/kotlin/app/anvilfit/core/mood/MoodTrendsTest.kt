// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.mood

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/** The website's Mood page numbers (web/src/lib/mood.ts), from core so the phone shows the same. */
class MoodTrendsTest {
    private val tz = TimeZone.of("Pacific/Auckland")
    private var n = 0
    private fun rec(kind: String, start: String, end: String? = null, payload: JsonObject = JsonObject(emptyMap())) =
        SyncRecord("r${n++}", kind, Provenance.anvilfit(), Instant.parse(start), end?.let(Instant::parse), payload, false, 1, 1, Instant.parse(start), "test")
    private fun mood(start: String, m: Int, energy: Int? = null, stress: Int? = null, symptoms: List<String> = emptyList()) =
        rec(RecordKinds.MOOD, start, payload = Payloads.encode(Payloads.Mood.serializer(), Payloads.Mood(m, energy, stress, symptoms)))

    @Test
    fun `check-ins by local day, each day weighing the same`() {
        // 2026-12-01T20:00Z is the 2nd in Auckland; two check-ins that day, one on the 3rd.
        val days = MoodTrends.days(listOf(
            mood("2026-12-02T22:00:00Z", 5), mood("2026-12-01T20:00:00Z", 2, energy = 2, symptoms = listOf("Tired")),
            mood("2026-12-02T01:00:00Z", 4, energy = 4, stress = 3, symptoms = listOf("tired ", "Headache")),
            rec(RecordKinds.STEPS, "2026-12-02T01:00:00Z"),
        ), tz)
        assertEquals(listOf(LocalDate(2026, 12, 2), LocalDate(2026, 12, 3)), days.map { it.date })
        assertEquals(3.0, days[0].avg)
        val s = MoodTrends.stats(days)
        assertEquals(4.0, s.avgMood) // (3 + 5) / 2, not (2 + 4 + 5) / 3
        assertEquals(3.0, s.avgEnergy)
        assertEquals(3.0, s.avgStress)
        assertEquals(3, s.checkIns); assertEquals(2, s.days)
        assertEquals(listOf("Tired" to 2, "Headache" to 1), s.symptoms)
    }

    @Test
    fun `comparisons need two groups with enough days`() {
        val days = (1..6).map { d -> MoodTrends.Day(LocalDate(2026, 12, d), listOf(MoodTrends.Entry("m$d", Instant.parse("2026-12-0${d}T00:00:00Z"), Payloads.Mood(if (d % 2 == 0) 5 else 2)))) }
        val trained = days.filter { it.date.day % 2 == 0 }.map { it.date }.toSet()
        val w = MoodTrends.byWorkout(days, trained)!!
        assertEquals(listOf(MoodTrends.DayKind.WORKOUT to 5.0, MoodTrends.DayKind.REST to 2.0), w.map { it.group to it.avg })
        // Only two workout days: not enough (three needed) to compare.
        assertNull(MoodTrends.byWorkout(days, trained.take(2).toSet()))
        val nights = mapOf(LocalDate(2026, 12, 1) to 5L * 60, LocalDate(2026, 12, 3) to 5L * 60, LocalDate(2026, 12, 2) to 8L * 60 + 10, LocalDate(2026, 12, 4) to 9L * 60)
        assertEquals(listOf(MoodTrends.SleepGroup.UNDER_6 to 2.0, MoodTrends.SleepGroup.OVER_8 to 5.0), MoodTrends.bySleep(days, nights)!!.map { it.group to it.avg })
    }

    @Test
    fun `a night belongs to the day it ends in`() {
        val nights = MoodTrends.nights(listOf(rec(RecordKinds.SLEEP_SESSION, "2026-12-01T10:30:00Z", "2026-12-01T18:00:00Z")), tz)
        assertEquals(mapOf(LocalDate(2026, 12, 2) to 450L), nights)
        assertEquals(MoodTrends.SleepGroup.FROM_7_TO_8, MoodTrends.sleepGroup(450))
    }
}
