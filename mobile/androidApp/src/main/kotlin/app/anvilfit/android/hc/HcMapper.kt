// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.hc

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.WheelchairPushesRecord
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
        HeightRecord::class to RecordKinds.BODY_MEASUREMENT,
        HeartRateVariabilityRmssdRecord::class to RecordKinds.VITAL,
        BloodPressureRecord::class to RecordKinds.VITAL,
        BloodGlucoseRecord::class to RecordKinds.VITAL,
        OxygenSaturationRecord::class to RecordKinds.VITAL,
        RespiratoryRateRecord::class to RecordKinds.VITAL,
        BodyTemperatureRecord::class to RecordKinds.VITAL,
        SkinTemperatureRecord::class to RecordKinds.VITAL,
        Vo2MaxRecord::class to RecordKinds.VITAL,
        FloorsClimbedRecord::class to RecordKinds.FLOORS,
        WheelchairPushesRecord::class to RecordKinds.WHEELCHAIR_PUSHES,
        SpeedRecord::class to RecordKinds.SPEED_SERIES,
        PowerRecord::class to RecordKinds.POWER_SERIES,
        MindfulnessSessionRecord::class to RecordKinds.MINDFULNESS,
    )

    /** Types Health Connect only has on some phones (checked with HealthConnectFeatures). */
    val FEATURE_GATED: Map<KClass<out Record>, Int> = mapOf(
        SkinTemperatureRecord::class to androidx.health.connect.client.HealthConnectFeatures.FEATURE_SKIN_TEMPERATURE,
        MindfulnessSessionRecord::class to androidx.health.connect.client.HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION,
    )

    /** Our own id for an HC record: the same on every phone and for every account. */
    fun idFor(origin: String, hcId: String): String = UUID.nameUUIDFromBytes("hc:$origin:$hcId".toByteArray()).toString()

    /**
     * One change for [r], or null if we don't import it. [withRoute] = include a session's GPS route;
     * [route] = the route the person let us have for this one workout (Health Connect's "ask every time").
     */
    fun toChange(r: Record, withRoute: Boolean = true, route: androidx.health.connect.client.records.ExerciseRoute? = null): SyncChange? {
        val origin = r.metadata.dataOrigin.packageName
        val hcId = r.metadata.id
        if (hcId.isEmpty()) return null
        val prov = Provenance(origin, hcRecordId = hcId, clientRecordId = r.metadata.clientRecordId)
        fun change(kind: String, start: java.time.Instant, end: java.time.Instant?, payload: JsonObject) =
            SyncChange(idFor(origin, hcId), kind, prov, start.toKotlinInstant(), end?.toKotlinInstant(), payload, fromSource = true)
        fun vital(type: Payloads.VitalType, time: java.time.Instant, value: Double, value2: Double? = null, details: Map<String, String> = emptyMap(), end: java.time.Instant? = null) =
            Payloads.Vital(type, value, value2, details.filterValues { it.isNotEmpty() }).takeIf { it.problem() == null }
                ?.let { change(RecordKinds.VITAL, time, end, Payloads.encode(Payloads.Vital.serializer(), it)) }
        fun series(kind: String, start: java.time.Instant, end: java.time.Instant, points: List<Payloads.RatePoint>) =
            points.takeIf { it.isNotEmpty() }?.let { change(kind, start, end, Payloads.encode(Payloads.CadenceSeries.serializer(), Payloads.CadenceSeries(it))) }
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
                val route = (route ?: (r.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute)?.route.orEmpty()
                    .takeIf { withRoute }.orEmpty()
                    .map { Payloads.Point(it.time.toKotlinInstant(), it.latitude, it.longitude, it.altitude?.inMeters) }
                val withheld = route.isEmpty() && withRoute && r.exerciseRouteResult is ExerciseRouteResult.ConsentRequired
                change(RecordKinds.EXERCISE_SESSION, r.startTime, r.endTime, Payloads.encode(Payloads.Session.serializer(),
                    Payloads.Session(type = exerciseType(r.exerciseType), title = r.title?.take(200), route = route, routeWithheld = withheld.takeIf { it })))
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
            is HeightRecord -> measurement(MeasurementType.HEIGHT, r.time, r.height.inMeters * 100)
            is HeartRateVariabilityRmssdRecord -> vital(Payloads.VitalType.HRV_RMSSD, r.time, r.heartRateVariabilityMillis)
            is BloodPressureRecord -> vital(Payloads.VitalType.BLOOD_PRESSURE, r.time, r.systolic.inMillimetersOfMercury, r.diastolic.inMillimetersOfMercury,
                mapOf("position" to (BP_POSITION[r.bodyPosition] ?: ""), "location" to (BP_LOCATION[r.measurementLocation] ?: "")))
            is BloodGlucoseRecord -> vital(Payloads.VitalType.BLOOD_GLUCOSE, r.time, r.level.inMillimolesPerLiter, null,
                mapOf("relationToMeal" to (MEAL_RELATION[r.relationToMeal] ?: ""), "specimen" to (SPECIMEN[r.specimenSource] ?: "")))
            is OxygenSaturationRecord -> vital(Payloads.VitalType.OXYGEN_SATURATION, r.time, r.percentage.value)
            is RespiratoryRateRecord -> vital(Payloads.VitalType.RESPIRATORY_RATE, r.time, r.rate)
            is BodyTemperatureRecord -> vital(Payloads.VitalType.BODY_TEMPERATURE, r.time, r.temperature.inCelsius, null, mapOf("location" to (TEMP_LOCATION[r.measurementLocation] ?: "")))
            is SkinTemperatureRecord -> r.deltas.takeIf { it.isNotEmpty() }?.let { d ->
                vital(Payloads.VitalType.SKIN_TEMPERATURE_DELTA, r.startTime, d.map { it.delta.inCelsius }.average(), null,
                    mapOf("baseline" to (r.baseline?.inCelsius?.let { "%.2f".format(java.util.Locale.ROOT, it) } ?: "")), end = r.endTime)
            }
            is Vo2MaxRecord -> vital(Payloads.VitalType.VO2_MAX, r.time, r.vo2MillilitersPerMinuteKilogram, null, mapOf("method" to (VO2_METHOD[r.measurementMethod] ?: "")))
            is FloorsClimbedRecord -> change(RecordKinds.FLOORS, r.startTime, r.endTime, Payloads.encode(Payloads.Floors.serializer(), Payloads.Floors(r.floors)))
            is WheelchairPushesRecord -> change(RecordKinds.WHEELCHAIR_PUSHES, r.startTime, r.endTime, Payloads.encode(Payloads.Count.serializer(), Payloads.Count(r.count)))
            is SpeedRecord -> series(RecordKinds.SPEED_SERIES, r.startTime, r.endTime, r.samples.map { Payloads.RatePoint(it.time.toKotlinInstant(), it.speed.inMetersPerSecond) })
            is PowerRecord -> series(RecordKinds.POWER_SERIES, r.startTime, r.endTime, r.samples.map { Payloads.RatePoint(it.time.toKotlinInstant(), it.power.inWatts) })
            is MindfulnessSessionRecord -> change(RecordKinds.MINDFULNESS, r.startTime, r.endTime, Payloads.encode(Payloads.Mindfulness.serializer(),
                Payloads.Mindfulness(MINDFULNESS_TYPE[r.mindfulnessSessionType], r.title?.take(200), r.notes?.take(2000))))
            else -> null
        }
    }

    private val VO2_METHOD = mapOf(
        Vo2MaxRecord.MEASUREMENT_METHOD_METABOLIC_CART to "METABOLIC_CART", Vo2MaxRecord.MEASUREMENT_METHOD_HEART_RATE_RATIO to "HEART_RATE_RATIO",
        Vo2MaxRecord.MEASUREMENT_METHOD_COOPER_TEST to "COOPER_TEST", Vo2MaxRecord.MEASUREMENT_METHOD_MULTISTAGE_FITNESS_TEST to "MULTISTAGE_FITNESS_TEST",
        Vo2MaxRecord.MEASUREMENT_METHOD_ROCKPORT_FITNESS_TEST to "ROCKPORT_FITNESS_TEST",
    )
    private val MEAL_RELATION = mapOf(
        BloodGlucoseRecord.RELATION_TO_MEAL_FASTING to "FASTING", BloodGlucoseRecord.RELATION_TO_MEAL_BEFORE_MEAL to "BEFORE_MEAL",
        BloodGlucoseRecord.RELATION_TO_MEAL_AFTER_MEAL to "AFTER_MEAL", BloodGlucoseRecord.RELATION_TO_MEAL_GENERAL to "GENERAL",
    )
    private val SPECIMEN = mapOf(
        BloodGlucoseRecord.SPECIMEN_SOURCE_CAPILLARY_BLOOD to "CAPILLARY_BLOOD", BloodGlucoseRecord.SPECIMEN_SOURCE_INTERSTITIAL_FLUID to "INTERSTITIAL_FLUID",
        BloodGlucoseRecord.SPECIMEN_SOURCE_PLASMA to "PLASMA", BloodGlucoseRecord.SPECIMEN_SOURCE_SERUM to "SERUM",
        BloodGlucoseRecord.SPECIMEN_SOURCE_WHOLE_BLOOD to "WHOLE_BLOOD", BloodGlucoseRecord.SPECIMEN_SOURCE_TEARS to "TEARS",
    )
    private val BP_POSITION = mapOf(
        BloodPressureRecord.BODY_POSITION_STANDING_UP to "STANDING", BloodPressureRecord.BODY_POSITION_SITTING_DOWN to "SITTING",
        BloodPressureRecord.BODY_POSITION_LYING_DOWN to "LYING", BloodPressureRecord.BODY_POSITION_RECLINING to "RECLINING",
    )
    private val BP_LOCATION = mapOf(
        BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_WRIST to "LEFT_WRIST", BloodPressureRecord.MEASUREMENT_LOCATION_RIGHT_WRIST to "RIGHT_WRIST",
        BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_UPPER_ARM to "LEFT_UPPER_ARM", BloodPressureRecord.MEASUREMENT_LOCATION_RIGHT_UPPER_ARM to "RIGHT_UPPER_ARM",
    )
    private val TEMP_LOCATION = mapOf(
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_ARMPIT to "ARMPIT",
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_EAR to "EAR",
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_FOREHEAD to "FOREHEAD",
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_MOUTH to "MOUTH",
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_RECTUM to "RECTUM",
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_WRIST to "WRIST",
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_FINGER to "FINGER",
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_TOE to "TOE",
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_VAGINA to "VAGINA",
        androidx.health.connect.client.records.BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_TEMPORAL_ARTERY to "TEMPORAL_ARTERY",
    )
    internal val MINDFULNESS_TYPE = mapOf(
        MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_MEDITATION to "MEDITATION", MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING to "BREATHING",
        MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_MUSIC to "MUSIC", MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_MOVEMENT to "MOVEMENT",
        MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_UNGUIDED to "UNGUIDED",
    )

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
