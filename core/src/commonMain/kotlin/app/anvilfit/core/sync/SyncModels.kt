// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.sync

import app.anvilfit.core.model.Provenance
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

/** Record kinds the sync protocol accepts. Mirrors docs/hc-mapping.md. */
object RecordKinds {
    const val HEART_RATE_SERIES = "heart_rate_series"
    const val RESTING_HEART_RATE = "resting_heart_rate"
    const val STEPS = "steps"
    const val EXERCISE_SESSION = "exercise_session"
    const val ACTIVE_CALORIES = "active_calories"
    const val TOTAL_CALORIES = "total_calories"
    const val DISTANCE = "distance"
    const val ELEVATION_GAINED = "elevation_gained"
    const val SLEEP_SESSION = "sleep_session"
    const val BODY_MEASUREMENT = "body_measurement"
    const val NUTRITION = "nutrition"
    const val HYDRATION = "hydration"
    /** Steps per minute over a workout (Health Connect StepsCadenceRecord). */
    const val STEPS_CADENCE_SERIES = "steps_cadence_series"
    /** Pedal revolutions per minute (Health Connect CyclingPedalingCadenceRecord). */
    const val CYCLING_CADENCE_SERIES = "cycling_cadence_series"
    /** AnvilFit only (no Health Connect equivalent). */
    const val PROGRESS_PHOTO = "progress_photo"
    /** How someone feels: mood, energy, stress, symptoms. AnvilFit only. */
    const val MOOD = "mood"
    /** A fast: started at startTime, ended at endTime (none while it's going). AnvilFit only. */
    const val FAST = "fast"
    /** One vital-sign reading ([Payloads.Vital]): HRV, blood pressure, glucose, oxygen, breathing, temperature. */
    const val VITAL = "vital"
    /** Floors climbed over an interval (Health Connect FloorsClimbedRecord). */
    const val FLOORS = "floors"
    /** Wheelchair pushes over an interval (Health Connect WheelchairPushesRecord). */
    const val WHEELCHAIR_PUSHES = "wheelchair_pushes"
    /** Speed in m/s over a workout (Health Connect SpeedRecord). */
    const val SPEED_SERIES = "speed_series"
    /** Power in watts over a workout (Health Connect PowerRecord). */
    const val POWER_SERIES = "power_series"
    /** A meditation or breathing session (Health Connect MindfulnessSessionRecord). */
    const val MINDFULNESS = "mindfulness_session"

    val ALL = setOf(
        HEART_RATE_SERIES, RESTING_HEART_RATE, STEPS, EXERCISE_SESSION, ACTIVE_CALORIES,
        TOTAL_CALORIES, DISTANCE, ELEVATION_GAINED, SLEEP_SESSION, BODY_MEASUREMENT, NUTRITION,
        HYDRATION, PROGRESS_PHOTO, STEPS_CADENCE_SERIES, CYCLING_CADENCE_SERIES, MOOD, FAST,
        VITAL, FLOORS, WHEELCHAIR_PUSHES, SPEED_SERIES, POWER_SERIES, MINDFULNESS,
    )
}

/** A record as stored on the server and sent in the change feed. */
@Serializable
data class SyncRecord(
    val id: String,
    val kind: String,
    val provenance: Provenance,
    val startTime: Instant,
    val endTime: Instant? = null,
    val payload: JsonObject,
    val deleted: Boolean = false,
    val version: Long,
    val seq: Long,
    val updatedAt: Instant,
    val updatedBy: String,
    /**
     * The user changed or deleted this record in AnvilFit although another app made it. Later
     * changes from the source app (see [SyncChange.fromSource]) no longer overwrite it.
     */
    val userEdited: Boolean = false,
)

/**
 * A change pushed by a client. [id] is created by whoever first made the record.
 * [baseVersion] is the version the client last saw (null for a new record).
 */
@Serializable
data class SyncChange(
    val id: String,
    val kind: String,
    val provenance: Provenance,
    val startTime: Instant,
    val endTime: Instant? = null,
    val payload: JsonObject = JsonObject(emptyMap()),
    val deleted: Boolean = false,
    val baseVersion: Long? = null,
    /**
     * True when the change comes straight from the source app via Health Connect (the phone's
     * importer relaying what it read), false when a person made it in an AnvilFit client.
     */
    val fromSource: Boolean = false,
    /** Restores [SyncRecord.userEdited] when importing an account export. Ignored otherwise. */
    val userEdited: Boolean? = null,
)

@Serializable
data class PushRequest(val changes: List<SyncChange>)

@Serializable
data class Rejection(val id: String, val reason: String)

@Serializable
data class PushResponse(
    /** The stored version of each accepted change (its id may differ for HC duplicates). */
    val accepted: List<SyncRecord>,
    val rejected: List<Rejection>,
    /** Set when a change's baseVersion was behind the server: last writer won, but the client should re-pull. */
    val staleBase: List<String> = emptyList(),
    /** IDs of accepted changes that matched what was already stored (nothing written). */
    val unchanged: List<String> = emptyList(),
)

@Serializable
data class ChangesResponse(
    val records: List<SyncRecord>,
    /** Pass this as `since` on the next pull. */
    val cursor: Long,
    val hasMore: Boolean,
    /**
     * Which change feed this is (the account on the server). When it differs from the one a device
     * synced before, the account was recreated (a demo reset, deleted and signed up again).
     */
    val feed: String? = null,
    /** The newest change on the server. A device whose cursor is past it is ahead of a restored backup. */
    val latest: Long? = null,
)
