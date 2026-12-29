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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

/**
 * The JSON payload stored for each record kind, and conversions between sync records and the
 * core model. Every client (web, Android, server) uses these, so the shapes stay in one place.
 */
object Payloads {
    @Serializable data class HrPoint(val t: Instant, val bpm: Int)
    @Serializable data class HeartRateSeries(val samples: List<HrPoint>)
    /** One cadence reading: steps per minute or pedal revolutions per minute, by record kind. */
    @Serializable data class RatePoint(val t: Instant, val rate: Double)
    @Serializable data class CadenceSeries(val samples: List<RatePoint>)
    @Serializable data class Bpm(val bpm: Int)
    @Serializable data class Count(val count: Long)
    @Serializable data class Kcal(val kcal: Double)
    @Serializable data class Meters(val meters: Double)
    @Serializable data class Empty(val note: String? = null)

    /** One stretch of a sleep stage. [stage] is one of [SLEEP_STAGES] (Health Connect's names). */
    @Serializable data class SleepStage(val start: Instant, val end: Instant, val stage: String)

    /** A sleep period: an optional note and, when the recording app knows them, its stages. */
    @Serializable data class Sleep(val note: String? = null, val stages: List<SleepStage> = emptyList())

    val SLEEP_STAGES = setOf("AWAKE", "SLEEPING", "OUT_OF_BED", "LIGHT", "DEEP", "REM", "AWAKE_IN_BED")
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
        /**
         * The phone couldn't read the route this time (Health Connect withholds other apps' routes
         * from background reads): the server keeps the route it already has rather than erasing it.
         */
        val routeWithheld: Boolean? = null,
        /** The member shares this workout's route with their coaches (see UserSettings.shareRoutes). */
        val shareRoute: Boolean? = null,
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
     * because apps fill in different subsets. Nutrient fields are listed in [NutrientCatalog] (field
     * name = catalog key). Anything unknown goes in [other].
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
        val unsaturatedFatG: Double? = null,
        val cholesterolMg: Double? = null,
        val energyFromFatKcal: Double? = null,
        val sodiumMg: Double? = null,
        val potassiumMg: Double? = null,
        val calciumMg: Double? = null,
        val ironMg: Double? = null,
        val magnesiumMg: Double? = null,
        val phosphorusMg: Double? = null,
        val zincMg: Double? = null,
        val copperMg: Double? = null,
        val manganeseMg: Double? = null,
        val seleniumUg: Double? = null,
        val chromiumUg: Double? = null,
        val molybdenumUg: Double? = null,
        val iodineUg: Double? = null,
        val chlorideMg: Double? = null,
        val vitaminAUg: Double? = null,
        val thiaminMg: Double? = null,
        val riboflavinMg: Double? = null,
        val niacinMg: Double? = null,
        val pantothenicAcidMg: Double? = null,
        val vitaminB6Mg: Double? = null,
        val biotinUg: Double? = null,
        val folateUg: Double? = null,
        val folicAcidUg: Double? = null,
        val vitaminB12Ug: Double? = null,
        val vitaminCMg: Double? = null,
        val vitaminDUg: Double? = null,
        val vitaminEMg: Double? = null,
        val vitaminKUg: Double? = null,
        val caffeineMg: Double? = null,
        val alcoholG: Double? = null,
        val waterMl: Double? = null,
        val other: Map<String, Double> = emptyMap(),
        /** How many servings this entry is (amounts above are for the whole entry). */
        val servings: Double? = null,
        /** What one serving is, e.g. "1 cup" or "30 g". */
        val servingSize: String? = null,
        /** Free-text note from the person who logged it (Markdown). */
        val note: String? = null,
        /** Logged for the day and meal without a clock time; startTime is then a typical time for the meal. */
        val timeUnknown: Boolean? = null,
        /** Media ids of photos of the food (see [PHOTOS]). */
        val photos: List<String> = emptyList(),
        /** The package's barcode (EAN/UPC digits), so scanning it again finds this entry. */
        val barcode: String? = null,
        val brand: String? = null,
        /** Credit lines for photos that came from elsewhere (media id → e.g. "Open Food Facts, CC BY-SA"). */
        val photoCredits: Map<String, String> = emptyMap(),
    ) {
        /** Every catalog nutrient's amount, keyed by catalog key (null = not reported). */
        fun amounts(): Map<String, Double?> = mapOf(
            "proteinG" to proteinG,
            "carbsG" to carbsG,
            "fatG" to fatG,
            "fiberG" to fiberG,
            "sugarG" to sugarG,
            "saturatedFatG" to saturatedFatG,
            "transFatG" to transFatG,
            "monounsaturatedFatG" to monounsaturatedFatG,
            "polyunsaturatedFatG" to polyunsaturatedFatG,
            "unsaturatedFatG" to unsaturatedFatG,
            "cholesterolMg" to cholesterolMg,
            "energyFromFatKcal" to energyFromFatKcal,
            "sodiumMg" to sodiumMg,
            "potassiumMg" to potassiumMg,
            "calciumMg" to calciumMg,
            "ironMg" to ironMg,
            "magnesiumMg" to magnesiumMg,
            "phosphorusMg" to phosphorusMg,
            "zincMg" to zincMg,
            "copperMg" to copperMg,
            "manganeseMg" to manganeseMg,
            "seleniumUg" to seleniumUg,
            "chromiumUg" to chromiumUg,
            "molybdenumUg" to molybdenumUg,
            "iodineUg" to iodineUg,
            "chlorideMg" to chlorideMg,
            "vitaminAUg" to vitaminAUg,
            "thiaminMg" to thiaminMg,
            "riboflavinMg" to riboflavinMg,
            "niacinMg" to niacinMg,
            "pantothenicAcidMg" to pantothenicAcidMg,
            "vitaminB6Mg" to vitaminB6Mg,
            "biotinUg" to biotinUg,
            "folateUg" to folateUg,
            "folicAcidUg" to folicAcidUg,
            "vitaminB12Ug" to vitaminB12Ug,
            "vitaminCMg" to vitaminCMg,
            "vitaminDUg" to vitaminDUg,
            "vitaminEMg" to vitaminEMg,
            "vitaminKUg" to vitaminKUg,
            "caffeineMg" to caffeineMg,
            "alcoholG" to alcoholG,
            "waterMl" to waterMl,
        )
    }

    @Serializable data class Hydration(val volumeMl: Double)

    @Serializable enum class Pose { FRONT, SIDE, BACK, OTHER }

    /**
     * One progress photo: [photos] holds exactly one media id. startTime is when it was taken
     * (suggested from the photo's EXIF date). [enteredBy] is `coach:<user id>` when a coach took it.
     */
    @Serializable
    data class ProgressPhoto(
        val pose: Pose,
        val photos: List<String>,
        val note: String? = null,
        val enteredBy: String? = null,
    )

    /**
     * How someone feels at a moment: [mood] 1 (awful) to 5 (great); [energy] and [stress] 1 (low) to 5
     * (high) if given; [symptoms] are short labels ("headache", or the person's own words).
     */
    @Serializable
    data class Mood(
        val mood: Int,
        val energy: Int? = null,
        val stress: Int? = null,
        val symptoms: List<String> = emptyList(),
        val note: String? = null,
    ) {
        fun problem(): String? = when {
            mood !in 1..5 -> "mood must be 1–5"
            energy != null && energy !in 1..5 -> "energy must be 1–5"
            stress != null && stress !in 1..5 -> "stress must be 1–5"
            symptoms.size > 20 -> "at most 20 symptoms"
            symptoms.any { it.isBlank() || it.length > 40 } -> "symptoms are 1–40 characters"
            (note?.length ?: 0) > 2000 -> "note is too long"
            else -> null
        }
    }

    /** A fast. Its times are the record's; [goalHours] is what the person aimed for. */
    @Serializable
    data class Fast(val goalHours: Double, val note: String? = null) {
        fun problem(): String? = when {
            !goalHours.isFinite() || goalHours !in 1.0..168.0 -> "a fasting goal is 1–168 hours"
            (note?.length ?: 0) > 2000 -> "note is too long"
            else -> null
        }
    }

    /** What a [Vital] measures; values in these units. Blood pressure: [Vital.value] systolic, [Vital.value2] diastolic. */
    @Serializable
    enum class VitalType(val unit: String, val range: ClosedFloatingPointRange<Double>) {
        HRV_RMSSD("ms", 1.0..300.0),
        BLOOD_PRESSURE("mmHg", 20.0..300.0),
        BLOOD_GLUCOSE("mmol/L", 0.5..60.0),
        OXYGEN_SATURATION("%", 50.0..100.0),
        RESPIRATORY_RATE("/min", 1.0..100.0),
        BODY_TEMPERATURE("°C", 25.0..45.0),
        BASAL_BODY_TEMPERATURE("°C", 25.0..45.0),
        /** Change from the person's baseline skin temperature, averaged over the record's interval. */
        SKIN_TEMPERATURE_DELTA("°C", -10.0..10.0),
        /** Estimated or measured maximal oxygen uptake. */
        VO2_MAX("mL/kg/min", 5.0..100.0),
    }

    /**
     * One vital-sign reading. [details] carries what the source knew about it, all optional:
     * "relationToMeal" and "specimen" (glucose), "position" and "location" (blood pressure,
     * temperature), "baseline" (skin temperature, °C).
     */
    @Serializable
    data class Vital(val type: VitalType, val value: Double, val value2: Double? = null, val details: Map<String, String> = emptyMap(), val note: String? = null) {
        fun problem(): String? = when {
            !value.isFinite() || value !in type.range -> "${type.name.lowercase().replace('_', ' ')} out of range"
            type == VitalType.BLOOD_PRESSURE && (value2 == null || !value2.isFinite() || value2 !in 10.0..250.0) -> "blood pressure needs a diastolic value"
            type != VitalType.BLOOD_PRESSURE && value2 != null -> "only blood pressure has a second value"
            details.size > 10 || details.any { (k, v) -> k.length > 40 || v.length > 80 } -> "too many details"
            (note?.length ?: 0) > 2000 -> "note is too long"
            else -> null
        }
    }

    @Serializable data class Floors(val floors: Double)

    /** A mindfulness session; its times are the record's. [type] is Health Connect's (meditation, breathing...). */
    @Serializable data class Mindfulness(val type: String? = null, val title: String? = null, val note: String? = null)

    const val ENTERED_BY = "enteredBy"
    fun coachTag(coachId: String) = "coach:$coachId"

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun <T> encode(serializer: KSerializer<T>, value: T): JsonObject = json.encodeToJsonElement(serializer, value).jsonObject
    fun <T> decode(serializer: KSerializer<T>, record: SyncRecord): T = json.decodeFromJsonElement(serializer, record.payload)

    /**
     * Any record may carry photos: `"photos": ["<media id>", ...]`, ids from `POST /api/v1/media`.
     * They stay in AnvilFit (Health Connect has no photos).
     */
    const val PHOTOS = "photos"
    const val MAX_PHOTOS = 10
    private val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    /** The photo ids in a payload (empty when none or malformed; [validate] rejects malformed ones). */
    fun photoIds(payload: JsonObject): List<String> =
        (payload[PHOTOS] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .orEmpty()

    private fun photosProblem(payload: JsonObject): String? {
        val raw = payload[PHOTOS] ?: return null
        val arr = raw as? JsonArray ?: return "photos must be a list of ids"
        if (arr.size > MAX_PHOTOS) return "at most $MAX_PHOTOS photos per entry"
        val ok = arr.all { it is JsonPrimitive && it.isString && UUID_RE.matches(it.content) }
        return if (ok) null else "photos must be a list of ids"
    }

    /** Checks that [payload] has the right shape for [kind]. Returns an error message, or null if valid. */
    fun validate(kind: String, payload: JsonObject): String? {
        photosProblem(payload)?.let { return it }
        val serializer: KSerializer<*> = when (kind) {
            RecordKinds.HEART_RATE_SERIES -> HeartRateSeries.serializer()
            RecordKinds.RESTING_HEART_RATE -> Bpm.serializer()
            RecordKinds.STEPS -> Count.serializer()
            RecordKinds.EXERCISE_SESSION -> Session.serializer()
            RecordKinds.ACTIVE_CALORIES, RecordKinds.TOTAL_CALORIES -> Kcal.serializer()
            RecordKinds.DISTANCE, RecordKinds.ELEVATION_GAINED -> Meters.serializer()
            RecordKinds.SLEEP_SESSION -> Sleep.serializer()
            RecordKinds.BODY_MEASUREMENT -> Measurement.serializer()
            RecordKinds.NUTRITION -> Nutrition.serializer()
            RecordKinds.HYDRATION -> Hydration.serializer()
            RecordKinds.PROGRESS_PHOTO -> ProgressPhoto.serializer()
            RecordKinds.MOOD -> Mood.serializer()
            RecordKinds.FAST -> Fast.serializer()
            RecordKinds.VITAL -> Vital.serializer()
            RecordKinds.FLOORS -> Floors.serializer()
            RecordKinds.WHEELCHAIR_PUSHES -> Count.serializer()
            RecordKinds.SPEED_SERIES, RecordKinds.POWER_SERIES -> CadenceSeries.serializer()
            RecordKinds.MINDFULNESS -> Mindfulness.serializer()
            RecordKinds.STEPS_CADENCE_SERIES, RecordKinds.CYCLING_CADENCE_SERIES -> CadenceSeries.serializer()
            else -> return "unknown kind '$kind'"
        }
        val value = runCatching { json.decodeFromJsonElement(serializer, payload) }
            .getOrElse { return "invalid payload for $kind" }
        return when (value) {
            is Nutrition -> value.problem()
            is Mood -> value.problem()
            is Fast -> value.problem()
            is Vital -> value.problem()
            is Floors -> if (!value.floors.isFinite() || value.floors !in 0.0..10_000.0) "floors out of range" else null
            is Count -> if (value.count !in 0..10_000_000) "count out of range" else null
            is Mindfulness -> when {
                (value.title?.length ?: 0) > 200 || (value.type?.length ?: 0) > 40 -> "title is too long"
                (value.note?.length ?: 0) > 2000 -> "note is too long"
                else -> null
            }
            is Sleep -> when {
                (value.note?.length ?: 0) > 2000 -> "note is too long"
                value.stages.size > 2000 -> "too many sleep stages"
                value.stages.any { it.stage !in SLEEP_STAGES } -> "unknown sleep stage"
                value.stages.any { it.end <= it.start } -> "a sleep stage ends before it starts"
                else -> null
            }
            is CadenceSeries -> if (value.samples.any { it.rate < 0 || it.rate > 10_000 || !it.rate.isFinite() }) "rate out of range" else null
            is ProgressPhoto -> when {
                value.photos.size != 1 -> "a progress photo has exactly one photo"
                (value.note?.length ?: 0) > 2000 -> "note is too long"
                else -> null
            }
            else -> null
        }
    }

    /** Most calories one food entry can have. */
    const val MAX_ENTRY_KCAL = 20_000.0
    /** Most grams of protein, carbs or fat one food entry can have (5 kg: 20,000 kcal of protein or carbs). */
    const val MAX_ENTRY_MACRO_G = 5_000.0

    private fun Nutrition.problem(): String? {
        val values = amounts().values + other.values + listOf(kcal, servings)
        return when {
            values.any { it != null && (it < 0 || !it.isFinite()) } -> "nutrient amounts must be zero or more"
            kcal > MAX_ENTRY_KCAL -> "kcal is too large for one entry"
            listOf(proteinG, carbsG, fatG).any { it != null && it > MAX_ENTRY_MACRO_G } -> "protein, carbs or fat is too large for one entry"
            servings != null && servings == 0.0 -> "servings must be more than 0"
            (name?.length ?: 0) > 200 -> "name is too long"
            (servingSize?.length ?: 0) > 100 -> "serving size is too long"
            (note?.length ?: 0) > 4000 -> "note is too long"
            barcode != null && app.anvilfit.core.food.Barcodes.normalize(barcode) != barcode -> "barcode is not a valid EAN or UPC code"
            (brand?.length ?: 0) > 200 -> "brand is too long"
            photoCredits.size > 10 || photoCredits.any { it.key.length > 64 || it.value.length > 200 } -> "photo credits are too long"
            else -> null
        }
    }

    // ---- record → model ----

    fun heartRate(r: SyncRecord): List<HeartRateSample> =
        decode(HeartRateSeries.serializer(), r).samples.map { HeartRateSample(it.t, it.bpm, r.provenance) }

    fun restingHeartRate(r: SyncRecord) = RestingHeartRate(r.startTime, decode(Bpm.serializer(), r).bpm, r.provenance)

    fun steps(r: SyncRecord) = StepsInterval(r.startTime, r.endTime ?: r.startTime, decode(Count.serializer(), r).count, r.provenance)

    /** A DISTANCE record as an amount in metres from its app. */
    fun distance(r: SyncRecord) = app.anvilfit.core.activity.SessionMetrics.Amount(
        r.startTime, r.endTime ?: r.startTime, decode(Meters.serializer(), r).meters, r.provenance.origin,
    )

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
        val micros = p.amounts().filterKeys { it !in NutritionEntry.CORE_KEYS }.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
        return NutritionEntry(r.startTime, p.kcal, p.proteinG, p.carbsG, p.fatG, r.provenance, p.name, p.mealType, p.fiberG, p.sugarG, micros)
    }

    fun hydration(r: SyncRecord) = HydrationEntry(r.startTime, decode(Hydration.serializer(), r).volumeMl, r.provenance)
}
