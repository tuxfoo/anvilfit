// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opt-in check against real files from devices and apps: set ANVILFIT_ROUTE_SAMPLES to a folder.
 * Prints totals only (never coordinates), so the output is safe to share. No files are kept in the repo.
 */
private fun app.anvilfit.core.model.HeartRateSample.t() = time

class RealRouteFilesTest {
    @Test
    fun `real files parse`() {
        val dir = System.getenv("ANVILFIT_ROUTE_SAMPLES")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val files = dir.listFiles()!!.filter { it.isFile }.sortedBy { it.name }
        for (f in files) {
            val r = RouteFiles.parse(f.name, f.readBytes())
            val w = RouteImport.toWorkout(r)
            val mins = (w.end - w.start).inWholeSeconds / 60.0
            val hr = w.heartRate?.samples?.map { it.bpm }
            println(
                "%-5s %-8s pts=%5d stored=%5d dist=%7.1f m  climb=%s  dur=%.1f min  kcal=%s  hr n=%d avg=%s max=%s  title=%s".format(
                    r.format, w.session.type, r.points.size, w.session.route.size, w.session.distanceM ?: 0.0,
                    w.session.elevationGainM, mins, w.session.activeKcal, hr?.size ?: 0, hr?.average()?.toInt(), hr?.max(),
                    if (w.session.title != null) "yes" else "no",
                ),
            )
            assertTrue(r.points.size > 10)
            val session = app.anvilfit.core.model.ExerciseSession(
                "x", w.start, w.end, w.session.type, route = w.session.route.map { app.anvilfit.core.model.RoutePoint(it.t, it.lat, it.lon, it.alt) },
                provenance = app.anvilfit.core.model.Provenance("test"),
            )
            val hrSamples = w.heartRate?.samples.orEmpty().map { app.anvilfit.core.model.HeartRateSample(it.t, it.bpm, session.provenance) }
            val d = app.anvilfit.core.hr.WorkoutAnalysis.analyze(session, hrSamples, emptyList(), app.anvilfit.core.hr.HrZones(185))
            val gaps = hrSamples.zipWithNext { a, b -> (b.t() - a.t()).inWholeSeconds }
            val cad = w.cadence?.samples?.map { it.rate }?.filter { it > 0 }
            println("      cadence ${w.cadenceKind ?: "none"} n=${cad?.size ?: 0} avg=${cad?.average()?.toInt()}")
            println("      zones(s)=${d.zones.map { it.seconds }} total=${d.zones.sumOf { it.seconds }} of ${d.durationS}s  hr gap median=${gaps.sorted().getOrNull(gaps.size / 2)}s max=${gaps.maxOrNull()}s  avg=${d.avgHr} drawn=${d.heartRate.size}  splits=${d.splitsKm.map { it.seconds }}")
        }
    }
}
