// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.model

import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * Where a record came from. For Health Connect data, [origin] is the writing app's package name
 * (e.g. `dev.tuxfoo.forge`) and [hcRecordId] is HC's `metadata.id`. Records created in AnvilFit
 * use [ORIGIN_ANVILFIT], and imported files use `import:<format>`.
 */
@Serializable
data class Provenance(
    val origin: String,
    val hcRecordId: String? = null,
    val clientRecordId: String? = null,
) {
    /** True when another app owns this record, so AnvilFit must treat it as read-only. */
    val isExternal: Boolean get() = origin != ORIGIN_ANVILFIT && !origin.startsWith(IMPORT_PREFIX)

    companion object {
        const val ORIGIN_ANVILFIT = "anvilfit"
        const val IMPORT_PREFIX = "import:"
        fun anvilfit() = Provenance(ORIGIN_ANVILFIT)
    }
}

/** A closed-open time interval `[start, end)`. */
interface Timed {
    val start: Instant
    val end: Instant

    fun overlapSeconds(other: Timed): Long = overlapSeconds(other.start, other.end)

    fun overlapSeconds(from: Instant, to: Instant): Long {
        val s = maxOf(start, from)
        val e = minOf(end, to)
        return if (e > s) (e - s).inWholeSeconds else 0L
    }

    fun contains(t: Instant): Boolean = t >= start && t < end
}

@Serializable
data class HeartRateSample(
    val time: Instant,
    val bpm: Int,
    val provenance: Provenance,
)

@Serializable
data class RestingHeartRate(
    val time: Instant,
    val bpm: Int,
    val provenance: Provenance,
)

@Serializable
data class StepsInterval(
    override val start: Instant,
    override val end: Instant,
    val count: Long,
    val provenance: Provenance,
) : Timed

@Serializable
enum class CaloriesKind { ACTIVE, TOTAL }

@Serializable
data class CaloriesInterval(
    override val start: Instant,
    override val end: Instant,
    val kcal: Double,
    val kind: CaloriesKind,
    val provenance: Provenance,
) : Timed

@Serializable
data class RoutePoint(
    val time: Instant,
    val latitude: Double,
    val longitude: Double,
    val altitudeM: Double? = null,
)

/** Exercise type. Mirrors the common Health Connect exercise types; [OTHER] covers the rest. */
@Serializable
enum class ExerciseType {
    RUNNING, WALKING, HIKING, BIKING, STRENGTH_TRAINING, HIIT, YOGA, PILATES,
    GROUP_FITNESS, SWIMMING, ROWING, ELLIPTICAL, OTHER,
}

@Serializable
data class ExerciseSession(
    val id: String,
    override val start: Instant,
    override val end: Instant,
    val type: ExerciseType,
    val title: String? = null,
    val activeKcal: Double? = null,
    val totalKcal: Double? = null,
    val distanceM: Double? = null,
    val elevationGainM: Double? = null,
    val route: List<RoutePoint> = emptyList(),
    val provenance: Provenance,
) : Timed

@Serializable
data class SleepSession(
    override val start: Instant,
    override val end: Instant,
    val provenance: Provenance,
) : Timed

/** Body measurement types. Values are stored in SI units (kg, cm, %, kcal/day). */
@Serializable
enum class MeasurementType(val unit: String) {
    WEIGHT("kg"), BODY_FAT_PCT("%"), LEAN_MASS("kg"), BONE_MASS("kg"), BODY_WATER_MASS("kg"),
    BMR("kcal/day"), HEIGHT("cm"),
    NECK("cm"), CHEST("cm"), WAIST("cm"), HIPS("cm"), ARM("cm"), FOREARM("cm"), THIGH("cm"), CALF("cm"),
    CUSTOM(""),
}

/**
 * One check-in measurement. HC scale readings become automated check-ins
 * ([provenance] external). Manual or coach entries use [enteredBy].
 */
@Serializable
data class BodyMeasurement(
    val time: Instant,
    val type: MeasurementType,
    val value: Double,
    val customName: String? = null,
    val enteredBy: String? = null,
    val provenance: Provenance,
)

/** Health Connect's meal types. UNKNOWN entries are grouped by time of day for display ([forTime]). */
@Serializable
enum class MealType {
    BREAKFAST, LUNCH, DINNER, SNACK, UNKNOWN;

    companion object {
        /** Display grouping for entries without a meal type, from the local time they were eaten. */
        fun forTime(time: LocalTime): MealType = when {
            time < LocalTime(10, 30) && time >= LocalTime(4, 0) -> BREAKFAST
            time >= LocalTime(11, 0) && time < LocalTime(14, 30) -> LUNCH
            time >= LocalTime(17, 0) && time < LocalTime(21, 30) -> DINNER
            else -> SNACK
        }
    }
}

@Serializable
data class NutritionEntry(
    val time: Instant,
    val kcal: Double,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val provenance: Provenance,
    val name: String? = null,
    val mealType: MealType = MealType.UNKNOWN,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    /** Every other reported nutrient, keyed by [NutrientCatalog] key. */
    val micros: Map<String, Double> = emptyMap(),
) {
    companion object {
        /** Nutrients that have their own field above. */
        val CORE_KEYS = setOf("proteinG", "carbsG", "fatG", "fiberG", "sugarG")
    }
}

@Serializable
data class HydrationEntry(
    val time: Instant,
    val volumeMl: Double,
    val provenance: Provenance,
)
