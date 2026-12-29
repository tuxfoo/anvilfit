// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.exercises

import kotlinx.serialization.Serializable

/** Muscle groups exercises work (the same words the bundled library uses). */
val MUSCLES = listOf(
    "chest", "shoulders", "biceps", "triceps", "forearms", "abs", "obliques", "serratus",
    "lats", "middle_back", "lower_back", "traps", "neck",
    "glutes", "quads", "hamstrings", "adductors", "abductors", "calves",
)

val EXERCISE_CATEGORIES = listOf("strength", "cardio", "stretching", "plyometrics", "powerlifting", "olympic_weightlifting", "strongman")

val LEVELS = listOf("beginner", "intermediate", "expert")

/**
 * Equipment, for exercises (what they need) and for members (what they can use). Exercises with no
 * equipment are bodyweight exercises.
 */
val EQUIPMENT = listOf(
    "dumbbell", "kettlebell", "barbell", "ez_bar", "weight_plates", "bench", "incline_bench", "squat_rack",
    "pull_up_bar", "dip_bars", "cable", "machine", "resistance_band", "suspension_trainer",
    "exercise_ball", "medicine_ball", "foam_roller", "mat", "box", "jump_rope", "weighted_vest",
    "treadmill", "exercise_bike", "rowing_machine", "elliptical", "running_shoes", "bicycle", "other",
)

/** Equipment that comes in weights (a set of dumbbells, a range of plates). */
val WEIGHTED_EQUIPMENT = setOf("dumbbell", "kettlebell", "barbell", "ez_bar", "weight_plates", "medicine_ball", "weighted_vest")

/** Where an exercise came from: kept on copies, since the licence (CC BY-SA) asks for credit and the same terms. */
@Serializable
data class ExerciseSource(
    val name: String,
    val url: String? = null,
    /** SPDX id: "CC-BY-SA-4.0", "CC0-1.0", "Unlicense". */
    val license: String,
    val authors: List<String> = emptyList(),
)

/** An exercise's content. */
@Serializable
data class Exercise(
    val name: String,
    val aliases: List<String> = emptyList(),
    val category: String = "strength",
    val primaryMuscles: List<String> = emptyList(),
    val secondaryMuscles: List<String> = emptyList(),
    /** What it needs; empty = bodyweight. */
    val equipment: List<String> = emptyList(),
    val level: String? = null,
    /** Markdown. */
    val instructions: String = "",
    /** A video link (YouTube, Vimeo, PeerTube), shown as a click-to-load player. */
    val video: String? = null,
    val source: ExerciseSource? = null,
) {
    fun validationError(): String? = when {
        name.isBlank() -> "give the exercise a name"
        name.length > 120 -> "the name is too long (120 characters max)"
        aliases.size > 10 || aliases.any { it.isBlank() || it.length > 120 } -> "up to 10 other names, 120 characters each"
        category !in EXERCISE_CATEGORIES -> "unknown category"
        (primaryMuscles + secondaryMuscles).any { it !in MUSCLES } -> "unknown muscle"
        equipment.any { it !in EQUIPMENT } -> "unknown equipment"
        level != null && level !in LEVELS -> "unknown level"
        instructions.length > 10_000 -> "the instructions are too long (10,000 characters max)"
        video != null && (video.length > 500 || !Regex("^https://[^\\s\"'<>]+$").matches(video)) -> "the video must be an https link"
        else -> null
    }

    /** Whether someone with [have] can do it (bodyweight exercises always). */
    fun doableWith(have: Set<String>): Boolean = have.containsAll(equipment)
}
