// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.vitals

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.Payloads.VitalType
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** The website's Vitals page numbers (web/src/lib/vitals.ts), from core so the phone shows the same. */
class VitalsTest {
    private val num = { x: Double, d: Int -> java.lang.String.format(java.util.Locale.ROOT, "%.${d}f", x) }

    @Test
    fun `values in the person's units`() {
        val bp = Payloads.Vital(VitalType.BLOOD_PRESSURE, 122.0, 79.4)
        assertEquals("122/79 mmHg", Vitals.format(bp, UnitSystem.METRIC, num = num))
        val glucose = Payloads.Vital(VitalType.BLOOD_GLUCOSE, 5.4)
        assertEquals("5.4 mmol/L", Vitals.format(glucose, UnitSystem.METRIC, num = num))
        assertEquals("97 mg/dL", Vitals.format(glucose, UnitSystem.IMPERIAL, num = num))
        assertEquals("98.6", Vitals.format(Payloads.Vital(VitalType.BODY_TEMPERATURE, 37.0), UnitSystem.IMPERIAL, withUnit = false, num = num))
        // A change in skin temperature converts as a difference, with its sign.
        assertEquals("+0.5 °F", Vitals.format(Payloads.Vital(VitalType.SKIN_TEMPERATURE_DELTA, 0.3, details = mapOf("baseline" to "33.1")), UnitSystem.IMPERIAL, num = num))
    }

    @Test
    fun `readings by type in page order, with the average and range`() {
        var n = 0
        fun rec(v: Payloads.Vital, t: String) = SyncRecord("v${n++}", RecordKinds.VITAL, Provenance.anvilfit(), Instant.parse(t), null,
            Payloads.encode(Payloads.Vital.serializer(), v), false, 1, 1, Instant.parse(t), "test")
        val by = Vitals.byType(listOf(
            rec(Payloads.Vital(VitalType.BLOOD_PRESSURE, 130.0, 85.0), "2026-12-02T08:00:00Z"),
            rec(Payloads.Vital(VitalType.HRV_RMSSD, 40.0), "2026-12-01T06:00:00Z"),
            rec(Payloads.Vital(VitalType.BLOOD_PRESSURE, 120.0, 75.0, mapOf("position" to "SITTING", "location" to "GENERAL")), "2026-12-01T08:00:00Z"),
        ))
        assertEquals(listOf(VitalType.HRV_RMSSD, VitalType.BLOOD_PRESSURE), by.keys.toList())
        val bp = by.getValue(VitalType.BLOOD_PRESSURE)
        assertEquals(listOf(120.0, 130.0), bp.map { it.vital.value })
        assertEquals(listOf("SITTING"), Vitals.details(bp.first().vital))
        val s = Vitals.stats(bp.map { it.vital }, UnitSystem.METRIC)!!
        assertEquals(Vitals.Range(125.0, 120.0, 130.0), s.main)
        assertEquals(Vitals.Range(80.0, 75.0, 85.0), s.second)
    }
}
