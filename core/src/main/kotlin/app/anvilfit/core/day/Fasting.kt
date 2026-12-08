// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.day

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * Fasting, as the website's fasting card does it: a fast record runs from its start until it's
 * ended (its end time), aiming for a goal in hours.
 */
object Fasting {
    /** Goals offered, in hours. */
    val PRESETS = listOf(12.0, 14.0, 16.0, 18.0, 20.0, 24.0, 36.0)

    /** The goals to choose from: the presets and the account's own default. */
    fun goals(default: Double): List<Double> = (PRESETS + default).distinct().sorted()

    /** A new fast from [start] aiming for [goalHours]. */
    fun start(id: String, start: Instant, goalHours: Double): SyncChange =
        SyncChange(id, RecordKinds.FAST, Provenance.anvilfit(), start, null, Payloads.encode(Payloads.Fast.serializer(), Payloads.Fast(goalHours)))

    /** [fast] ended at [at] (not before it began). Null when it isn't a running AnvilFit fast. */
    fun end(fast: SyncRecord, at: Instant): SyncChange? {
        if (fast.kind != RecordKinds.FAST || fast.deleted || fast.endTime != null || fast.provenance.isExternal) return null
        return SyncChange(fast.id, fast.kind, fast.provenance, fast.startTime, maxOf(at, fast.startTime), fast.payload,
            baseVersion = fast.version.takeIf { it > 0 })
    }

    /** When a fast from [start] reaches [goalHours]. */
    fun goalAt(start: Instant, goalHours: Double): Instant = start + goalHours.hours

    /** How far through the goal, 0 to 1. */
    fun progress(start: Instant, goalHours: Double, now: Instant): Float =
        ((now - start) / goalHours.hours).toFloat().coerceIn(0f, 1f)
}
