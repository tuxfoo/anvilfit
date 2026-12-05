// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.activity

import app.anvilfit.core.model.CaloriesInterval
import app.anvilfit.core.model.CaloriesKind
import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.model.StepsInterval
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class SessionMetricsTest {
    private val t0 = Instant.parse("2026-03-02T07:00:00Z")
    private val watch = Provenance("watch")
    private val runner = Provenance("runner")

    @Test
    fun `steps come from the watch intervals inside the session window`() {
        val run = ExerciseSession("r", t0 + 30.minutes, t0 + 60.minutes, ExerciseType.RUNNING, provenance = runner)
        val steps = listOf(
            StepsInterval(t0, t0 + 1.hours, 6000, watch),           // half overlaps → 3000
            StepsInterval(t0 + 1.hours, t0 + 2.hours, 900, watch),  // outside
        )
        assertEquals(3000, SessionMetrics.stepsDuring(run, steps))
    }

    @Test
    fun `active calories fall back to intervals from the same app`() {
        val run = ExerciseSession("r", t0, t0 + 30.minutes, ExerciseType.RUNNING, provenance = runner)
        val cals = listOf(
            CaloriesInterval(t0, t0 + 30.minutes, 300.0, CaloriesKind.ACTIVE, runner),
            CaloriesInterval(t0, t0 + 30.minutes, 999.0, CaloriesKind.ACTIVE, watch),
            CaloriesInterval(t0, t0 + 30.minutes, 400.0, CaloriesKind.TOTAL, runner),
        )
        assertEquals(300.0, SessionMetrics.activeKcal(run, cals), 0.001)
        assertEquals(123.0, SessionMetrics.activeKcal(run.copy(activeKcal = 123.0), cals), 0.001)
    }

    @Test
    fun `daily energy adds session active calories to BMR only`() {
        assertEquals(1800.0 + 300 + 380, DailyEnergy.expenditure(1800.0, listOf(300.0, 380.0)), 0.001)
    }
}
