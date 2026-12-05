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

    @Serializable
    data class Nutrition(
        val kcal: Double,
        val proteinG: Double? = null,
        val carbsG: Double? = null,
        val fatG: Double? = null,
        val name: String? = null,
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
        return runCatching { json.decodeFromJsonElement(serializer, payload) }
            .exceptionOrNull()?.let { "invalid payload for $kind" }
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
        return NutritionEntry(r.startTime, p.kcal, p.proteinG, p.carbsG, p.fatG, r.provenance)
    }

    fun hydration(r: SyncRecord) = HydrationEntry(r.startTime, decode(Hydration.serializer(), r).volumeMl, r.provenance)
}
