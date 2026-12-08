// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import android.content.res.Resources
import app.anvilfit.android.R

/** Translated names for core's exercise vocabulary (unknown ids shown as they are). */
fun Resources.muscleLabel(id: String): String = when (id) {
    "chest" -> getString(R.string.muscle_chest)
    "shoulders" -> getString(R.string.muscle_shoulders)
    "biceps" -> getString(R.string.muscle_biceps)
    "triceps" -> getString(R.string.muscle_triceps)
    "forearms" -> getString(R.string.muscle_forearms)
    "abs" -> getString(R.string.muscle_abs)
    "obliques" -> getString(R.string.muscle_obliques)
    "serratus" -> getString(R.string.muscle_serratus)
    "lats" -> getString(R.string.muscle_lats)
    "middle_back" -> getString(R.string.muscle_middle_back)
    "lower_back" -> getString(R.string.muscle_lower_back)
    "traps" -> getString(R.string.muscle_traps)
    "neck" -> getString(R.string.muscle_neck)
    "glutes" -> getString(R.string.muscle_glutes)
    "quads" -> getString(R.string.muscle_quads)
    "hamstrings" -> getString(R.string.muscle_hamstrings)
    "adductors" -> getString(R.string.muscle_adductors)
    "abductors" -> getString(R.string.muscle_abductors)
    "calves" -> getString(R.string.muscle_calves)
    else -> id
}

fun Resources.equipmentLabel(id: String): String = when (id) {
    "dumbbell" -> getString(R.string.equipment_dumbbell)
    "kettlebell" -> getString(R.string.equipment_kettlebell)
    "barbell" -> getString(R.string.equipment_barbell)
    "ez_bar" -> getString(R.string.equipment_ez_bar)
    "weight_plates" -> getString(R.string.equipment_weight_plates)
    "bench" -> getString(R.string.equipment_bench)
    "incline_bench" -> getString(R.string.equipment_incline_bench)
    "squat_rack" -> getString(R.string.equipment_squat_rack)
    "pull_up_bar" -> getString(R.string.equipment_pull_up_bar)
    "dip_bars" -> getString(R.string.equipment_dip_bars)
    "cable" -> getString(R.string.equipment_cable)
    "machine" -> getString(R.string.equipment_machine)
    "resistance_band" -> getString(R.string.equipment_resistance_band)
    "suspension_trainer" -> getString(R.string.equipment_suspension_trainer)
    "exercise_ball" -> getString(R.string.equipment_exercise_ball)
    "medicine_ball" -> getString(R.string.equipment_medicine_ball)
    "foam_roller" -> getString(R.string.equipment_foam_roller)
    "mat" -> getString(R.string.equipment_mat)
    "box" -> getString(R.string.equipment_box)
    "jump_rope" -> getString(R.string.equipment_jump_rope)
    "weighted_vest" -> getString(R.string.equipment_weighted_vest)
    "treadmill" -> getString(R.string.equipment_treadmill)
    "exercise_bike" -> getString(R.string.equipment_exercise_bike)
    "rowing_machine" -> getString(R.string.equipment_rowing_machine)
    "elliptical" -> getString(R.string.equipment_elliptical)
    "running_shoes" -> getString(R.string.equipment_running_shoes)
    "bicycle" -> getString(R.string.equipment_bicycle)
    "other" -> getString(R.string.equipment_other)
    else -> id
}
