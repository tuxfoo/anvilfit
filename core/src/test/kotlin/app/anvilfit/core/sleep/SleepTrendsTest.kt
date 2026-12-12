// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.sleep

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sleep.SleepTrends.Part
import app.anvilfit.core.sleep.SleepTrends.Stage
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.addJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** The website's Sleep page numbers (web/src/lib/sleep.ts), from core so the phone shows the same. */
class SleepTrendsTest {
    private val tz = TimeZone.of("Pacific/Auckland")
    private var n = 0
    private fun at(d: Int, h: Int, m: Int = 0): Instant = LocalDateTime(2026, 12, d, h, m).toInstant(tz)
    private fun sleep(start: Instant, end: Instant, stages: List<Triple<Instant, Instant, String>> = emptyList()): SyncRecord {
        val payload = if (stages.isEmpty()) JsonObject(emptyMap()) else buildJsonObject {
            put("stages", buildJsonArray { for ((a, b, s) in stages) addJsonObject { put("start", a.toString()); put("end", b.toString()); put("stage", s) } })
        }
        return SyncRecord("s${n++}", RecordKinds.SLEEP_SESSION, Provenance.anvilfit(), start, end, payload, false, 1, 1, start, "test")
    }
    /** 8 h in bed from 23:00 on [d]: 24 min awake, 100 deep, 100 REM, the rest light. */
    private fun stagedNight(d: Int): SyncRecord {
        val a = at(d, 23)
        fun t(min: Int) = Instant.fromEpochMilliseconds(a.toEpochMilliseconds() + min * 60_000L)
        return sleep(a, t(480), listOf(Triple(t(0), t(24), "AWAKE"), Triple(t(24), t(124), "DEEP"), Triple(t(124), t(224), "REM"), Triple(t(224), t(480), "LIGHT")))
    }

    @Test
    fun `pieces close together make one night, a nap is added but doesn't move bedtime`() {
        val nights = SleepTrends.nights(listOf(sleep(at(2, 2, 30), at(2, 7)), sleep(at(1, 23), at(2, 2)), sleep(at(2, 14), at(2, 14, 30))), tz)
        assertEquals(1, nights.size)
        val x = nights.single()
        assertEquals(LocalDate(2026, 12, 2), x.date)
        assertEquals(at(1, 23) to at(2, 7), x.start to x.end)
        assertEquals(480.0, x.asleepMin)
        assertEquals(emptyMap(), x.minutes)
    }

    @Test
    fun `of two copies of a night, the one with stages counts`() {
        val staged = stagedNight(1)
        val copy = sleep(staged.startTime, staged.endTime!!)
        val x = SleepTrends.nights(listOf(copy, staged), tz).single()
        assertEquals(456.0, x.asleepMin)
        assertEquals(480.0, x.inBedMin)
        assertEquals(mapOf(Stage.AWAKE to 24.0, Stage.DEEP to 100.0, Stage.REM to 100.0, Stage.LIGHT to 256.0), x.minutes)
    }

    @Test
    fun `bed and wake times average round the clock`() {
        val nights = SleepTrends.nights(listOf(sleep(at(1, 23), at(2, 7)), sleep(at(3, 1), at(3, 9))), tz)
        val s = SleepTrends.stats(nights, tz)!!
        assertEquals(960, s.pivot) // middle of the nights 04:00, so measured from 16:00
        assertEquals(0, SleepTrends.clockMinutes(s.avgBed!!, s.pivot)) // midnight
        assertEquals(8 * 60, SleepTrends.clockMinutes(s.avgWake!!, s.pivot))
        assertEquals(60.0, s.bedSpreadMin!!, 1e-9)
        assertEquals(0, s.stagedNights)
    }

    @Test
    fun `scores leave out what can't be judged and scale the rest`() {
        val good = SleepTrends.score(SleepTrends.nights(listOf(stagedNight(1)), tz).single(), emptyList(), tz)
        assertEquals(100, good.score)
        assertEquals(listOf(Part.REGULARITY), good.missing)
        assertEquals(listOf(44, 5), good.parts.drop(1).map { it.pct })

        // 5½ h without stages, an hour after the usual bedtime: (25 + 13.3) / 70.
        val list = SleepTrends.nights((1..3).map { sleep(at(it, 22), at(it + 1, 5, 30)) } + sleep(at(4, 23), at(5, 4, 30)), tz)
        val scores = SleepTrends.scoreNights(list, tz)
        val last = scores.getValue(LocalDate(2026, 12, 5))
        assertEquals(55, last.score)
        val reg = last.parts.single { it.part == Part.REGULARITY }
        assertEquals(60, reg.offMin); assertEquals(true, reg.later); assertEquals(22 * 60, reg.usualMin)
        assertEquals(SleepTrends.Rating.FAIR, SleepTrends.rating(last.score))
    }
}
