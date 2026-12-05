// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.sync

import app.anvilfit.core.model.BodyMeasurement
import app.anvilfit.core.model.CaloriesInterval
import app.anvilfit.core.model.CaloriesKind
import app.anvilfit.core.model.ExerciseSession
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.HeartRateSample
import app.anvilfit.core.model.HydrationEntry
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.MealType
import app.anvilfit.core.model.NutritionEntry
import app.anvilfit.core.model.RestingHeartRate
import app.anvilfit.core.model.RoutePoint
import app.anvilfit.core.model.SleepSession
import app.anvilfit.core.model.StepsInterval
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

/**
 * The JSON payload stored for each record kind, and conversions between sync records and the
 * core model. Every client (web, Android, server) uses these, so the shapes stay in one place.
 */
object Payloads {
    @Serializable data class HrPoint(val t: Instant, val bpm: Int)
    @Serializable data class HeartRateSeries(val samples: List<HrPoint>)
    @Serializable data class Bpm(val bpm: Int)
    @Serializable data class Count(val count: Long)
    @Serializable data class Kcal(val kcal: Double)
    @Serializable data class Meters(val meters: Double)
    @Serializable data class Empty(val note: String? = null)
    @Serializable data class Point(val t: Instant, val lat: Double, val lon: Double, val alt: Double? = null)

    @Serializable
    data class Session(
        val type: ExerciseType,
        val title: String? = null,
        val activeKcal: Double? = null,
        val totalKcal: Double? = null,
        val distanceM: Double? = null,
        val elevationGainM: Double? = null,
        val route: List<Point> = emptyList(),
    )

    @Serializable
    data class Measurement(
        val type: MeasurementType,
        val value: Double,
        val customName: String? = null,
        val enteredBy: String? = null,
    )

    /**
     * One food entry. Mirrors Health Connect's NutritionRecord: everything except kcal is optional,
     * because apps fill in different subsets. Nutrients without a field here go in [other], keyed by
     * the HC field name (e.g. "zinc") with the value in the unit given in docs/hc-mapping.md.
     */
    @Serializable
    data class Nutrition(
        val kcal: Double,
        val proteinG: Double? = null,
        val carbsG: Double? = null,
        val fatG: Double? = null,
        val name: String? = null,
        val mealType: MealType = MealType.UNKNOWN,
        val fiberG: Double? = null,
        val sugarG: Double? = null,
        val saturatedFatG: Double? = null,
        val transFatG: Double? = null,
        val monounsaturatedFatG: Double? = null,
        val polyunsaturatedFatG: Double? = null,
        val cholesterolMg: Double? = null,
        val sodiumMg: Double? = null,
        val potassiumMg: Double? = null,
        val calciumMg: Double? = null,
        val ironMg: Double? = null,
        val vitaminAUg: Double? = null,
        val vitaminCMg: Double? = null,
        val caffeineMg: Double? = null,
        /** Not in Health Connect; entered in AnvilFit. */
        val alcoholG: Double? = null,
        /** Water contained in the food. Not in Health Connect; not counted as drinking water. */
        val waterMl: Double? = null,
        val other: Map<String, Double> = emptyMap(),
        /** Free-text note from the person who logged it. */
        val note: String? = null,
    )

    @Serializable data class Hydration(val volumeMl: Double)

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun <T> encode(serializer: KSerializer<T>, value: T): JsonObject = json.encodeToJsonElement(serializer, value).jsonObject
    fun <T> decode(serializer: KSerializer<T>, record: SyncRecord): T = json.decodeFromJsonElement(serializer, record.payload)

    /** Checks that [payload] has the right shape for [kind]. Returns an error message, or null if valid. */
    fun validate(kind: String, payload: JsonObject): String? {
        val serializer: KSerializer<*> = when (kind) {
            RecordKinds.HEART_RATE_SERIES -> HeartRateSeries.serializer()
            RecordKinds.RESTING_HEART_RATE -> Bpm.serializer()
            RecordKinds.STEPS -> Count.serializer()
            RecordKinds.EXERCISE_SESSION -> Session.serializer()
            RecordKinds.ACTIVE_CALORIES, RecordKinds.TOTAL_CALORIES -> Kcal.serializer()
            RecordKinds.DISTANCE, RecordKinds.ELEVATION_GAINED -> Meters.serializer()
            RecordKinds.SLEEP_SESSION -> Empty.serializer()
            RecordKinds.BODY_MEASUREMENT -> Measurement.serializer()
            RecordKinds.NUTRITION -> Nutrition.serializer()
            RecordKinds.HYDRATION -> Hydration.serializer()
            else -> return "unknown kind '$kind'"
        }
        val value = runCatching { json.decodeFromJsonElement(serializer, payload) }
            .getOrElse { return "invalid payload for $kind" }
        return when (value) {
            is Nutrition -> value.problem()
            else -> null
        }
    }

    private fun Nutrition.problem(): String? {
        val amounts = listOf(kcal, proteinG, carbsG, fatG, fiberG, sugarG, saturatedFatG, transFatG, monounsaturatedFatG,
            polyunsaturatedFatG, cholesterolMg, sodiumMg, potassiumMg, calciumMg, ironMg, vitaminAUg, vitaminCMg, caffeineMg, alcoholG, waterMl) +
            other.values
        return when {
            amounts.any { it != null && (it < 0 || !it.isFinite()) } -> "nutrient amounts must be zero or more"
            kcal > 20_000 -> "kcal is too large for one entry"
            (name?.length ?: 0) > 200 -> "name is too long"
            (note?.length ?: 0) > 4000 -> "note is too long"
            else -> null
        }
    }

    // ---- record → model ----

    fun heartRate(r: SyncRecord): List<HeartRateSample> =
        decode(HeartRateSeries.serializer(), r).samples.map { HeartRateSample(it.t, it.bpm, r.provenance) }

    fun restingHeartRate(r: SyncRecord) = RestingHeartRate(r.startTime, decode(Bpm.serializer(), r).bpm, r.provenance)

    fun steps(r: SyncRecord) = StepsInterval(r.startTime, r.endTime ?: r.startTime, decode(Count.serializer(), r).count, r.provenance)

    fun calories(r: SyncRecord) = CaloriesInterval(
        r.startTime, r.endTime ?: r.startTime, decode(Kcal.serializer(), r).kcal,
        if (r.kind == RecordKinds.TOTAL_CALORIES) CaloriesKind.TOTAL else CaloriesKind.ACTIVE, r.provenance,
    )

    fun session(r: SyncRecord): ExerciseSession {
        val p = decode(Session.serializer(), r)
        return ExerciseSession(
            id = r.id, start = r.startTime, end = r.endTime ?: r.startTime, type = p.type, title = p.title,
            activeKcal = p.activeKcal, totalKcal = p.totalKcal, distanceM = p.distanceM, elevationGainM = p.elevationGainM,
            route = p.route.map { RoutePoint(it.t, it.lat, it.lon, it.alt) }, provenance = r.provenance,
        )
    }

    fun sleep(r: SyncRecord) = SleepSession(r.startTime, r.endTime ?: r.startTime, r.provenance)

    fun measurement(r: SyncRecord): BodyMeasurement {
        val p = decode(Measurement.serializer(), r)
        return BodyMeasurement(r.startTime, p.type, p.value, p.customName, p.enteredBy, r.provenance)
    }

    fun nutrition(r: SyncRecord): NutritionEntry {
        val p = decode(Nutrition.serializer(), r)
        return NutritionEntry(
            r.startTime, p.kcal, p.proteinG, p.carbsG, p.fatG, r.provenance, p.name, p.mealType, p.fiberG, p.sugarG,
            p.saturatedFatG, p.sodiumMg, p.caffeineMg,
        )
    }

    fun hydration(r: SyncRecord) = HydrationEntry(r.startTime, decode(Hydration.serializer(), r).volumeMl, r.provenance)
}
