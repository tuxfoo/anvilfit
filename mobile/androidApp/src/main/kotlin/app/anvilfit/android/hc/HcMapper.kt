// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.hc

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MealType as HcMeal
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.WeightRecord
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.model.MealType
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.time.toKotlinInstant

/**
 * Health Connect records → AnvilFit sync changes (docs/hc-mapping.md). Every change keeps the
 * source app (`origin`) and HC record id, and is sent with `fromSource = true`, so the server
 * de-duplicates re-imports and never overwrites what the user edited in AnvilFit.
 */
object HcMapper {
    /** The HC record types we read, with the AnvilFit kind each becomes. */
    val TYPES: Map<KClass<out Record>, String> = mapOf(
        StepsRecord::class to RecordKinds.STEPS,
        HeartRateRecord::class to RecordKinds.HEART_RATE_SERIES,
        RestingHeartRateRecord::class to RecordKinds.RESTING_HEART_RATE,
        ExerciseSessionRecord::class to RecordKinds.EXERCISE_SESSION,
        ActiveCaloriesBurnedRecord::class to RecordKinds.ACTIVE_CALORIES,
        TotalCaloriesBurnedRecord::class to RecordKinds.TOTAL_CALORIES,
        DistanceRecord::class to RecordKinds.DISTANCE,
        ElevationGainedRecord::class to RecordKinds.ELEVATION_GAINED,
        SleepSessionRecord::class to RecordKinds.SLEEP_SESSION,
        WeightRecord::class to RecordKinds.BODY_MEASUREMENT,
        BodyFatRecord::class to RecordKinds.BODY_MEASUREMENT,
        LeanBodyMassRecord::class to RecordKinds.BODY_MEASUREMENT,
        BoneMassRecord::class to RecordKinds.BODY_MEASUREMENT,
        BodyWaterMassRecord::class to RecordKinds.BODY_MEASUREMENT,
        BasalMetabolicRateRecord::class to RecordKinds.BODY_MEASUREMENT,
        NutritionRecord::class to RecordKinds.NUTRITION,
        HydrationRecord::class to RecordKinds.HYDRATION,
        StepsCadenceRecord::class to RecordKinds.STEPS_CADENCE_SERIES,
        CyclingPedalingCadenceRecord::class to RecordKinds.CYCLING_CADENCE_SERIES,
    )

    /** Our own id for an HC record: the same on every phone and for every account. */
    fun idFor(origin: String, hcId: String): String = UUID.nameUUIDFromBytes("hc:$origin:$hcId".toByteArray()).toString()

    /** One change for [r], or null if we don't import it. [withRoute] = include a session's GPS route. */
    fun toChange(r: Record, withRoute: Boolean = true): SyncChange? {
        val origin = r.metadata.dataOrigin.packageName
        val hcId = r.metadata.id
        if (hcId.isEmpty()) return null
        val prov = Provenance(origin, hcRecordId = hcId, clientRecordId = r.metadata.clientRecordId)
        fun change(kind: String, start: java.time.Instant, end: java.time.Instant?, payload: JsonObject) =
            SyncChange(idFor(origin, hcId), kind, prov, start.toKotlinInstant(), end?.toKotlinInstant(), payload, fromSource = true)
        fun measurement(type: MeasurementType, time: java.time.Instant, value: Double) =
            change(RecordKinds.BODY_MEASUREMENT, time, null, Payloads.encode(Payloads.Measurement.serializer(), Payloads.Measurement(type, value)))

        return when (r) {
            is StepsRecord -> change(RecordKinds.STEPS, r.startTime, r.endTime, Payloads.encode(Payloads.Count.serializer(), Payloads.Count(r.count)))
            is HeartRateRecord -> r.samples.takeIf { it.isNotEmpty() }?.let { s ->
                change(RecordKinds.HEART_RATE_SERIES, r.startTime, r.endTime, Payloads.encode(Payloads.HeartRateSeries.serializer(),
                    Payloads.HeartRateSeries(s.map { Payloads.HrPoint(it.time.toKotlinInstant(), it.beatsPerMinute.toInt()) })))
            }
            is RestingHeartRateRecord -> change(RecordKinds.RESTING_HEART_RATE, r.time, null, Payloads.encode(Payloads.Bpm.serializer(), Payloads.Bpm(r.beatsPerMinute.toInt())))
            is ExerciseSessionRecord -> {
                val route = (r.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute?.route.orEmpty()
                    .takeIf { withRoute }.orEmpty()
                    .map { Payloads.Point(it.time.toKotlinInstant(), it.latitude, it.longitude, it.altitude?.inMeters) }
                change(RecordKinds.EXERCISE_SESSION, r.startTime, r.endTime, Payloads.encode(Payloads.Session.serializer(),
                    Payloads.Session(type = exerciseType(r.exerciseType), title = r.title?.take(200), route = route)))
            }
            is ActiveCaloriesBurnedRecord -> change(RecordKinds.ACTIVE_CALORIES, r.startTime, r.endTime, Payloads.encode(Payloads.Kcal.serializer(), Payloads.Kcal(r.energy.inKilocalories)))
            is TotalCaloriesBurnedRecord -> change(RecordKinds.TOTAL_CALORIES, r.startTime, r.endTime, Payloads.encode(Payloads.Kcal.serializer(), Payloads.Kcal(r.energy.inKilocalories)))
            is DistanceRecord -> change(RecordKinds.DISTANCE, r.startTime, r.endTime, Payloads.encode(Payloads.Meters.serializer(), Payloads.Meters(r.distance.inMeters)))
            is ElevationGainedRecord -> change(RecordKinds.ELEVATION_GAINED, r.startTime, r.endTime, Payloads.encode(Payloads.Meters.serializer(), Payloads.Meters(r.elevation.inMeters)))
            is SleepSessionRecord -> change(RecordKinds.SLEEP_SESSION, r.startTime, r.endTime, Payloads.encode(Payloads.Sleep.serializer(), sleep(r)))
            is WeightRecord -> measurement(MeasurementType.WEIGHT, r.time, r.weight.inKilograms)
            is BodyFatRecord -> measurement(MeasurementType.BODY_FAT_PCT, r.time, r.percentage.value)
            is LeanBodyMassRecord -> measurement(MeasurementType.LEAN_MASS, r.time, r.mass.inKilograms)
            is BoneMassRecord -> measurement(MeasurementType.BONE_MASS, r.time, r.mass.inKilograms)
            is BodyWaterMassRecord -> measurement(MeasurementType.BODY_WATER_MASS, r.time, r.mass.inKilograms)
            is BasalMetabolicRateRecord -> measurement(MeasurementType.BMR, r.time, r.basalMetabolicRate.inKilocaloriesPerDay)
            is NutritionRecord -> change(RecordKinds.NUTRITION, r.startTime, r.endTime, Payloads.encode(Payloads.Nutrition.serializer(), nutrition(r)))
            is HydrationRecord -> change(RecordKinds.HYDRATION, r.startTime, r.endTime, Payloads.encode(Payloads.Hydration.serializer(), Payloads.Hydration(r.volume.inMilliliters)))
            is StepsCadenceRecord -> r.samples.takeIf { it.isNotEmpty() }?.let { s ->
                change(RecordKinds.STEPS_CADENCE_SERIES, r.startTime, r.endTime, Payloads.encode(Payloads.CadenceSeries.serializer(),
                    Payloads.CadenceSeries(s.map { Payloads.RatePoint(it.time.toKotlinInstant(), it.rate) })))
            }
            is CyclingPedalingCadenceRecord -> r.samples.takeIf { it.isNotEmpty() }?.let { s ->
                change(RecordKinds.CYCLING_CADENCE_SERIES, r.startTime, r.endTime, Payloads.encode(Payloads.CadenceSeries.serializer(),
                    Payloads.CadenceSeries(s.map { Payloads.RatePoint(it.time.toKotlinInstant(), it.revolutionsPerMinute) })))
            }
            else -> null
        }
    }

    /** Health Connect's stage numbers → the names AnvilFit stores ("unknown" stages are left out). */
    private val STAGES = mapOf(
        SleepSessionRecord.STAGE_TYPE_AWAKE to "AWAKE", SleepSessionRecord.STAGE_TYPE_SLEEPING to "SLEEPING",
        SleepSessionRecord.STAGE_TYPE_OUT_OF_BED to "OUT_OF_BED", SleepSessionRecord.STAGE_TYPE_LIGHT to "LIGHT",
        SleepSessionRecord.STAGE_TYPE_DEEP to "DEEP", SleepSessionRecord.STAGE_TYPE_REM to "REM",
        SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED to "AWAKE_IN_BED",
    )

    private fun sleep(r: SleepSessionRecord) = Payloads.Sleep(
        note = r.notes?.take(2000),
        stages = r.stages.mapNotNull { st ->
            val name = STAGES[st.stage] ?: return@mapNotNull null
            if (!st.endTime.isAfter(st.startTime)) null
            else Payloads.SleepStage(st.startTime.toKotlinInstant(), st.endTime.toKotlinInstant(), name)
        }.take(2000),
    )

    private fun nutrition(r: NutritionRecord) = Payloads.Nutrition(
        kcal = r.energy?.inKilocalories ?: 0.0,
        name = r.name?.take(200),
        mealType = when (r.mealType) {
            HcMeal.MEAL_TYPE_BREAKFAST -> MealType.BREAKFAST
            HcMeal.MEAL_TYPE_LUNCH -> MealType.LUNCH
            HcMeal.MEAL_TYPE_DINNER -> MealType.DINNER
            HcMeal.MEAL_TYPE_SNACK -> MealType.SNACK
            else -> MealType.UNKNOWN
        },
        proteinG = r.protein?.inGrams, carbsG = r.totalCarbohydrate?.inGrams, fatG = r.totalFat?.inGrams,
        fiberG = r.dietaryFiber?.inGrams, sugarG = r.sugar?.inGrams, saturatedFatG = r.saturatedFat?.inGrams,
        transFatG = r.transFat?.inGrams, monounsaturatedFatG = r.monounsaturatedFat?.inGrams,
        polyunsaturatedFatG = r.polyunsaturatedFat?.inGrams, unsaturatedFatG = r.unsaturatedFat?.inGrams,
        cholesterolMg = r.cholesterol?.inMilligrams, energyFromFatKcal = r.energyFromFat?.inKilocalories,
        sodiumMg = r.sodium?.inMilligrams, potassiumMg = r.potassium?.inMilligrams, calciumMg = r.calcium?.inMilligrams,
        ironMg = r.iron?.inMilligrams, magnesiumMg = r.magnesium?.inMilligrams, phosphorusMg = r.phosphorus?.inMilligrams,
        zincMg = r.zinc?.inMilligrams, copperMg = r.copper?.inMilligrams, manganeseMg = r.manganese?.inMilligrams,
        seleniumUg = r.selenium?.inMicrograms, chromiumUg = r.chromium?.inMicrograms, molybdenumUg = r.molybdenum?.inMicrograms,
        iodineUg = r.iodine?.inMicrograms, chlorideMg = r.chloride?.inMilligrams, vitaminAUg = r.vitaminA?.inMicrograms,
        thiaminMg = r.thiamin?.inMilligrams, riboflavinMg = r.riboflavin?.inMilligrams, niacinMg = r.niacin?.inMilligrams,
        pantothenicAcidMg = r.pantothenicAcid?.inMilligrams, vitaminB6Mg = r.vitaminB6?.inMilligrams,
        biotinUg = r.biotin?.inMicrograms, folateUg = r.folate?.inMicrograms, folicAcidUg = r.folicAcid?.inMicrograms,
        vitaminB12Ug = r.vitaminB12?.inMicrograms, vitaminCMg = r.vitaminC?.inMilligrams, vitaminDUg = r.vitaminD?.inMicrograms,
        vitaminEMg = r.vitaminE?.inMilligrams, vitaminKUg = r.vitaminK?.inMicrograms, caffeineMg = r.caffeine?.inMilligrams,
    )

    fun exerciseType(t: Int): ExerciseType = when (t) {
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> ExerciseType.RUNNING
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> ExerciseType.WALKING
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> ExerciseType.HIKING
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> ExerciseType.BIKING
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
        ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS -> ExerciseType.STRENGTH_TRAINING
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> ExerciseType.HIIT
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> ExerciseType.YOGA
        ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> ExerciseType.PILATES
        ExerciseSessionRecord.EXERCISE_TYPE_EXERCISE_CLASS, ExerciseSessionRecord.EXERCISE_TYPE_BOOT_CAMP,
        ExerciseSessionRecord.EXERCISE_TYPE_DANCING -> ExerciseType.GROUP_FITNESS
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> ExerciseType.SWIMMING
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING, ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> ExerciseType.ROWING
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> ExerciseType.ELLIPTICAL
        else -> ExerciseType.OTHER
    }

}
