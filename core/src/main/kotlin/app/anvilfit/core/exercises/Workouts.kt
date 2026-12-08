// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.exercises

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/** What to do of one exercise: any of sets, reps ("8", "8-12", "AMRAP"), a weight, a time or a distance, and rest. */
@Serializable
data class ExerciseTarget(
    val sets: Int? = null,
    val reps: String? = null,
    val weightKg: Double? = null,
    /** Per set (a 45 s plank), or the whole thing (a 20 minute ride). */
    val seconds: Int? = null,
    val distanceM: Double? = null,
    val restSeconds: Int? = null,
) {
    fun validationError(): String? = when {
        sets != null && sets !in 1..20 -> "sets must be 1–20"
        reps != null && (reps.isBlank() || reps.length > 20) -> "reps are 1–20 characters (8, 8–12, AMRAP)"
        weightKg != null && (!weightKg.isFinite() || weightKg <= 0 || weightKg > OwnedEquipment.MAX_KG) -> "weight must be more than 0 and at most 500 kg"
        seconds != null && seconds !in 1..36_000 -> "time must be 1 second to 10 hours"
        distanceM != null && (!distanceM.isFinite() || distanceM <= 0 || distanceM > 1_000_000) -> "distance must be more than 0 and at most 1,000 km"
        restSeconds != null && restSeconds !in 0..3600 -> "rest must be up to an hour"
        else -> null
    }

    /**
     * What the member records for it, as a task result: the weight they used for a weighted
     * exercise, else the time, the distance or the reps; null if nothing's measured.
     */
    fun resultKind(): String? = when {
        weightKg != null -> "weight"
        seconds != null -> "time"
        distanceM != null -> "distance"
        reps != null -> "reps"
        else -> null
    }
}

/** One exercise of a workout. [name] is a copy of the exercise's, so the workout reads well even if it changes. */
@Serializable
data class WorkoutItem(
    /** The library exercise (null: one written in, like "Warm up: easy jog"). */
    val exerciseId: String? = null,
    val name: String,
    val target: ExerciseTarget = ExerciseTarget(),
    val note: String? = null,
) {
    fun validationError(): String? = when {
        name.isBlank() || name.length > 120 -> "each exercise needs a name (120 characters max)"
        (note?.length ?: 0) > 500 -> "a note is 500 characters at most"
        exerciseId != null && !UUID_LIKE.matches(exerciseId) -> "unknown exercise"
        else -> target.validationError()
    }
}

@Serializable
data class Workout(
    val name: String,
    val description: String = "",
    val items: List<WorkoutItem> = emptyList(),
) {
    fun validationError(): String? = when {
        name.isBlank() || name.length > 100 -> "give the workout a name (100 characters max)"
        description.length > 2000 -> "the description is too long (2,000 characters max)"
        items.isEmpty() -> "add at least one exercise"
        items.size > MAX_ITEMS -> "$MAX_ITEMS exercises at most"
        else -> items.firstNotNullOfOrNull { it.validationError() }
    }

    /** Library exercises it uses. */
    fun exerciseIds(): Set<String> = items.mapNotNullTo(mutableSetOf()) { it.exerciseId }

    companion object {
        /** As many as a task has parts. */
        const val MAX_ITEMS = 20
    }
}

/** A workout on a day of the week (ISO: 1 = Monday). */
@Serializable
data class ProgramDay(val weekday: Int, val workoutId: String)

@Serializable
data class ProgramWeek(val days: List<ProgramDay> = emptyList(), val note: String? = null)

/** Workouts over several weeks. */
@Serializable
data class Program(
    val name: String,
    val description: String = "",
    val weeks: List<ProgramWeek> = emptyList(),
) {
    fun validationError(): String? = when {
        name.isBlank() || name.length > 100 -> "give the program a name (100 characters max)"
        description.length > 2000 -> "the description is too long (2,000 characters max)"
        weeks.isEmpty() || weeks.size > MAX_WEEKS -> "a program is 1–$MAX_WEEKS weeks"
        weeks.any { w -> w.days.size > 14 || w.days.any { it.weekday !in 1..7 || !UUID_LIKE.matches(it.workoutId) } } -> "each day needs a day of the week and a workout"
        weeks.any { (it.note?.length ?: 0) > 500 } -> "a week's note is 500 characters at most"
        weeks.all { it.days.isEmpty() } -> "put a workout on at least one day"
        else -> null
    }

    fun workoutIds(): Set<String> = weeks.flatMapTo(mutableSetOf()) { w -> w.days.map { it.workoutId } }

    companion object {
        const val MAX_WEEKS = 52
    }
}

/**
 * One task to make when a program starts: [workoutId] on [start], then (with [weekdays]) on those
 * days of every week until [until].
 */
data class ScheduledWorkout(val workoutId: String, val start: LocalDate, val until: LocalDate? = null, val weekdays: List<Int>? = null)

object Programs {
    /**
     * The dates of each session when the program starts on [start]: week n runs from start + 7n
     * days, and a day falls on the first date in its week with its day of the week.
     */
    fun sessions(program: Program, start: LocalDate): List<Pair<LocalDate, String>> =
        program.weeks.flatMapIndexed { i, week ->
            val weekStart = start.plus(DatePeriod(days = 7 * i))
            week.days.map { d -> weekStart.plus(DatePeriod(days = (d.weekday - weekStart.dayOfWeek.isoDayNumber).mod(7))) to d.workoutId }
        }.sortedWith(compareBy({ it.first }, { it.second }))

    /**
     * As few tasks as cover the sessions: a workout on the same days every week becomes one task that
     * repeats on those days; anything less regular, one task per session.
     */
    fun schedule(program: Program, start: LocalDate): List<ScheduledWorkout> {
        val out = mutableListOf<ScheduledWorkout>()
        for ((workout, dates) in sessions(program, start).groupBy({ it.second }, { it.first })) {
            val all = dates.distinct().sorted()
            val days = all.map { it.dayOfWeek.isoDayNumber }.distinct().sorted()
            if (all.size > 1 && regular(all, days.toSet())) {
                out += ScheduledWorkout(workout, all.first(), all.last(), days)
                continue
            }
            // Per day of the week, then, in runs of consecutive weeks (a rest week splits a run).
            for ((day, same) in all.groupBy { it.dayOfWeek.isoDayNumber }) {
                val runs = mutableListOf(mutableListOf(same.first()))
                for (d in same.drop(1)) {
                    if (runs.last().last().plus(DatePeriod(days = 7)) == d) runs.last() += d else runs += mutableListOf(d)
                }
                for (run in runs) {
                    out += if (run.size > 1) ScheduledWorkout(workout, run.first(), run.last(), listOf(day)) else ScheduledWorkout(workout, run.first())
                }
            }
        }
        return out.sortedWith(compareBy({ it.start }, { it.workoutId }))
    }

    /** Whether [dates] are every date from the first to the last on [weekdays]. */
    private fun regular(dates: List<LocalDate>, weekdays: Set<Int>): Boolean {
        val set = dates.toSet()
        var d = dates.first()
        var n = 0
        while (d <= dates.last()) {
            if (d.dayOfWeek.isoDayNumber in weekdays) { if (d !in set) return false; n++ }
            d = d.plus(DatePeriod(days = 1))
        }
        return n == dates.size
    }
}

private val UUID_LIKE = Regex("^[0-9a-fA-F-]{36}$")
