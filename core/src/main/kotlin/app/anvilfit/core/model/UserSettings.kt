// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.model

import app.anvilfit.core.energy.GoalSettings
import app.anvilfit.core.energy.MacroSettings
import app.anvilfit.core.energy.WaterGoal
import app.anvilfit.core.energy.Profile
import app.anvilfit.core.energy.Sex
import app.anvilfit.core.exercises.validationError
import kotlinx.datetime.LocalDate
import kotlinx.datetime.yearsUntil
import kotlinx.serialization.Serializable

@Serializable
data class ProfileSettings(
    val sex: Sex,
    val birthDate: LocalDate,
    val heightCm: Double,
    val measuredBmr: Double? = null,
) {
    fun toProfile(on: LocalDate) = Profile(sex, birthDate.yearsUntil(on).coerceAtLeast(1), heightCm, measuredBmr)
}

@Serializable
enum class ZoneMethod { PERCENT_MAX_HR, HEART_RATE_RESERVE }

@Serializable
enum class UnitSystem { METRIC, IMPERIAL }


/** A BCP 47 language tag as the apps use them: a language, optionally a script and/or region. */
private val LANGUAGE_TAG = Regex("^[a-z]{2,3}(-[A-Z][a-z]{3})?(-([A-Z]{2}|[0-9]{3}))?$")

@Serializable
data class UserSettings(
    val profile: ProfileSettings? = null,
    val goals: GoalSettings = GoalSettings(),
    /** Multiplier on BMR for the fallback TDEE before adaptive data exists (1.375 = lightly active). */
    val activityFactor: Double = 1.375,
    /** IANA time zone used to decide what "today" means. */
    val timeZone: String = "UTC",
    val maxHrOverride: Int? = null,
    val zoneMethod: ZoneMethod = ZoneMethod.PERCENT_MAX_HR,
    val units: UnitSystem = UnitSystem.METRIC,
    val goalWeightKg: Double? = null,
    val macros: MacroSettings = MacroSettings(),
    val water: WaterGoal = WaterGoal(),
    /** The fasting tracker on Today: off unless someone wants it. */
    val fasting: FastingGoal = FastingGoal(),
    /** Coaches assigned to me may see my progress photos (they always see the ones they took). */
    val shareProgressPhotos: Boolean = false,
    /**
     * Coaches assigned to me may see my GPS routes. Off by default: they still see distance, pace,
     * elevation, heart rate and so on. A single workout can be shared with `"shareRoute": true`.
     */
    val shareRoutes: Boolean = false,
    /** When a route is shared, the first and last this-many metres around its start and end are cut off (0 = none). */
    val routePrivacyM: Int = 200,
    /** Kinds of data my coaches can't see (see [SHARE_CATEGORIES]): e.g. "food", "sleep". */
    val hiddenFromCoaches: Set<String> = emptySet(),
    /** For coaches: kinds of member entries not to be notified about (e.g. "nutrition"). */
    val mutedMemberKinds: Set<String> = emptySet(),
    /** Kinds of notification not pushed to my devices (see [PUSH_CATEGORIES]); they still show in the bell. */
    val pushOff: Set<String> = emptySet(),
    /** The language people see, as a BCP 47 tag ("en", "pt-BR"); null follows the browser or phone. */
    val language: String? = null,
    /** Notifications also by email (once the address is confirmed and the server has email set up). */
    val email: EmailNotify = EmailNotify(),
    /** What I can train with, so exercises and plans can match it. */
    val equipment: List<app.anvilfit.core.exercises.OwnedEquipment> = emptyList(),
) {
    fun validationError(): String? = when {
        !MUTABLE_MEMBER_KINDS.containsAll(mutedMemberKinds) -> "unknown notification kind"
        !SHARE_CATEGORIES.keys.containsAll(hiddenFromCoaches) -> "unknown data category"
        !PUSH_CATEGORIES.containsAll(pushOff) -> "unknown push category"
        email.mode !in EmailNotify.MODES -> "unknown email mode"
        !PUSH_CATEGORIES.containsAll(email.off) -> "unknown email category"
        routePrivacyM !in 0..2000 -> "route privacy distance must be 0–2,000 m"
        language != null && !LANGUAGE_TAG.matches(language) -> "unknown language"
        activityFactor !in 1.0..2.5 -> "activityFactor must be between 1.0 and 2.5"
        maxHrOverride != null && maxHrOverride !in 100..240 -> "maxHrOverride must be between 100 and 240"
        profile != null && profile.heightCm !in 50.0..260.0 -> "height out of range"
        goals.weeklyChangeKg !in -1.5..1.0 -> "weekly change must be between -1.5 and +1.0 kg"
        runCatching { kotlinx.datetime.TimeZone.of(timeZone) }.isFailure -> "unknown time zone"
        else -> macros.validationError() ?: water.validationError() ?: fasting.validationError() ?: equipment.validationError()
    }
}

/** What a person can turn off for pushes to their devices. */
val PUSH_CATEGORIES = setOf("messages", "comments", "reactions", "tasks", "announcements", "group_chat", "coach_entries", "member_entries", "records", "bookings")

/** Member entry kinds a coach can mute notifications for. */
val MUTABLE_MEMBER_KINDS = setOf("exercise_session", "nutrition", "body_measurement", "progress_photo", "mood")

/**
 * What a member can keep from their coaches, and the record kinds each covers. Progress photos and GPS
 * routes have their own settings (shareProgressPhotos, shareRoutes).
 */
val SHARE_CATEGORIES: Map<String, Set<String>> = mapOf(
    "food" to setOf("nutrition", "hydration"),
    "body" to setOf("body_measurement"),
    "sleep" to setOf("sleep_session"),
    "heart" to setOf("heart_rate_series", "resting_heart_rate"),
    "workouts" to setOf("exercise_session", "steps_cadence_series", "cycling_cadence_series", "speed_series", "power_series"),
    "activity" to setOf("steps", "distance", "active_calories", "total_calories", "elevation_gained", "floors", "wheelchair_pushes"),
    "mood" to setOf("mood"),
    "fasting" to setOf("fast"),
    "vitals" to setOf("vital"),
    "mindfulness" to setOf("mindfulness_session"),
)

/** The record kinds hidden by [UserSettings.hiddenFromCoaches]. */
fun UserSettings.kindsHiddenFromCoaches(): Set<String> = hiddenFromCoaches.flatMap { SHARE_CATEGORIES[it].orEmpty() }.toSet()

@Serializable
data class FastingGoal(val enabled: Boolean = false, val goalHours: Double = 16.0) {
    fun validationError(): String? = if (!goalHours.isFinite() || goalHours !in 1.0..168.0) "a fasting goal is 1–168 hours" else null
}

/** Notifications by email: [mode] off, "instant" (one email each, at most one per item every 30 minutes) or "daily" (a morning digest). */
@kotlinx.serialization.Serializable
data class EmailNotify(val mode: String = "off", val off: Set<String> = emptySet()) {
    companion object { val MODES = setOf("off", "instant", "daily") }
}

