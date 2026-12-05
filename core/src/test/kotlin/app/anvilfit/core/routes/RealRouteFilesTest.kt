// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.routes

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opt-in check against real files from devices and apps: set ANVILFIT_ROUTE_SAMPLES to a folder.
 * Prints totals only (never coordinates), so the output is safe to share. No files are kept in the repo.
 */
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
        }
    }
}
