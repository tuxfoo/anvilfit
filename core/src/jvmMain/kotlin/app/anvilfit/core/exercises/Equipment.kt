// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.exercises

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Something a member can train with. Weighted things say which weights there are: separate
 * weights (dumbbells of 5, 10 and 12.5 kg) or a range (an adjustable dumbbell, 2–24 kg in 2 kg steps).
 */
@Serializable
data class OwnedEquipment(
    /** One of [EQUIPMENT]. */
    val kind: String,
    /** Their own name for it ("Adjustable dumbbells", or what "other" is). */
    val name: String? = null,
    val weightsKg: List<Double> = emptyList(),
    val minKg: Double? = null,
    val maxKg: Double? = null,
    /** The step within the range; null: any weight in it. */
    val stepKg: Double? = null,
) {
    val hasRange get() = minKg != null || maxKg != null

    fun validationError(): String? {
        fun ok(kg: Double?) = kg == null || (kg.isFinite() && kg > 0 && kg <= MAX_KG)
        return when {
            kind !in EQUIPMENT -> "unknown equipment"
            name != null && (name.isBlank() || name.length > 60) -> "an equipment name is 1–60 characters"
            weightsKg.size > MAX_WEIGHTS -> "up to $MAX_WEIGHTS weights for one item"
            !weightsKg.all { ok(it) } || !ok(minKg) || !ok(maxKg) -> "weights are more than 0 and at most ${MAX_KG.toInt()} kg"
            (weightsKg.isNotEmpty() || hasRange) && kind !in WEIGHTED_EQUIPMENT && kind != "other" -> "only weighted equipment has weights"
            weightsKg.isNotEmpty() && hasRange -> "give separate weights or a range, not both"
            hasRange && (minKg == null || maxKg == null || minKg >= maxKg) -> "a range needs a lowest and a higher highest weight"
            stepKg != null && (!stepKg.isFinite() || stepKg <= 0 || !hasRange || stepKg > maxKg!! - minKg!!) -> "the step must fit inside the range"
            else -> null
        }
    }

    /** Every weight there is (a stepped range spelled out); empty for a stepless range or no weights. */
    fun weights(): List<Double> = when {
        weightsKg.isNotEmpty() -> weightsKg.distinct().sorted()
        minKg != null && maxKg != null && stepKg != null ->
            generateSequence(minKg) { it + stepKg }.takeWhile { it <= maxKg + 1e-9 }.take(500).map { round3(it) }.toList()
        else -> emptyList()
    }

    /** The available weight closest to [targetKg] (null if this has no weights). */
    fun closest(targetKg: Double): Double? {
        if (minKg != null && maxKg != null && stepKg == null) return targetKg.coerceIn(minKg, maxKg)
        return weights().minByOrNull { abs(it - targetKg) }
    }

    companion object {
        const val MAX_KG = 500.0
        const val MAX_WEIGHTS = 60
        private fun round3(v: Double) = (v * 1000).roundToLong() / 1000.0
    }
}

const val MAX_OWNED_EQUIPMENT = 100

fun List<OwnedEquipment>.validationError(): String? =
    if (size > MAX_OWNED_EQUIPMENT) "up to $MAX_OWNED_EQUIPMENT pieces of equipment" else firstNotNullOfOrNull { it.validationError() }

/** The kinds of equipment in a list, for matching exercises ([Exercise.doableWith]). */
fun List<OwnedEquipment>.kinds(): Set<String> = mapTo(mutableSetOf()) { it.kind }

/** The closest weight to [targetKg] over every item of [kind] (several sets of dumbbells, say). */
fun List<OwnedEquipment>.closestWeight(kind: String, targetKg: Double): Double? =
    filter { it.kind == kind }.mapNotNull { it.closest(targetKg) }.minByOrNull { abs(it - targetKg) }
