// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.tasks

import app.anvilfit.core.text.decimal
import app.anvilfit.core.text.integer
import app.anvilfit.core.media.StoredFile
import app.anvilfit.core.model.UnitSystem
import kotlinx.serialization.Serializable
import kotlin.math.floor
import kotlin.math.roundToLong

/*
 * A member's tasks as apps receive them from GET /tasks/day, and how results are shown and typed in
 * (the same rules as the website's lib/tasks.ts), for the phone apps. The server keeps its own,
 * fuller types; these hold only what a member's app needs.
 */

/** What the member records. Values are seconds (time), reps, metres (distance), kg (weight), or [unit]. */
@Serializable
data class Measure(val kind: String, val unit: String? = null, val better: String = "higher", val timerSeconds: Int? = null)

@Serializable
data class TaskPart(
    val id: String = "",
    val title: String,
    val details: String? = null,
    val measure: Measure? = null,
    /** The library exercise (from a workout), and what to do of it. */
    val exerciseId: String? = null,
    val target: app.anvilfit.core.exercises.ExerciseTarget? = null,
)

/** A recorded result or ticked-off part; [part] is "" for the task itself. */
@Serializable
data class TaskResult(val part: String, val value: Double? = null)

@Serializable
data class TaskPerson(val id: String, val email: String = "", val displayName: String = "") {
    val name get() = displayName.ifBlank { email }
}

@Serializable
data class AutoCheck(val kind: String, val target: Int? = null)

@Serializable
data class TaskInfo(
    val id: String,
    val title: String,
    val details: String? = null,
    val createdBy: TaskPerson? = null,
    val date: String,
    val repeat: String,
    val auto: AutoCheck? = null,
    val weekdays: List<Int> = emptyList(),
    val measure: Measure? = null,
    val parts: List<TaskPart> = emptyList(),
    val personal: Boolean = false,
    /** Repeats until this day (yyyy-mm-dd), if it ends. */
    val until: String? = null,
    /** Pictures the coach attached (media ids, readable by everyone the task reaches). */
    val photos: List<String> = emptyList(),
    val files: List<StoredFile> = emptyList(),
    val members: List<TaskPerson> = emptyList(),
    val groups: List<TaskGroup> = emptyList(),
    // Older servers returned only the single recipient.
    val member: TaskPerson? = null,
    val group: TaskGroup? = null,
) {
    val recipients get() = members.ifEmpty { listOfNotNull(member) }
    val recipientGroups get() = groups.ifEmpty { listOfNotNull(group) }
    val audience get() = Audience(recipients.map { it.id }, recipientGroups.map { it.id })
}

/** One task on one day. [id] identifies this day's instance (results and ticks go to it). */
@Serializable
data class TaskDay(
    val id: String,
    val task: TaskInfo,
    val day: String,
    val done: Boolean,
    val auto: Boolean = false,
    val progress: Int? = null,
    val streak: Int? = null,
    val results: List<TaskResult> = emptyList(),
    val previous: Map<String, Double> = emptyMap(),
    val best: Map<String, Double> = emptyMap(),
    val notShared: Boolean = false,
) {
    /** The recorded value for [part] ("" for the task), or null. */
    fun result(part: String = ""): Double? = results.firstOrNull { it.part == part }?.value
    /** Whether [part] has been ticked off or has a result. */
    fun partDone(part: String): Boolean = results.any { it.part == part }
    /** Ticked by hand: no result to record, no parts, and not ticked by the day's data. */
    val simple get() = task.measure == null && task.parts.isEmpty() && task.auto == null
}

/** A member's own task as it's sent (POST and PUT /tasks/mine). Everything is replaced, so [from] keeps all there was. */
@Serializable
data class OwnTask(
    val title: String,
    val details: String? = null,
    val date: String,
    val repeat: String = "ONCE",
    val until: String? = null,
    val auto: AutoCheck? = null,
    val weekdays: List<Int> = emptyList(),
    val measure: Measure? = null,
    val parts: List<TaskPart> = emptyList(),
    val photos: List<String> = emptyList(),
    val files: List<StoredFile> = emptyList(),
) {
    val canAuto get() = repeat != "WEEKLY" && measure == null && parts.isEmpty()

    private fun Measure?.valid() = this == null ||
        ((kind != "number" || !unit.isNullOrBlank()) && (timerSeconds == null || timerSeconds in TIMER))

    /** Enough filled in to send (the server checks again). */
    val complete: Boolean get() = title.isNotBlank() && (repeat != "DAYS" || weekdays.isNotEmpty()) &&
        (repeat == "ONCE" || until == null || until >= date) &&
        (if (parts.isEmpty()) measure.valid() else parts.size <= MAX_PARTS && parts.all { it.title.isNotBlank() && it.measure.valid() }) &&
        (!canAuto || auto?.kind != "steps" || auto.target in 100..100_000)

    /** Without answers to questions that no longer apply (an end date on a task that comes once). */
    private fun Measure.trimUnit() = copy(unit = unit?.trim().takeIf { kind == "number" })

    fun tidy() = copy(
        auto = auto.takeIf { canAuto },
        parts = parts.map { it.copy(title = it.title.trim(), measure = it.measure?.trimUnit()) },
        title = title.trim(), details = details?.trim()?.ifEmpty { null }, until = until.takeIf { repeat != "ONCE" },
        weekdays = if (repeat == "DAYS") weekdays else emptyList(),
        measure = measure?.trimUnit().takeIf { parts.isEmpty() },
    )

    companion object {
        const val MAX_PARTS = 20
        /** Seconds a task's timer may run. */
        val TIMER = 5..3600
        fun from(t: TaskInfo) = OwnTask(t.title, t.details, t.date, t.repeat, t.until, t.auto, t.weekdays, t.measure, t.parts, t.photos, t.files)
    }
}

/** For POST /tasks/{id}/result. done = false clears it. */
@Serializable
data class ResultRequest(val part: String = "", val value: Double? = null, val done: Boolean = true)

@Serializable
data class DoneRequest(val done: Boolean)

object TaskResults {
    private const val MILE_M = 1609.344
    private const val LB_KG = 0.45359237

    /** The unit a value is typed in. */
    fun inputUnit(m: Measure, units: UnitSystem): String = when (m.kind) {
        "time" -> "m:ss"
        "reps" -> "reps"
        "distance" -> if (units == UnitSystem.IMPERIAL) "mi" else "km"
        "weight" -> if (units == UnitSystem.IMPERIAL) "lb" else "kg"
        else -> m.unit.orEmpty()
    }

    /** "1:45", "32 reps", "1.20 km", "60.0 kg", "12 laps". */
    fun format(m: Measure?, v: Double?, units: UnitSystem): String {
        if (v == null || m == null) return "—"
        return when (m.kind) {
            "time" -> {
                val s = v.roundToLong(); val h = s / 3600; val mi = (s % 3600) / 60; val sec = s % 60
                val minutes = if (h > 0) "${integer(h)}:${integer(mi, minDigits = 2)}" else integer(mi)
                "$minutes:${integer(sec, minDigits = 2)}"
            }
            "reps" -> "${whole(v)} reps"
            "distance" -> if (units == UnitSystem.IMPERIAL) "${decimal(v / MILE_M, 2)} mi" else "${decimal(v / 1000, 2)} km"
            "weight" -> if (units == UnitSystem.IMPERIAL) "${decimal(v / LB_KG, 1)} lb" else "${decimal(v, 1)} kg"
            else -> "${if (v == floor(v)) whole(v) else decimal(v, 2)} ${m.unit.orEmpty()}".trim()
        }
    }

    /** What the member typed, as the stored value; null if it doesn't make sense. "1:45" or "105" for a time. */
    fun parse(m: Measure, text: String, units: UnitSystem): Double? {
        val t = text.trim().replace(',', '.')
        if (t.isEmpty()) return null
        if (m.kind == "time") {
            if (!Regex("^\\d+(:\\d{1,2}){0,2}(\\.\\d+)?$").matches(t)) return null
            return t.split(':').fold(0.0) { acc, p -> acc * 60 + p.toDouble() }
        }
        val n = t.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 } ?: return null
        return when (m.kind) {
            "distance" -> n * (if (units == UnitSystem.IMPERIAL) MILE_M else 1000.0)
            "weight" -> if (units == UnitSystem.IMPERIAL) n * LB_KG else n
            else -> n
        }
    }

    /** The value as it would be typed back in, for editing. */
    fun input(m: Measure, v: Double, units: UnitSystem): String = when (m.kind) {
        "time" -> format(m, v, units)
        "distance" -> trimZeros(decimal(v / (if (units == UnitSystem.IMPERIAL) MILE_M else 1000.0), 3))
        "weight" -> trimZeros(decimal(if (units == UnitSystem.IMPERIAL) v / LB_KG else v, 1))
        else -> if (v == floor(v)) whole(v) else v.toString()
    }

    private fun whole(v: Double) = integer(v.roundToLong(), grouped = true)
    private fun trimZeros(s: String) = if ('.' in s) s.trimEnd('0').trimEnd('.') else s
}
