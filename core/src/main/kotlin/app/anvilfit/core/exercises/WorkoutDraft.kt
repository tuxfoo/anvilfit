// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.exercises

import app.anvilfit.core.model.UnitSystem
import kotlinx.serialization.Serializable
import kotlin.math.round

private const val LB_KG = 0.45359237
private const val MILE_M = 1609.344

private fun perKg(units: UnitSystem) = if (units == UnitSystem.IMPERIAL) 1 / LB_KG else 1.0
private fun metres(units: UnitSystem) = if (units == UnitSystem.IMPERIAL) MILE_M else 1000.0

/** "12.5", "20": at most two decimals, always with a point (typing a comma works too). */
private fun plain(v: Double): String {
    val r = round(v * 100) / 100
    return if (r == round(r)) r.toLong().toString() else r.toString()
}

/** Nothing (or 0) typed: null. Not a number: NaN, so it can be told apart. */
private fun typed(text: String): Double? {
    val t = text.trim().replace(',', '.')
    if (t.isEmpty()) return null
    val v = t.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return Double.NaN
    return v.takeIf { it != 0.0 }
}

/** One exercise of a workout while it's being written: the text of each box, in the writer's units. */
@Serializable
data class ItemDraft(
    val exerciseId: String? = null,
    val name: String = "",
    val sets: String = "",
    val reps: String = "",
    val weight: String = "",
    val seconds: String = "",
    val distance: String = "",
    val rest: String = "",
    val note: String = "",
    /** What was stored: a box nobody touched keeps its exact value (20 kg stays 20 kg after showing 44.09 lb). */
    val from: ExerciseTarget? = null,
) {
    enum class Box { NAME, SETS, WEIGHT, SECONDS, DISTANCE, REST }

    /** Boxes with something in them that can't be saved. */
    fun wrong(units: UnitSystem): Set<Box> = buildSet {
        if (name.isBlank()) add(Box.NAME)
        fun check(box: Box, text: String, whole: Boolean, ok: (Double) -> Boolean) {
            val v = typed(text) ?: return
            if (v.isNaN() || v < 0 || (whole && v != round(v)) || !ok(v)) add(box)
        }
        check(Box.SETS, sets, true) { it <= 20 }
        check(Box.WEIGHT, weight, false) { it / perKg(units) <= OwnedEquipment.MAX_KG }
        check(Box.SECONDS, seconds, true) { it <= 36_000 }
        check(Box.DISTANCE, distance, false) { it * metres(units) in 0.5..1_000_000.0 }
        check(Box.REST, rest, true) { it <= 3600 }
    }

    /** As stored; only for a draft with nothing [wrong]. */
    fun item(units: UnitSystem): WorkoutItem {
        val before = from?.let { of(WorkoutItem(name = name, target = it), units) }
        fun <T> kept(now: String, then: String?, old: T?, new: () -> T?): T? = if (from != null && now == then) old else new()
        return WorkoutItem(
            exerciseId, name.trim(),
            ExerciseTarget(
                sets = typed(sets)?.toInt(),
                reps = reps.trim().ifEmpty { null },
                weightKg = kept(weight, before?.weight, from?.weightKg) { typed(weight)?.let { round(it / perKg(units) * 1000) / 1000 } },
                seconds = typed(seconds)?.toInt(),
                distanceM = kept(distance, before?.distance, from?.distanceM) { typed(distance)?.let { round(it * metres(units)) } },
                restSeconds = typed(rest)?.toInt(),
            ),
            note.trim().ifEmpty { null },
        )
    }

    companion object {
        fun of(i: WorkoutItem, units: UnitSystem) = i.target.let { t ->
            ItemDraft(
                i.exerciseId, i.name, t.sets?.toString().orEmpty(), t.reps.orEmpty(), t.weightKg?.let { plain(it * perKg(units)) }.orEmpty(),
                t.seconds?.toString().orEmpty(), t.distanceM?.let { plain(it / metres(units)) }.orEmpty(), t.restSeconds?.toString().orEmpty(), i.note.orEmpty(), t,
            )
        }
    }
}

/** A workout while it's being written. */
@Serializable
data class WorkoutDraft(
    val units: UnitSystem,
    val name: String = "",
    val description: String = "",
    val items: List<ItemDraft> = emptyList(),
) {
    val complete: Boolean get() = name.isNotBlank() && items.size in 1..Workout.MAX_ITEMS && items.all { it.wrong(units).isEmpty() }
    fun workout() = Workout(name.trim(), description.trim(), items.map { it.item(units) })

    fun with(i: Int, item: ItemDraft) = copy(items = items.mapIndexed { n, x -> if (n == i) item else x })
    fun without(i: Int) = copy(items = items.filterIndexed { n, _ -> n != i })
    fun moved(i: Int, by: Int): WorkoutDraft {
        if (i !in items.indices || i + by !in items.indices) return this
        return copy(items = items.toMutableList().apply { add(i + by, removeAt(i)) })
    }

    companion object {
        fun of(w: Workout, units: UnitSystem) = WorkoutDraft(units, w.name, w.description, w.items.map { ItemDraft.of(it, units) })
    }
}

/** A program while it's being written: the program, with its weekly increase as typed. */
@Serializable
data class ProgramDraft(
    val units: UnitSystem,
    val program: Program = Program("", weeks = List(4) { ProgramWeek() }),
    val increase: String = "",
    val every: String = "1",
    val from: Progression? = null,
) {
    val increaseWrong: Boolean get() = typed(increase)?.let { it.isNaN() || it < 0 || it / perKg(units) > 25.0 } == true
    val everyWrong: Boolean get() = !increaseWrong && typed(increase) != null && every.trim().toIntOrNull()?.let { it in 1..12 } != true

    val progression: Progression? get() {
        if (increaseWrong || everyWrong) return null
        val kg = typed(increase)?.let { if (from != null && increase == plain(from.weightKg * perKg(units))) from.weightKg else round(it / perKg(units) * 1000) / 1000 }
        return kg?.takeIf { it > 0 }?.let { Progression(it, every.trim().toInt()) }
    }
    val complete: Boolean get() = program.name.isNotBlank() && program.weeks.any { it.days.isNotEmpty() } && !increaseWrong && !everyWrong

    /** As stored: lighter weeks only mean something when the weights go up. */
    fun program(): Program = progression.let { g ->
        program.copy(
            name = program.name.trim(), description = program.description.trim(), progression = g,
            weeks = program.weeks.map { it.copy(note = it.note?.trim()?.ifEmpty { null }, deload = g != null && it.deload) },
        )
    }

    private fun week(i: Int, change: (ProgramWeek) -> ProgramWeek) = copy(program = program.copy(weeks = program.weeks.mapIndexed { n, w -> if (n == i) change(w) else w }))

    /** Longer (with empty weeks) or shorter. */
    fun weeks(count: Int): ProgramDraft = count.coerceIn(1, Program.MAX_WEEKS).let { n ->
        copy(program = program.copy(weeks = List(n) { program.weeks.getOrNull(it) ?: ProgramWeek() }))
    }
    /** A day's workouts keep the order they were added in. */
    fun add(week: Int, day: Int, workout: String) = week(week) { w ->
        val d = ProgramDay(day, workout)
        if (d in w.days) w else w.copy(days = (w.days + d).sortedBy { it.weekday })
    }
    fun remove(week: Int, day: Int, workout: String) = week(week) { w -> w.copy(days = w.days - ProgramDay(day, workout)) }
    fun note(week: Int, text: String) = week(week) { it.copy(note = text.ifEmpty { null }) }
    fun deload(week: Int, on: Boolean) = week(week) { it.copy(deload = on) }
    /** [week]'s workouts and note in every week; which weeks are lighter stays. */
    fun everyWeekAs(week: Int): ProgramDraft = program.weeks[week].let { src -> copy(program = program.copy(weeks = program.weeks.map { it.copy(days = src.days, note = src.note) })) }

    companion object {
        fun of(p: Program, units: UnitSystem) = p.progression?.takeIf { it.active }.let { g ->
            ProgramDraft(units, p, g?.let { plain(it.weightKg * perKg(units)) }.orEmpty(), (g?.everyWeeks ?: 1).toString(), g)
        }
    }
}

/** The equipment list being written, with the units it's typed in (kept with it over a rotation). */
@Serializable
data class EquipmentDrafts(val units: UnitSystem, val rows: List<EquipmentDraft>)

/** A piece of equipment while its weights are being typed, in the owner's units. */
@Serializable
data class EquipmentDraft(
    val kind: String,
    val name: String = "",
    val mode: Mode = Mode.NONE,
    val list: String = "",
    val min: String = "",
    val max: String = "",
    val step: String = "",
    val from: OwnedEquipment? = null,
) {
    enum class Mode { NONE, LIST, RANGE }

    /** Whether it can have weights at all ("other" may). */
    val weighted: Boolean get() = weighted(kind)

    /** "5, 10 12.5" as numbers; null when something isn't one. [decimalComma]: "12,5" is twelve and a half. */
    private fun typedList(decimalComma: Boolean): List<Double>? {
        // A comma before a space separates weights whatever the language.
        val spaced = list.trim().trimEnd(',', ';').replace(Regex("[,،](?=\\s)"), " ")
        val text = if (decimalComma) spaced.replace(',', '.') else spaced
        return text.split(Regex("[;,،\\s]+")).filter { it.isNotEmpty() }.map { it.toDoubleOrNull()?.takeIf { v -> v.isFinite() && v > 0 } ?: return null }
    }

    /** As stored; null while something is missing or wrong. */
    fun equipment(units: UnitSystem, decimalComma: Boolean = false): OwnedEquipment? {
        fun kg(v: Double) = round(v / perKg(units) * 1000) / 1000
        fun show(kg: Double) = plain(kg * perKg(units))
        val bare = OwnedEquipment(kind, name.trim().ifEmpty { null })
        // A weight that still reads as it was shown keeps its exact value (20 kg stays 20 kg after showing 44.09 lb).
        val shown = from?.let { f -> (f.weightsKg + listOfNotNull(f.minKg, f.maxKg, f.stepKg)).associateBy { show(it).toDouble() } }.orEmpty()
        fun kept(v: Double) = shown[plain(v).toDouble()] ?: kg(v)
        val e = when {
            !weighted || mode == Mode.NONE -> bare
            mode == Mode.LIST -> bare.copy(weightsKg = typedList(decimalComma)?.ifEmpty { null }?.map(::kept) ?: return null)
            else -> {
                fun one(text: String) = typed(text)?.takeIf { !it.isNaN() && it > 0 }?.let(::kept)
                if (step.isNotBlank() && one(step) == null) return null
                bare.copy(minKg = one(min) ?: return null, maxKg = one(max) ?: return null, stepKg = one(step))
            }
        }
        return e.takeIf { it.validationError() == null }
    }

    companion object {
        fun weighted(kind: String) = kind in WEIGHTED_EQUIPMENT || kind == "other"
        fun of(e: OwnedEquipment, units: UnitSystem): EquipmentDraft {
            fun show(kg: Double?) = kg?.let { plain(it * perKg(units)) }.orEmpty()
            val mode = if (e.weightsKg.isNotEmpty()) Mode.LIST else if (e.hasRange) Mode.RANGE else Mode.NONE
            return EquipmentDraft(e.kind, e.name.orEmpty(), mode, e.weightsKg.joinToString(", ") { show(it) }, show(e.minKg), show(e.maxKg), show(e.stepKg), e)
        }
    }
}
