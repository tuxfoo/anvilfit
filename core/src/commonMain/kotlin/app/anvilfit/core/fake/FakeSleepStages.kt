// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.fake

import app.anvilfit.core.sync.Payloads
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Made-up but plausible sleep stages for a night: about 90-minute cycles of light → deep → light → REM,
 * with more deep sleep early in the night, longer REM towards morning, and a few short awakenings.
 * The same night always gets the same stages (seeded by its start).
 */
object FakeSleepStages {
    fun of(start: Instant, end: Instant): List<Payloads.SleepStage> {
        val rnd = Random(start.epochSeconds)
        val out = ArrayList<Payloads.SleepStage>()
        var t = start
        fun add(stage: String, min: Int) {
            if (t >= end || min < 2) return
            val until = minOf(end, t + min.minutes)
            out += Payloads.SleepStage(t, until, stage)
            t = until
        }
        add("AWAKE", rnd.nextInt(3, 12)) // falling asleep
        var cycle = 0
        while (t < end) {
            add("LIGHT", rnd.nextInt(15, 30))
            // Little or no deep sleep late in the night; no slivers.
            (45 - 12 * cycle + rnd.nextInt(-8, 8)).let { if (it >= 5) add("DEEP", it) }
            add("LIGHT", rnd.nextInt(10, 25))
            add("REM", 10 + 9 * cycle + rnd.nextInt(0, 10))
            if (rnd.nextDouble() < 0.4) add("AWAKE", rnd.nextInt(2, 7))
            cycle++
        }
        return out
    }
}
