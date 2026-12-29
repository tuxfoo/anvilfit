// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.exercises

import app.anvilfit.core.model.UnitSystem.IMPERIAL
import app.anvilfit.core.model.UnitSystem.METRIC
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkoutDraftTest {
    private val a = "00000000-0000-0000-0000-00000000000a"
    private val b = "00000000-0000-0000-0000-00000000000b"

    @Test fun `a workout nobody changed is saved exactly as it was`() {
        val w = Workout("Legs", "Slow", listOf(
            WorkoutItem(a, "Squat", ExerciseTarget(3, "8-12", 20.0, null, null, 90), "Heels down"),
            WorkoutItem(null, "Run", ExerciseTarget(seconds = 600, distanceM = 1234.0)),
        ))
        for (u in listOf(METRIC, IMPERIAL)) {
            val d = WorkoutDraft.of(w, u)
            assertTrue(d.complete)
            assertEquals(w, d.workout())
        }
        assertEquals("44.09", WorkoutDraft.of(w, IMPERIAL).items[0].weight)
    }

    @Test fun `typed values in the writer's units`() {
        val i = ItemDraft(null, " Press ", sets = "3", reps = " AMRAP ", weight = "12,5", distance = "1.5", rest = "0", note = " ")
        assertEquals(emptySet(), i.wrong(METRIC))
        assertEquals(WorkoutItem(null, "Press", ExerciseTarget(3, "AMRAP", 12.5, null, 1500.0, null)), i.item(METRIC))
        assertEquals(5.67, i.item(IMPERIAL).target.weightKg)
        assertEquals(2414.0, i.item(IMPERIAL).target.distanceM)
    }

    @Test fun `what can't be saved is pointed out`() {
        val i = ItemDraft(null, "", sets = "2.5", weight = "-1", seconds = "40000", distance = "x", rest = "3601")
        assertEquals(ItemDraft.Box.entries.toSet(), i.wrong(METRIC))
        assertEquals(setOf(ItemDraft.Box.WEIGHT), ItemDraft(name = "x", weight = "501").wrong(METRIC))
        assertEquals(emptySet(), ItemDraft(name = "x", weight = "501").wrong(IMPERIAL))
        // Whatever passes here passes the server's check.
        val most = WorkoutDraft(METRIC, "x", "", listOf(ItemDraft(null, "x", "20", "x".repeat(20), "500", "36000", "1000", "3600")))
        assertTrue(most.complete)
        assertNull(most.workout().validationError())
        val least = WorkoutDraft(IMPERIAL, "x", "", listOf(ItemDraft(null, "x", "1", "", "0.01", "1", "0.001", "1")))
        assertTrue(least.complete)
        assertNull(least.workout().validationError())
        assertFalse(WorkoutDraft(METRIC, "x").complete)
    }

    @Test fun `exercises move and go`() {
        val d = WorkoutDraft(METRIC, "x", "", listOf("a", "b", "c").map { ItemDraft(name = it) })
        fun WorkoutDraft.names() = items.joinToString("") { it.name }
        assertEquals("bac", d.moved(0, 1).names())
        assertEquals("acb", d.moved(2, -1).names())
        assertEquals("abc", d.moved(0, -1).names())
        assertEquals("ac", d.without(1).names())
    }

    @Test fun `a program's weeks`() {
        var d = ProgramDraft(METRIC).weeks(3).add(0, 3, b).add(0, 1, b).add(0, 1, a).add(0, 1, a)
        assertEquals(listOf(ProgramDay(1, b), ProgramDay(1, a), ProgramDay(3, b)), d.program.weeks[0].days)
        d = d.deload(2, true).note(0, "Easy").everyWeekAs(0)
        assertEquals(listOf(false, false, true), d.program.weeks.map { it.deload })
        assertTrue(d.program.weeks.all { it.days.size == 3 && it.note == "Easy" })
        assertEquals(2, d.remove(1, 1, a).program.weeks[1].days.size)
        assertEquals(1, d.weeks(0).program.weeks.size)
        assertEquals(Program.MAX_WEEKS, d.weeks(99).program.weeks.size)
        // No increase: no lighter weeks either.
        assertFalse(d.copy(program = d.program.copy(name = "P")).program().weeks.any { it.deload })
    }

    @Test fun `the weekly increase`() {
        val d = ProgramDraft(IMPERIAL).add(0, 1, a).let { it.copy(program = it.program.copy(name = "P")) }
        assertNull(d.progression)
        assertTrue(d.copy(every = "").complete)
        assertEquals(Progression(2.268, 2), d.copy(increase = "5", every = "2").progression)
        assertTrue(d.copy(increase = "60").increaseWrong)
        assertTrue(d.copy(increase = "5", every = "13").everyWrong)
        assertFalse(d.copy(increase = "5", every = "").complete)
        val kept = Program("P", weeks = listOf(ProgramWeek(listOf(ProgramDay(1, a))), ProgramWeek(deload = true)), progression = Progression(2.5, 1))
        assertEquals(kept, ProgramDraft.of(kept, IMPERIAL).program())
        assertNull(d.copy(increase = "55").program().validationError())
    }

    @Test fun `weights with the same display keep their own precision until edited`() {
        val pair = OwnedEquipment("dumbbell", weightsKg = listOf(10.001, 10.002))
        val draft = EquipmentDraft.of(pair, METRIC).copy(name = "Garage")
        assertEquals("10, 10", draft.list)
        assertEquals(pair.copy(name = "Garage"), draft.equipment(METRIC))
        assertEquals(listOf(10.001, 10.005), draft.copy(list = "10, 10.005").equipment(METRIC)!!.weightsKg)
        assertEquals(listOf(10.0, 10.002), draft.copy(list = "10.000, 10").equipment(METRIC)!!.weightsKg)

        val range = OwnedEquipment("dumbbell", minKg = 10.001, maxKg = 30.0, stepKg = 10.002)
        val bounds = EquipmentDraft.of(range, METRIC)
        assertEquals(range, bounds.equipment(METRIC))
        assertEquals(range.copy(stepKg = 10.005), bounds.copy(step = "10,005").equipment(METRIC))
    }

    @Test fun `equipment and its weights`() {
        fun list(text: String, comma: Boolean = false) = EquipmentDraft("dumbbell", mode = EquipmentDraft.Mode.LIST, list = text).equipment(METRIC, comma)?.weightsKg
        assertEquals(listOf(5.0, 10.0, 12.5), list("5, 10 12.5"))
        assertEquals(listOf(5.0, 10.0), list("5,10,"))
        assertEquals(listOf(5.0, 12.5), list("5, 12,5", comma = true))
        for (bad in listOf("", "5, x", "0", "501", "-5")) assertNull(list(bad), bad)
        fun range(a: String, b: String, c: String) = EquipmentDraft("kettlebell", mode = EquipmentDraft.Mode.RANGE, min = a, max = b, step = c).equipment(IMPERIAL)
        assertEquals(OwnedEquipment("kettlebell", minKg = 2.268, maxKg = 23.587, stepKg = 2.268), range("5", "52", "5"))
        assertNull(range("5", "52", "")!!.stepKg)
        for ((a, b, c) in listOf(Triple("5", "5", ""), Triple("", "5", ""), Triple("5", "9", "9"), Triple("5", "9", "x"))) assertNull(range(a, b, c))
        // Untouched weights stay exact, also under a new name; weights on things without any are dropped.
        val e = OwnedEquipment("dumbbell", "Garage", weightsKg = listOf(20.0))
        assertEquals(e.copy(name = null), EquipmentDraft.of(e, IMPERIAL).copy(name = " ").equipment(IMPERIAL))
        // Changing one end of a range in pounds keeps the other exact.
        val r = OwnedEquipment("dumbbell", minKg = 20.0, maxKg = 30.0, stepKg = 2.5)
        assertEquals(r.copy(maxKg = 31.751), EquipmentDraft.of(r, IMPERIAL).copy(max = "70").equipment(IMPERIAL))
        val l = OwnedEquipment("dumbbell", weightsKg = listOf(20.0, 22.5))
        assertEquals(listOf(20.0, 22.5, 4.536), EquipmentDraft.of(l, IMPERIAL).let { it.copy(list = it.list + ", 10") }.equipment(IMPERIAL)!!.weightsKg)
        assertEquals(OwnedEquipment("mat"), EquipmentDraft("mat", mode = EquipmentDraft.Mode.LIST, list = "x").equipment(METRIC))
    }
}
