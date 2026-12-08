// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.exercises

import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WorkoutsTest {
    private val a = "00000000-0000-0000-0000-00000000000a"
    private val b = "00000000-0000-0000-0000-00000000000b"
    private val c = "00000000-0000-0000-0000-00000000000c"
    private val squat = WorkoutItem(a, "Goblet squat", ExerciseTarget(sets = 3, reps = "8-12", weightKg = 12.0, restSeconds = 90))

    @Test
    fun `workouts and their targets are checked`() {
        assertNull(Workout("Legs", items = listOf(squat)).validationError())
        assertNotNull(Workout("Legs").validationError(), "no exercises")
        assertNotNull(Workout(" ", items = listOf(squat)).validationError())
        assertNotNull(Workout("Legs", items = List(21) { squat }).validationError())
        assertNotNull(Workout("Legs", items = listOf(squat.copy(exerciseId = "nope"))).validationError())
        assertNull(Workout("Legs", items = listOf(squat.copy(exerciseId = null, name = "Easy jog"))).validationError(), "written-in items are fine")
        for (bad in listOf(ExerciseTarget(sets = 0), ExerciseTarget(reps = ""), ExerciseTarget(weightKg = -1.0), ExerciseTarget(weightKg = Double.NaN),
            ExerciseTarget(seconds = 0), ExerciseTarget(distanceM = 0.0), ExerciseTarget(restSeconds = 4000))) {
            assertNotNull(bad.validationError(), bad.toString())
        }
        assertEquals("weight", squat.target.resultKind())
        assertEquals("time", ExerciseTarget(sets = 3, seconds = 45).resultKind())
        assertEquals("distance", ExerciseTarget(distanceM = 5000.0).resultKind())
        assertEquals("reps", ExerciseTarget(sets = 3, reps = "AMRAP").resultKind())
        assertNull(ExerciseTarget(sets = 3).resultKind())
    }

    @Test
    fun `programs are checked`() {
        val ok = Program("Starter", weeks = listOf(ProgramWeek(listOf(ProgramDay(1, a)))))
        assertNull(ok.validationError())
        assertNotNull(ok.copy(weeks = emptyList()).validationError())
        assertNotNull(ok.copy(weeks = List(53) { ProgramWeek(listOf(ProgramDay(1, a))) }).validationError())
        assertNotNull(ok.copy(weeks = listOf(ProgramWeek())).validationError(), "no workouts at all")
        assertNotNull(ok.copy(weeks = listOf(ProgramWeek(listOf(ProgramDay(8, a))))).validationError())
        assertEquals(setOf(a), ok.workoutIds())
    }

    @Test
    fun `sessions fall in their week, from any start day`() {
        // Starting on a Wednesday: week 1 is Wed 2026-12-09 to Tue 2026-12-15, so its Monday is the 14th.
        val p = Program("P", weeks = listOf(ProgramWeek(listOf(ProgramDay(1, a), ProgramDay(3, b))), ProgramWeek(listOf(ProgramDay(1, a)))))
        assertEquals(
            listOf(LocalDate(2026, 12, 9) to b, LocalDate(2026, 12, 14) to a, LocalDate(2026, 12, 21) to a),
            Programs.sessions(p, LocalDate(2026, 12, 9)),
        )
    }

    @Test
    fun `a regular week becomes repeating tasks, anything else single ones`() {
        val week = ProgramWeek(listOf(ProgramDay(1, a), ProgramDay(3, b), ProgramDay(5, a)))
        val start = LocalDate(2026, 12, 7) // a Monday
        // 8 identical weeks: A on Mon and Fri, B on Wed, each one task.
        val regular = Programs.schedule(Program("P", weeks = List(8) { week }), start)
        assertEquals(
            listOf(
                ScheduledWorkout(a, start, LocalDate(2027, 1, 29), listOf(1, 5)),
                ScheduledWorkout(b, LocalDate(2026, 12, 9), LocalDate(2027, 1, 27), listOf(3)),
            ),
            regular,
        )
        // A different week 3: per day of the week, weeks 1–2 repeat, week 4 is single; C once.
        val deload = ProgramWeek(listOf(ProgramDay(2, c)))
        val mixed = Programs.schedule(Program("P", weeks = listOf(week, week, deload, week)), start)
        assertEquals(listOf(ScheduledWorkout(c, LocalDate(2026, 12, 22))), mixed.filter { it.workoutId == c })
        assertEquals(
            listOf(ScheduledWorkout(b, LocalDate(2026, 12, 9), LocalDate(2026, 12, 16), listOf(3)), ScheduledWorkout(b, LocalDate(2026, 12, 30))),
            mixed.filter { it.workoutId == b },
        )
        assertEquals(4, mixed.count { it.workoutId == a }, "Mondays and Fridays: a run of two and a single each")
        // Every session is covered exactly once.
        fun covered(s: ScheduledWorkout): List<LocalDate> = if (s.until == null) listOf(s.start)
            else generateSequence(s.start) { it.plus(kotlinx.datetime.DatePeriod(days = 1)) }.takeWhile { it <= s.until }
                .filter { it.dayOfWeek.ordinal + 1 in s.weekdays!! }.toList()
        assertEquals(
            Programs.sessions(Program("P", weeks = listOf(week, week, deload, week)), start).sortedBy { it.toString() },
            mixed.flatMap { s -> covered(s).map { it to s.workoutId } }.sortedBy { it.toString() },
        )
        // One session: one task.
        assertEquals(listOf(ScheduledWorkout(a, start)), Programs.schedule(Program("P", weeks = listOf(ProgramWeek(listOf(ProgramDay(1, a))))), start))
    }
}
