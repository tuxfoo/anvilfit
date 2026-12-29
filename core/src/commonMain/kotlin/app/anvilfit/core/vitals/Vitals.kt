// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.vitals

import app.anvilfit.core.text.decimal
import app.anvilfit.core.model.UnitSystem
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.Payloads.VitalType
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncRecord

/**
 * Vital signs as the website's Vitals page shows them (web/src/lib/vitals.ts): the order, units in the
 * person's unit system, how many decimals, and a period's average and range. Numbers only: no
 * judgements of what's healthy. Names and detail words are left to each app.
 */
object Vitals {
    private const val MGDL_PER_MMOL = 18.016

    /** In the order the page shows them. */
    val ORDER = listOf(
        VitalType.HRV_RMSSD, VitalType.VO2_MAX, VitalType.BLOOD_PRESSURE, VitalType.BLOOD_GLUCOSE, VitalType.OXYGEN_SATURATION,
        VitalType.RESPIRATORY_RATE, VitalType.BODY_TEMPERATURE, VitalType.BASAL_BODY_TEMPERATURE, VitalType.SKIN_TEMPERATURE_DELTA,
    )

    private fun isTemp(t: VitalType) = t == VitalType.BODY_TEMPERATURE || t == VitalType.BASAL_BODY_TEMPERATURE

    fun unit(t: VitalType, units: UnitSystem): String = when (t) {
        VitalType.HRV_RMSSD -> "ms"
        VitalType.BLOOD_PRESSURE -> "mmHg"
        VitalType.BLOOD_GLUCOSE -> if (units == UnitSystem.IMPERIAL) "mg/dL" else "mmol/L"
        VitalType.OXYGEN_SATURATION -> "%"
        VitalType.RESPIRATORY_RATE -> "/min"
        VitalType.VO2_MAX -> "mL/kg/min"
        else -> if (units == UnitSystem.IMPERIAL) "°F" else "°C"
    }

    /** A stored value (SI) in the person's units. */
    fun convert(t: VitalType, v: Double, units: UnitSystem): Double = when {
        units != UnitSystem.IMPERIAL -> v
        t == VitalType.BLOOD_GLUCOSE -> v * MGDL_PER_MMOL
        isTemp(t) -> v * 9 / 5 + 32
        t == VitalType.SKIN_TEMPERATURE_DELTA -> v * 9 / 5 // a difference, not a temperature
        else -> v
    }

    fun digits(t: VitalType, units: UnitSystem): Int = when {
        t == VitalType.BLOOD_GLUCOSE -> if (units == UnitSystem.IMPERIAL) 0 else 1
        isTemp(t) || t == VitalType.SKIN_TEMPERATURE_DELTA || t == VitalType.RESPIRATORY_RATE || t == VitalType.VO2_MAX -> 1
        else -> 0
    }

    /** "122/79", "5.4", "+0.3" (with " mmHg" and so on when [withUnit]); [num] writes a number with so many decimals. */
    fun format(p: Payloads.Vital, units: UnitSystem, withUnit: Boolean = true, num: (Double, Int) -> String = { x, d -> decimal(x, d) }): String {
        val d = digits(p.type, units)
        fun f(v: Double) = num(convert(p.type, v, units), d)
        val sign = if (p.type == VitalType.SKIN_TEMPERATURE_DELTA && p.value > 0) "+" else ""
        val v2 = p.value2
        val main = if (p.type == VitalType.BLOOD_PRESSURE && v2 != null) "${f(p.value)}/${f(v2)}" else "$sign${f(p.value)}"
        return if (withUnit) "$main ${unit(p.type, units)}" else main
    }

    /** What the source knew about a reading ("FASTING", "CAPILLARY_BLOOD"), for the app to word; not the baseline or "GENERAL". */
    fun details(p: Payloads.Vital): List<String> = p.details.filterKeys { it != "baseline" }.values.filter { it != "GENERAL" && it.isNotBlank() }

    data class Reading(val record: SyncRecord, val vital: Payloads.Vital)

    /** Readings by type (broken ones skipped), oldest first, types in [ORDER]. */
    fun byType(records: List<SyncRecord>): Map<VitalType, List<Reading>> {
        val all = records.filter { it.kind == RecordKinds.VITAL && !it.deleted }
            .mapNotNull { r -> runCatching { Payloads.decode(Payloads.Vital.serializer(), r) }.getOrNull()?.let { Reading(r, it) } }
            .groupBy { it.vital.type }
        return ORDER.mapNotNull { t -> all[t]?.sortedBy { it.record.startTime }?.let { t to it } }.toMap()
    }

    /** Average, lowest and highest, in the person's units. */
    data class Range(val avg: Double, val lo: Double, val hi: Double)
    /** [second]: diastolic, for blood pressure. */
    data class Stats(val main: Range, val second: Range?)

    fun stats(list: List<Payloads.Vital>, units: UnitSystem): Stats? {
        if (list.isEmpty()) return null
        fun range(xs: List<Double>) = Range(xs.average(), xs.min(), xs.max())
        val v2 = list.mapNotNull { p -> p.value2?.let { convert(p.type, it, units) } }
        return Stats(range(list.map { convert(it.type, it.value, units) }), v2.takeIf { it.isNotEmpty() }?.let(::range))
    }
}
