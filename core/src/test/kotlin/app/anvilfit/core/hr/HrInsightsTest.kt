// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.hr

import app.anvilfit.core.energy.Sex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HrInsightsTest {
    private fun input(resting: List<Int>, zones: Map<Int, Int> = emptyMap(), workouts: Int = 0, peak: Int? = null, age: Int? = 30, sex: Sex? = Sex.MALE) =
        HrInsightInput(age, sex, resting, zones, workouts, maxHr = 187, maxHrEstimated = true, peakObserved = peak, elevatedThisWeek = 0)

    private fun keys(i: HrInsightInput) = HrInsights.build(i).associateBy { it.key }

    @Test
    fun `resting bands depend on age and sex`() {
        assertEquals(HrInsights.RestingBand.ATHLETE, HrInsights.restingBand(52, 30, Sex.MALE))
        assertEquals(HrInsights.RestingBand.EXCELLENT, HrInsights.restingBand(62, 30, Sex.FEMALE))
        assertEquals(HrInsights.RestingBand.POOR, HrInsights.restingBand(90, 70, Sex.MALE))
        assertEquals(HrInsights.RestingBand.AVERAGE, HrInsights.restingBand(72, 50, Sex.MALE))
    }

    @Test
    fun `athletic resting rate is praised, rising trend is flagged`() {
        val k = keys(input(List(21) { 47 } + List(7) { 53 }))
        assertEquals(InsightLevel.GOOD, k.getValue("resting-band").level)
        assertTrue("athlete" in k.getValue("resting-band").title)
        assertEquals(InsightLevel.WATCH, k.getValue("resting-rising").level)
    }

    @Test
    fun `very high resting rate suggests a doctor`() {
        assertEquals(InsightLevel.SEE_DOCTOR, keys(input(List(7) { 105 })).getValue("resting-high").level)
    }

    @Test
    fun `weekly minutes and hard training`() {
        val k = keys(input(emptyList(), zones = mapOf(2 to 20 * 60, 4 to 50 * 60, 5 to 20 * 60), workouts = 4))
        assertEquals(InsightLevel.GOOD, k.getValue("activity-goal").level) // 20 + 2*70 = 160
        assertTrue("mostly-hard" in k)
        assertTrue(keys(input(emptyList(), zones = mapOf(2 to 30 * 60), workouts = 1)).getValue("activity-goal").title.startsWith("120 more"))
    }

    @Test
    fun `peak above max suggests updating zones and no profile asks for one`() {
        assertTrue("max-hr" in keys(input(emptyList(), peak = 195)))
        assertTrue("Settings" in keys(input(List(7) { 60 }, age = null, sex = null)).getValue("resting-level").text)
    }
}
