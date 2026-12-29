// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.net

import app.anvilfit.core.media.StoredFile
import app.anvilfit.core.admin.*
import kotlinx.serialization.json.put
import app.anvilfit.core.tasks.Audience
import app.anvilfit.core.tasks.AnnouncementInput
import app.anvilfit.core.activity.EffortSource
import app.anvilfit.core.food.BarcodeResult
import app.anvilfit.core.sync.ChangesResponse
import app.anvilfit.core.sync.PushRequest
import app.anvilfit.core.sync.PushResponse
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.builtins.nullable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlin.time.Instant

/**
 * [code]: the server's stable reason when it gives one, e.g. [TWO_FACTOR_REQUIRED], and [params] the
 * values its message uses; the app shows its own translation of the code (see errorText).
 */
class ApiException(val status: Int, message: String, val code: String? = null, val params: Map<String, String> = emptyMap()) : IOException(message)

const val TWO_FACTOR_REQUIRED = "two_factor_required"

@Serializable data class LoginRequest(val email: String, val password: String, val deviceLabel: String, val code: String? = null)
@Serializable data class RegisterRequest(val email: String, val password: String, val displayName: String = "", val acceptRules: Boolean = false, val timeZone: String? = null)
@Serializable data class TimeZoneUpdate(val timeZone: String)
@Serializable data class CommunityRules(val text: String, val isDefault: Boolean = false)
@Serializable data class IssuedToken(val token: String, val expiresAt: Instant)
@Serializable data class Me(val userId: String, val email: String, val role: String, val isAdmin: Boolean = false, val isStaff: Boolean = false, val displayName: String = "", val mustAcceptRules: Boolean = false, val picture: String? = null)
/** Where the account is signed in. */
@Serializable data class SignedInRow(val id: String, val label: String, val createdAt: Instant, val lastUsed: Instant? = null, val current: Boolean = false)
@Serializable data class SignedOutCount(val signedOut: Int)
@Serializable data class PasswordChange(val current: String, val new: String)
@Serializable data class NameChange(val displayName: String)
@Serializable data class Branding(val name: String? = null)
@Serializable data class ProductPhoto(val id: String, val credit: String)

@Serializable data class WaterGoalOnly(val waterGoalMl: Int? = null)

/** The bits of the account's settings the phone uses offline. */
@Serializable data class PhoneSettings(
    val timeZone: String? = null,
    val water: app.anvilfit.core.energy.WaterGoal? = null,
    val units: app.anvilfit.core.model.UnitSystem? = null,
    val fasting: app.anvilfit.core.model.FastingGoal? = null,
)
/** GET /dashboard/day, the calorie target part: null energy until the goal is set up (profileComplete false). */
@Serializable data class DayTargetRow(val profileComplete: Boolean = false, val energy: DayEnergyRow? = null)
@Serializable data class DayEnergyRow(val target: CalorieTargetRow, val macroTargets: MacroTargetRow? = null)
@Serializable data class CalorieTargetRow(val targetKcal: Int)
@Serializable data class MacroTargetRow(
    val proteinG: Double, val carbsG: Double, val fatG: Double,
    /** Other nutrients' daily goals (reach at least) and limits (stay under), by catalog key. */
    val goals: Map<String, Double> = emptyMap(), val limits: Map<String, Double> = emptyMap(),
)
/** POST /goals/preview: the target a draft of the settings would give (the goal wizard's last step). */
@Serializable data class GoalPreviewRow(
    val weightKg: Double? = null,
    val tdee: TdeeSourceRow? = null,
    val target: app.anvilfit.core.energy.CalorieTarget? = null,
    val macroTargets: MacroTargetRow? = null,
    /** "profile" or "weight" when there isn't enough to work out a target. */
    val missing: String? = null,
)
@Serializable data class TdeeSourceRow(val source: String = "")
/** The goal weight from the settings, for the weight chart. */
@Serializable data class GoalWeightOnly(val goalWeightKg: Double? = null)
/** GET /energy/days: a day's intake, weigh-in, smoothed trend, estimated expenditure and target. */
@Serializable data class EnergyDayRow(
    val date: String, val intakeKcal: Double? = null, val weightKg: Double? = null, val trendKg: Double? = null,
    val tdeeKcal: Double? = null, val targetKcal: Int? = null,
)
/** GET /hr/timeline: heart rate over a period (points, or min/avg/max buckets for long periods), workouts and sleep. */
@Serializable data class HrPointRow(val time: kotlin.time.Instant, val bpm: Int)
@Serializable data class HrBucketRow(val start: kotlin.time.Instant, val min: Int, val avg: Int, val max: Int)
@Serializable data class HrSessionRow(val id: String, val type: String, val title: String? = null, val start: kotlin.time.Instant, val end: kotlin.time.Instant)
@Serializable data class HrSleepRow(val start: kotlin.time.Instant, val end: kotlin.time.Instant, val avgHr: Int? = null)
@Serializable data class HrStatsRow(val restingAvg: Int? = null, val peak: Int? = null, val average: Int? = null, val workoutsWithHr: Int = 0)
@Serializable data class HrTimelineRow(
    val points: List<HrPointRow> = emptyList(), val buckets: List<HrBucketRow>? = null, val bucketMinutes: Int? = null,
    val sessions: List<HrSessionRow> = emptyList(), val sleeps: List<HrSleepRow> = emptyList(), val stats: HrStatsRow = HrStatsRow(),
)
/** What the tasks screen needs of the settings. */
@Serializable data class TaskSettings(
    val units: app.anvilfit.core.model.UnitSystem = app.anvilfit.core.model.UnitSystem.METRIC,
    val equipment: List<app.anvilfit.core.exercises.OwnedEquipment> = emptyList(),
)
/** GET /exercises/{id}, what the app shows. */
@Serializable data class ExerciseOnly(val id: String, val exercise: app.anvilfit.core.exercises.Exercise)
/** GET /meal-plans: a plan in the account, who wrote it (a coach) and whether it's the one followed. */
@Serializable data class MealPlanRow(
    val id: String, val plan: app.anvilfit.core.food.MealPlan, val createdBy: PersonRefRow? = null,
    val active: Boolean = false, val startDate: String? = null, val averageKcal: Double? = null,
)
@Serializable data class ActivePlanBody(val planId: String? = null, val startDate: String? = null)
/** GET /meal-plans/day: what the followed meal plan has for a day. */
@Serializable data class PlanDayOnly(val name: String, val day: app.anvilfit.core.food.PlanDay, val totals: app.anvilfit.core.food.PlanTotals)
/** GET /personal-records, what the app shows. */
@Serializable data class EffortRow(val id: String, val seconds: Double, val achievedAt: kotlin.time.Instant, val source: EffortSource) {
    /** The server uses [id] for deletion too. A manual effort has its own id, unrelated to any workout. */
    val workoutId: String? get() = id.takeIf { source != EffortSource.MANUAL && it.isNotBlank() }
}
@Serializable data class RecordRow(val sport: app.anvilfit.core.activity.RecordSport, val distanceM: Int, val best: EffortRow, val history: List<EffortRow> = emptyList())
/** A workout left out of records (a drive saved as a run), which can be counted again. */
@Serializable data class LeftOutRow(val workoutId: String, val start: kotlin.time.Instant, val title: String? = null)
/** Which AnvilFit the server runs (GET /version; older servers don't have it). */
@Serializable data class ServerVersion(val version: String, val commit: String? = null)
@Serializable data class RecordsData(val records: List<RecordRow> = emptyList(), val excluded: List<LeftOutRow> = emptyList())
/** POST /personal-records: a time typed in (a race result). */
@Serializable data class ManualRecord(val sport: app.anvilfit.core.activity.RecordSport, val distanceM: Int, val seconds: Double, val achievedAt: kotlin.time.Instant)
/** GET /bookings/sessions: a session the member may book or has booked. */
@Serializable data class SessionRow(
    val id: String, val coach: app.anvilfit.core.tasks.TaskPerson, val title: String, val description: String = "", val location: String = "",
    val startsAt: kotlin.time.Instant, val endsAt: kotlin.time.Instant, val capacity: Int, val booked: Int, val mine: Boolean,
    val groupName: String? = null, val cancelled: Boolean = false,
)
/** GET /workouts and /programs, what the app shows. */
@Serializable data class WorkoutRow(val id: String, val workout: app.anvilfit.core.exercises.Workout, val equipment: List<String> = emptyList())
@Serializable data class ProgramRow(val id: String, val program: app.anvilfit.core.exercises.Program)
/** POST /workouts/{id}/assign for the member's own tasks: once (no [repeat]), or every week on [weekdays]. */
@Serializable data class AssignRow(val date: String, val repeat: String? = null, val weekdays: List<Int> = emptyList(), val until: String? = null)
/** GET /exercises, what the app shows. */
@Serializable data class ExerciseRow(val id: String, val name: String, val primaryMuscles: List<String> = emptyList(), val equipment: List<String> = emptyList())
@Serializable data class ExercisePageRow(val total: Int, val items: List<ExerciseRow>)
@Serializable data class StartProgram(val startDate: String)
@Serializable data class AssignedCount(val tasks: Int)
/** GET /account/email: the address, whether it's confirmed, and whether the server sends email at all. */
@Serializable data class EmailStatusRow(val address: String = "", val verified: Boolean = false, val serverSends: Boolean = false)
/** POST /import/route: what became of a route file. */
@Serializable data class RouteImportRow(val heartRateSamples: Int = 0, val merged: Boolean = false)
/** GET /tasks/{id}/history: an earlier result ("" part: the task's own). */
@Serializable data class PastResultRow(val day: String, val part: String = "", val value: Double)
/** GET /messages and /comments, what the app shows. */
@Serializable data class MessageRow(
    val files: List<StoredFile> = emptyList(),
    val id: String, val author: PersonRefRow? = null, val mine: Boolean, val body: String,
    val photos: List<String> = emptyList(), val voice: String? = null, val createdAt: kotlin.time.Instant, val editedAt: kotlin.time.Instant? = null,
)
@Serializable data class ConversationRow(val id: String, val with: PersonRefRow, val memberId: String, val unread: Int = 0, val last: MessageRow? = null)
@Serializable data class NewMessage(val recordId: String, val body: String, val photos: List<String> = emptyList(), val voice: String? = null, val files: List<StoredFile> = emptyList())
/** POST /reports: [kind] is comment, chat, announcement or user. */
@Serializable data class ReportRow(val kind: String, val id: String, val reason: String, val details: String? = null)
@Serializable data class BlockRow(val userId: String)
@Serializable data class IdRow(val id: String)
// Totals and averages for a run of days (the server's /dashboard/period, the website's "Last 30 days").
@Serializable data class PeriodDayRow(
    val date: String, val intakeKcal: Double? = null, val targetKcal: Int? = null, val steps: Long = 0, val asleepMin: Long? = null,
    val workoutMin: Long = 0, val waterMl: Double = 0.0, val restingHr: Int? = null, val trendKg: Double? = null,
)
@Serializable data class PeriodWorkoutsRow(val type: String, val count: Int, val minutes: Long, val distanceM: Double = 0.0, val activeKcal: Double = 0.0)
@Serializable data class MacrosRow(val proteinG: Double = 0.0, val carbsG: Double = 0.0, val fatG: Double = 0.0)
@Serializable data class PeriodRow(
    val from: String, val to: String, val days: Int, val foodDays: Int = 0, val avgIntakeKcal: Double? = null, val avgTargetKcal: Double? = null,
    val avgMacros: MacrosRow? = null, val totalSteps: Long = 0, val avgSteps: Double? = null, val distanceOnFootM: Double = 0.0,
    val runM: Double = 0.0, val walkM: Double = 0.0, val rideM: Double = 0.0, val waterDays: Int = 0, val avgWaterMl: Double? = null,
    val nights: Int = 0, val avgAsleepMin: Double? = null, val avgRestingHr: Double? = null, val lowestRestingHr: Int? = null,
    val workouts: List<PeriodWorkoutsRow> = emptyList(), val workoutCount: Int = 0, val workoutMin: Long = 0, val workoutKcal: Double = 0.0,
    val weightStartKg: Double? = null, val weightEndKg: Double? = null, val mindfulMin: Long = 0, val floors: Double = 0.0,
    val daily: List<PeriodDayRow> = emptyList(),
)
@Serializable data class StoredImageRow(val id: String, val takenAt: String? = null)
@Serializable data class StoredVoiceRow(val id: String, val durationMs: Long = 0)
@Serializable data class ThreadCountRow(val total: Int = 0, val unread: Int = 0)

// The bell (the server's /notifications): newest first, grouped like the website's.
/** A member this coach may view (read-only); [notify]: told about their new entries and comments. */
@Serializable data class CoachedMemberRow(val id: String, val email: String = "", val displayName: String = "", val notify: Boolean = true, val picture: String? = null)
/** One member's last days at a glance; a number is null when the member doesn't share that kind ([notShared]). */
@Serializable data class MemberSummaryRow(
    val member: PersonRefRow, val tasksDone: Int = 0, val tasksTotal: Int = 0, val workouts: Int? = null, val workoutMinutes: Int? = null,
    val foodDays: Int? = null, val avgSteps: Int? = null, val lastEntry: kotlin.time.Instant? = null, val notShared: List<String> = emptyList(),
)
@Serializable data class NotifyBody(val notify: Boolean)
/** An announcement this coach sent, and who to. */
@Serializable data class CoachAnnouncementRow(
    val files: List<StoredFile> = emptyList(),
    val author: PersonRefRow? = null, val group: AnnouncementGroupRow? = null,
    val id: String, val body: String, val createdAt: kotlin.time.Instant, val editedAt: kotlin.time.Instant? = null,
    val members: List<PersonRefRow> = emptyList(), val groups: List<AnnouncementGroupRow> = emptyList(), val photos: List<String> = emptyList(),
)
@Serializable data class CoachGroupRow(val id: String, val name: String, val members: List<PersonRefRow> = emptyList())

/** A member's day as their coach may see it (GET /dashboard/day?member=); kinds they don't share come back empty. */
@Serializable data class MemberDayRow(
    val date: String, val timeZone: String = "UTC", val intakeKcal: Double = 0.0, val macros: MemberMacros = MemberMacros(),
    val hydrationMl: Double = 0.0, val steps: Long = 0, val distanceOnFootM: Double = 0.0, val restingHr: Int? = null,
    val sleep: MemberSleep? = null, val sessions: List<MemberSession> = emptyList(), val latestWeightKg: Double? = null,
    val mindfulMinutes: Long = 0,
)
@Serializable data class MemberMacros(val proteinG: Double = 0.0, val carbsG: Double = 0.0, val fatG: Double = 0.0)
@Serializable data class MemberSleep(val start: kotlin.time.Instant, val end: kotlin.time.Instant, val minutes: Long)
@Serializable data class MemberSession(
    val id: String, val type: String, val title: String? = null, val start: kotlin.time.Instant, val durationMin: Long = 0,
    val activeKcal: Double? = null, val distanceM: Double? = null, val avgHr: Int? = null,
)
@Serializable data class PersonRefRow(val id: String, val email: String = "", val displayName: String = "", val picture: String? = null) {
    val name: String get() = displayName.ifBlank { email }
}
@Serializable data class NotificationRow(
    val id: String, val type: String, val member: PersonRefRow, val actor: PersonRefRow? = null,
    val recordKind: String? = null, val recordId: String? = null, val startTime: kotlin.time.Instant? = null,
    val count: Int = 1, val updatedAt: kotlin.time.Instant, val read: Boolean = false, val group: String? = null,
)
@Serializable data class NotificationListRow(val unread: Int = 0, val items: List<NotificationRow> = emptyList())
@Serializable data class MarkReadRow(val ids: List<String> = emptyList(), val all: Boolean = false)

// Coach announcements (the server's /announcements): to the member by name (group null) or through a group.
@Serializable data class AnnouncementGroupRow(val id: String, val name: String)
@Serializable data class AnnouncementRow(
    val files: List<StoredFile> = emptyList(),
    val id: String, val group: AnnouncementGroupRow? = null, val author: app.anvilfit.core.tasks.TaskPerson? = null,
    val body: String, val createdAt: kotlin.time.Instant, val photos: List<String> = emptyList(),
)

// Group chats (the server's /chats).
@Serializable data class ChatPersonRow(val id: String, val name: String, val coach: Boolean = false, val picture: String? = null)
@Serializable data class ChatReactionRow(val emoji: String, val count: Int, val mine: Boolean)
@Serializable data class ChatMessageRow(
    val files: List<StoredFile> = emptyList(),
    val id: String, val author: ChatPersonRow, val mine: Boolean, val body: String, val photos: List<String> = emptyList(),
    val createdAt: kotlin.time.Instant, val voice: String? = null, val editedAt: kotlin.time.Instant? = null,
    val reactions: List<ChatReactionRow> = emptyList(), val comments: List<ChatMessageRow> = emptyList(),
)
@Serializable data class ChatRow(val groupId: String, val name: String, val isCoach: Boolean = false, val members: Int = 0, val unread: Int = 0, val lastAt: kotlin.time.Instant? = null, val coaches: List<ChatPersonRow> = emptyList())
@Serializable data class ChatPageRow(val chat: ChatRow, val posts: List<ChatMessageRow>, val more: Boolean = false)
@Serializable data class ChatInputRow(val body: String, val photos: List<String> = emptyList(), val voice: String? = null, val files: List<StoredFile> = emptyList())
@Serializable data class ChatReactionChange(val emoji: String, val on: Boolean)
@Serializable data class TwoStepStatus(val enabled: Boolean, val recoveryCodesLeft: Int = 0)
@Serializable data class TwoStepSetup(val secret: String, val uri: String)
@Serializable data class TwoStepConfirm(val password: String, val code: String? = null)
@Serializable data class CodeOnly(val code: String)
@Serializable data class RecoveryCodesRow(val codes: List<String>)
@Serializable data class UnitsOnly(val units: app.anvilfit.core.model.UnitSystem = app.anvilfit.core.model.UnitSystem.METRIC)
@Serializable data class Registration(val open: Boolean = false)
@Serializable data class PasswordOnly(val password: String)
@Serializable data class SubscriptionKeys(val p256dh: String, val auth: String)
@Serializable data class NewSubscription(val endpoint: String, val keys: SubscriptionKeys, val label: String? = null)
@Serializable data class PushKey(val publicKey: String)
/** What the server pushes (decrypted). */
@Serializable data class PushPayload(val title: String, val body: String, val url: String = "#/", val tag: String? = null, val n: PushFacts? = null)
/** What a push is about (the server's PushFacts), so it can be worded in the phone's language. */
@Serializable data class FavouriteRequest(val entryId: String)

@Serializable data class PushFacts(val type: String, val kind: String? = null, val actor: String? = null, val member: String? = null, val mine: Boolean = false, val own: Boolean = false, val group: String? = null)

/** Bodies for [PortalApi.changeSettings]: one setting replaced, or one word added to or taken out of a set of them. */
fun setTo(key: String, value: kotlinx.serialization.json.JsonElement) = buildJsonObject { putJsonObject("set") { put(key, value) } }
/** Some fields of one setting changed, the rest of it left. */
fun mergeInto(key: String, fields: Map<String, kotlinx.serialization.json.JsonElement>) = buildJsonObject { putJsonObject("merge") { put(key, kotlinx.serialization.json.JsonObject(fields)) } }
fun addTo(key: String, word: String) = buildJsonObject { putJsonObject("add") { putJsonArray(key) { add(word) } } }
fun removeFrom(key: String, word: String) = buildJsonObject { putJsonObject("remove") { putJsonArray(key) { add(word) } } }

/**
 * The portal's REST API (the same one the web app uses). Plain HttpURLConnection: no extra
 * networking library, nothing that phones home. [onRulesNeeded]: the server refused a message until its
 * community rules are agreed to.
 */
class PortalApi(baseUrl: String, private val token: String? = null, private val onRulesNeeded: () -> Unit = {}) {
    val base: String = normalize(baseUrl)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    /** [code]: from the authenticator app (or a recovery code), for accounts with two-step sign-in. */
    suspend fun login(email: String, password: String, device: String, code: String? = null): IssuedToken =
        call("POST", "/auth/login", IssuedToken.serializer(), json.encodeToString(LoginRequest.serializer(), LoginRequest(email.trim(), password, device, code?.trim()?.takeIf { it.isNotEmpty() })))

    /** [acceptRules]: the person ticked "I agree to the community rules" (needed before they can write to others). */
    suspend fun register(email: String, password: String, name: String, acceptRules: Boolean) {
        call<Unit>("POST", "/auth/register", null, json.encodeToString(RegisterRequest.serializer(), RegisterRequest(email.trim(), password, name, acceptRules, java.time.ZoneId.systemDefault().id)))
    }

    /** The server's rules; when [CommunityRules.isDefault], the app shows its own translation of the default text. */
    suspend fun communityRules(): CommunityRules = call("GET", "/community-rules", CommunityRules.serializer())

    suspend fun acceptRules() = call<Unit>("POST", "/account/rules", null)

    suspend fun report(r: ReportRow) = call<Unit>("POST", "/reports", null, json.encodeToString(ReportRow.serializer(), r))
    suspend fun blocked(): List<PersonRefRow> = call("GET", "/blocks", ListSerializer(PersonRefRow.serializer()))
    suspend fun block(person: String) = call<Unit>("POST", "/blocks", null, json.encodeToString(BlockRow.serializer(), BlockRow(person)))
    suspend fun unblock(person: String): List<PersonRefRow> = call("DELETE", "/blocks/${enc(person)}", ListSerializer(PersonRefRow.serializer()))
    suspend fun coaches(): List<PersonRefRow> = call("GET", "/me/coaches", ListSerializer(PersonRefRow.serializer()))
    suspend fun coachMembers(): List<CoachedMemberRow> = call("GET", "/coach/members", ListSerializer(CoachedMemberRow.serializer()))
    suspend fun memberDay(member: String, date: String): MemberDayRow = call("GET", "/dashboard/day?member=${enc(member)}&date=${enc(date)}", MemberDayRow.serializer())
    suspend fun memberSettings(member: String): app.anvilfit.core.model.UserSettings = call("GET", "/settings?member=${enc(member)}", app.anvilfit.core.model.UserSettings.serializer())
    suspend fun coachTasks() = call("GET", "/coach/tasks", ListSerializer(app.anvilfit.core.tasks.TaskInfo.serializer()))
    suspend fun taskProgress() = call("GET", "/coach/tasks/progress", ListSerializer(app.anvilfit.core.tasks.TaskProgress.serializer()))
    suspend fun saveCoachTask(id: String?, task: app.anvilfit.core.tasks.OwnTask, audience: Audience) =
        call<Unit>(if (id == null) "POST" else "PUT", if (id == null) "/coach/tasks" else "/coach/tasks/${enc(id)}",
            null, audience.body(json, task))
    suspend fun deleteCoachTask(id: String) = call<Unit>("DELETE", "/coach/tasks/${enc(id)}", null)

    suspend fun coachAnnouncements(): List<CoachAnnouncementRow> = call("GET", "/coach/announcements", ListSerializer(CoachAnnouncementRow.serializer()))
    suspend fun coachGroups(): List<CoachGroupRow> = call("GET", "/coach/groups", ListSerializer(CoachGroupRow.serializer()))
    suspend fun announce(id: String?, input: AnnouncementInput, audience: Audience) =
        call<Unit>(if (id == null) "POST" else "PUT", if (id == null) "/coach/announcements" else "/coach/announcements/${enc(id)}",
            null, audience.body(json, input))
    suspend fun deleteAnnouncement(id: String) { call<Unit>("DELETE", "/coach/announcements/${enc(id)}", null) }
    suspend fun coachOverview(days: Int): List<MemberSummaryRow> = call("GET", "/coach/overview?days=$days", ListSerializer(MemberSummaryRow.serializer()))
    suspend fun setMemberNotify(member: String, notify: Boolean): List<CoachedMemberRow> =
        call("PUT", "/coach/members/${enc(member)}/notify", ListSerializer(CoachedMemberRow.serializer()), json.encodeToString(NotifyBody.serializer(), NotifyBody(notify)))
    suspend fun signIns(): List<SignedInRow> = call("GET", "/account/sessions", ListSerializer(SignedInRow.serializer()))
    suspend fun signOutDevice(id: String) = call<Unit>("DELETE", "/account/sessions/${enc(id)}", null)
    suspend fun signOutOthers(): Int = call("POST", "/account/sessions/sign-out-others", SignedOutCount.serializer()).signedOut
    suspend fun changePassword(current: String, new: String) =
        call<Unit>("POST", "/account/password", null, json.encodeToString(PasswordChange.serializer(), PasswordChange(current, new)))

    suspend fun twoStep(): TwoStepStatus = call("GET", "/account/two-factor", TwoStepStatus.serializer())
    suspend fun twoStepSetup(password: String): TwoStepSetup =
        call("POST", "/account/two-factor/setup", TwoStepSetup.serializer(), json.encodeToString(TwoStepConfirm.serializer(), TwoStepConfirm(password)))
    suspend fun twoStepEnable(code: String): List<String> =
        call("POST", "/account/two-factor/enable", RecoveryCodesRow.serializer(), json.encodeToString(CodeOnly.serializer(), CodeOnly(code))).codes
    suspend fun newRecoveryCodes(password: String, code: String): List<String> =
        call("POST", "/account/two-factor/recovery-codes", RecoveryCodesRow.serializer(), json.encodeToString(TwoStepConfirm.serializer(), TwoStepConfirm(password, code))).codes
    suspend fun twoStepOff(password: String, code: String) =
        call<Unit>("POST", "/account/two-factor/disable", null, json.encodeToString(TwoStepConfirm.serializer(), TwoStepConfirm(password, code)))

    suspend fun registrationOpen(): Boolean = runCatching { call("GET", "/auth/registration", Registration.serializer()).open }.getOrDefault(false)

    suspend fun branding(): Branding = runCatching { call("GET", "/branding", Branding.serializer()) }.getOrDefault(Branding())

    /** A barcode looked up by the server (its cache, the member's own entries, Open Food Facts). [code]: digits only. */
    suspend fun barcode(code: String): BarcodeResult {
        require(code.all { it in '0'..'9' } && code.length in 8..14) { "not a barcode" }
        return call("GET", "/food/barcode/$code", BarcodeResult.serializer())
    }

    /** The member's latest distinct foods, to log again with one tap. */
    suspend fun recentFoods(): List<SyncRecord> = call("GET", "/food/recent", ListSerializer(SyncRecord.serializer()))

    /** Favourite foods, shaped like food entries (id = the favourite's). */
    suspend fun favouriteFoods(): List<SyncRecord> = call("GET", "/food/favourites", ListSerializer(SyncRecord.serializer()))
    suspend fun addFavourite(entryId: String) = call<Unit>("POST", "/food/favourites", null, json.encodeToString(FavouriteRequest.serializer(), FavouriteRequest(entryId)))
    suspend fun removeFavourite(id: String) = call<Unit>("DELETE", "/food/favourites/${java.net.URLEncoder.encode(id, "UTF-8")}", null)

    suspend fun setPicture(bytes: ByteArray?): String? {
        if (bytes != null) return call("PUT", "/me/picture", StoredImageRow.serializer(), binary = bytes).id
        call<Unit>("DELETE", "/me/picture", null)
        return null
    }

    suspend fun picture(user: String, version: String) = image("/profile-pictures/${enc(user)}?v=${enc(version)}")

    suspend fun me(): Me = call("GET", "/me", Me.serializer())
    suspend fun adminUsers(search: AccountSearch): AccountPageResult {
        val query = "q=${enc(search.query.trim())}&role=${search.role?.name.orEmpty()}&status=${search.status.name.lowercase()}" +
            "&limit=${AccountSearch.SIZE}&offset=${search.offset}"
        return call("GET", "/admin/users/search?$query", AccountPageResult.serializer())
    }

    suspend fun adminStorage() = call("GET", "/admin/storage", MapSerializer(String.serializer(), Long.serializer()))
    suspend fun adminRole(user: String, role: AdminRole) = call<Unit>("PUT", "/admin/users/${enc(user)}/role", null,
        buildJsonObject { put("role", role.name) }.toString())
    suspend fun adminDisabled(user: String, disabled: Boolean) = call<Unit>("PUT", "/admin/users/${enc(user)}/disabled", null,
        buildJsonObject { put("disabled", disabled) }.toString())
    suspend fun adminDelete(user: String) = call<Unit>("DELETE", "/admin/users/${enc(user)}", null)
    suspend fun adminRemovePicture(user: String) = call<Unit>("DELETE", "/admin/users/${enc(user)}/picture", null)
    suspend fun adminResetTwoFactor(user: String) = call<Unit>("DELETE", "/admin/users/${enc(user)}/two-factor", null)
    suspend fun adminReset(user: String) = call("POST", "/admin/users/${enc(user)}/reset", ResetLink.serializer(), "{}")

    suspend fun adminReports(closed: Boolean) = call("GET", "/admin/reports" + if (closed) "?status=closed" else "",
        ListSerializer(AdminReport.serializer()))
    suspend fun handleReport(id: String, action: ReportAction) = call<Unit>("POST", "/admin/reports/${enc(id)}", null,
        buildJsonObject { put("action", action.name.lowercase()) }.toString())

    suspend fun adminGroups() = call("GET", "/admin/groups", ListSerializer(AdminGroup.serializer()))
    suspend fun adminCoaches() = call("GET", "/admin/users", ListSerializer(AdminUser.serializer())).filter { it.canCoach }
    suspend fun assignments() = call("GET", "/admin/assignments", ListSerializer(CoachAssignment.serializer()))
    suspend fun changeAssignments(action: AssignmentAction, change: AssignmentChange) =
        call<Unit>("POST", "/admin/assignments/${action.name.lowercase()}", null, json.encodeToString(AssignmentChange.serializer(), change))

    suspend fun invites() = call("GET", "/invites", ListSerializer(AdminInvite.serializer()))
    suspend fun createInvite(input: InviteInput) = call("POST", "/invites", AdminInvite.serializer(),
        json.encodeToString(InviteInput.serializer(), input))
    suspend fun revokeInvite(id: String) = call<Unit>("DELETE", "/invites/${enc(id)}", null)
    fun inviteUrl(token: String) = "$base/#/join?invite=${enc(token)}"
    fun resetUrl(token: String) = "$base/#/reset?token=${enc(token)}"

    suspend fun adminSettings() = call("GET", "/admin/settings", AdminSettings.serializer())
    suspend fun updateAdminSettings(input: AdminSettings) = call<Unit>("PUT", "/admin/settings", null,
        json.encodeToString(AdminSettings.serializer(), input))
    suspend fun updateRules(text: String, askAgain: Boolean) = call<Unit>("PUT", "/admin/rules", null,
        buildJsonObject { put("text", text.trim()); put("askAgain", askAgain) }.toString())

    suspend fun version(): ServerVersion = call("GET", "/version", ServerVersion.serializer())

    /** The member's tasks on [date] (yyyy-mm-dd). */
    suspend fun tasksDay(date: String, member: String? = null): List<app.anvilfit.core.tasks.TaskDay> =
        call("GET", "/tasks/day?date=$date${memberQuery(member)}", ListSerializer(app.anvilfit.core.tasks.TaskDay.serializer()))

    suspend fun ownTasks(): List<app.anvilfit.core.tasks.TaskInfo> = call("GET", "/tasks/mine", ListSerializer(app.anvilfit.core.tasks.TaskInfo.serializer()))
    /** Adds an own task, or replaces [id]. */
    suspend fun saveOwnTask(id: String?, t: app.anvilfit.core.tasks.OwnTask) =
        call<Unit>(if (id == null) "POST" else "PUT", if (id == null) "/tasks/mine" else "/tasks/mine/${enc(id)}", null, json.encodeToString(app.anvilfit.core.tasks.OwnTask.serializer(), t))
    suspend fun deleteOwnTask(id: String) = call<Unit>("DELETE", "/tasks/mine/${enc(id)}", null)

    suspend fun taskDone(dayId: String, done: Boolean) =
        call<Unit>("POST", "/tasks/$dayId/done", null, json.encodeToString(app.anvilfit.core.tasks.DoneRequest.serializer(), app.anvilfit.core.tasks.DoneRequest(done)))

    suspend fun taskResult(dayId: String, req: app.anvilfit.core.tasks.ResultRequest) =
        call<Unit>("POST", "/tasks/$dayId/result", null, json.encodeToString(app.anvilfit.core.tasks.ResultRequest.serializer(), req))

    suspend fun units(): app.anvilfit.core.model.UnitSystem =
        runCatching { call("GET", "/settings", UnitsOnly.serializer()).units }.getOrDefault(app.anvilfit.core.model.UnitSystem.METRIC)

    suspend fun taskHistory(dayId: String, member: String? = null): List<PastResultRow> = call("GET", "/tasks/${enc(dayId)}/history${memberQuery(member, "?")}", ListSerializer(PastResultRow.serializer()))
    suspend fun taskSettings(): TaskSettings = runCatching { call("GET", "/settings", TaskSettings.serializer()) }.getOrDefault(TaskSettings())

    suspend fun exercise(id: String): ExerciseOnly = call("GET", "/exercises/${java.net.URLEncoder.encode(id, "UTF-8")}", ExerciseOnly.serializer())

    suspend fun emailStatus(): EmailStatusRow = call("GET", "/account/email", EmailStatusRow.serializer())
    suspend fun sendEmailConfirmation() = call<Unit>("POST", "/account/email/confirm", null)
    suspend fun mealPlans(): List<MealPlanRow> = call("GET", "/meal-plans", ListSerializer(MealPlanRow.serializer()))
    /** Follow [planId] from [startDate] (yyyy-mm-dd), or none (null). The plans as they are now. */
    suspend fun followPlan(planId: String?, startDate: String?): List<MealPlanRow> =
        call("PUT", "/meal-plans/active", ListSerializer(MealPlanRow.serializer()), json.encodeToString(ActivePlanBody.serializer(), ActivePlanBody(planId, startDate)))
    suspend fun deletePlan(id: String) = call<Unit>("DELETE", "/meal-plans/${enc(id)}", null)
    /** What the followed meal plan has on [date]; null when no plan is followed (or it hasn't started). */
    suspend fun planDay(date: String): PlanDayOnly? = call("GET", "/meal-plans/day?date=$date", PlanDayOnly.serializer().nullable)

    suspend fun personalRecords(): RecordsData = call("GET", "/personal-records", RecordsData.serializer())

    /** Counts a left-out workout in records again. */
    suspend fun countAgain(workoutId: String) = call<Unit>("DELETE", "/personal-records/excluded/${java.net.URLEncoder.encode(workoutId, "UTF-8")}", null)

    suspend fun addRecord(m: ManualRecord) = call<Unit>("POST", "/personal-records", null, json.encodeToString(ManualRecord.serializer(), m))

    /** Leaves a workout out of records, or deletes a hand-entered one. */
    suspend fun removeRecord(id: String) = call<Unit>("DELETE", "/personal-records/${java.net.URLEncoder.encode(id, "UTF-8")}", null)

    suspend fun sessions(): List<SessionRow> = call("GET", "/bookings/sessions", ListSerializer(SessionRow.serializer()))
    suspend fun book(id: String): SessionRow = call("POST", "/bookings/sessions/${java.net.URLEncoder.encode(id, "UTF-8")}/book", SessionRow.serializer())
    suspend fun unbook(id: String): SessionRow = call("DELETE", "/bookings/sessions/${java.net.URLEncoder.encode(id, "UTF-8")}/book", SessionRow.serializer())

    suspend fun workouts(): List<WorkoutRow> = call("GET", "/workouts", ListSerializer(WorkoutRow.serializer()))
    suspend fun programs(): List<ProgramRow> = call("GET", "/programs", ListSerializer(ProgramRow.serializer()))

    suspend fun exercises(text: String, muscle: String?, doable: Boolean, offset: Int): ExercisePageRow =
        call("GET", "/exercises?limit=30&offset=$offset&q=${enc(text)}&muscle=${enc(muscle.orEmpty())}&doable=$doable", ExercisePageRow.serializer())
    suspend fun saveWorkout(id: String?, w: app.anvilfit.core.exercises.Workout) =
        call<Unit>(if (id == null) "POST" else "PUT", if (id == null) "/workouts" else "/workouts/${enc(id)}", null, json.encodeToString(app.anvilfit.core.exercises.Workout.serializer(), w))
    suspend fun saveProgram(id: String?, p: app.anvilfit.core.exercises.Program) =
        call<Unit>(if (id == null) "POST" else "PUT", if (id == null) "/programs" else "/programs/${enc(id)}", null, json.encodeToString(app.anvilfit.core.exercises.Program.serializer(), p))
    suspend fun deleteWorkout(id: String) = call<Unit>("DELETE", "/workouts/${enc(id)}", null)
    suspend fun deleteProgram(id: String) = call<Unit>("DELETE", "/programs/${enc(id)}", null)

    /** An empty audience schedules the workout or program for the signed-in user. */
    suspend fun planWorkout(id: String, on: AssignRow, audience: Audience): AssignedCount = call("POST", "/workouts/${enc(id)}/assign", AssignedCount.serializer(), audience.body(json, on))

    suspend fun startProgram(id: String, date: String, audience: Audience): AssignedCount =
        call("POST", "/programs/${java.net.URLEncoder.encode(id, "UTF-8")}/assign", AssignedCount.serializer(), audience.body(json, StartProgram(date)))

    suspend fun chats(): List<ChatRow> = call("GET", "/chats", ListSerializer(ChatRow.serializer()))
    /** Newest posts first (each with its comments, oldest first); [before]: the page before that time. Reading the first page marks the chat read. */
    suspend fun chat(id: String, before: kotlin.time.Instant? = null): ChatPageRow =
        call("GET", "/chats/${enc(id)}${before?.let { "?before=" + enc(it.toString()) } ?: ""}", ChatPageRow.serializer())
    suspend fun post(chat: String, body: String, photos: List<String> = emptyList(), voice: String? = null, files: List<StoredFile> = emptyList()) = call<Unit>("POST", "/chats/${enc(chat)}/posts", null, json.encodeToString(ChatInputRow.serializer(), ChatInputRow(body, photos, voice, files)))
    suspend fun comment(chat: String, post: String, body: String, photos: List<String> = emptyList(), files: List<StoredFile> = emptyList()) =
        call<Unit>("POST", "/chats/${enc(chat)}/posts/${enc(post)}/comments", null, json.encodeToString(ChatInputRow.serializer(), ChatInputRow(body, photos, files = files)))
    suspend fun react(chat: String, message: String, emoji: String, on: Boolean) =
        call<Unit>("PUT", "/chats/${enc(chat)}/messages/${enc(message)}/reactions", null, json.encodeToString(ChatReactionChange.serializer(), ChatReactionChange(emoji, on)))
    suspend fun editChatMessage(chat: String, message: String, body: String, photos: List<String>) =
        call<Unit>("PUT", "/chats/${enc(chat)}/messages/${enc(message)}", null, json.encodeToString(ChatInputRow.serializer(), ChatInputRow(body, photos)))
    suspend fun deleteChatMessage(chat: String, message: String) = call<Unit>("DELETE", "/chats/${enc(chat)}/messages/${enc(message)}", null)
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    suspend fun conversations(): List<ConversationRow> = call("GET", "/messages", ListSerializer(ConversationRow.serializer()))
    suspend fun announcements(): List<AnnouncementRow> = call("GET", "/announcements", ListSerializer(AnnouncementRow.serializer()))

    /** A conversation's messages (oldest first); reading marks them read. [member]: whose account they're in, when it isn't the reader's. */
    suspend fun messages(c: ConversationRow, me: String?): List<MessageRow> =
        call("GET", "/comments?record=${java.net.URLEncoder.encode(c.id, "UTF-8")}${memberParam(c, me, "&")}", ListSerializer(MessageRow.serializer()))

    suspend fun send(c: ConversationRow, me: String?, body: String, photos: List<String> = emptyList(), voice: String? = null, files: List<StoredFile> = emptyList()) =
        call<Unit>("POST", "/comments${memberParam(c, me, "?")}", null, json.encodeToString(NewMessage.serializer(), NewMessage(c.id, body, photos, voice, files)))

    /** Changes the text of an own message; its pictures are sent again because the server takes them as given. */
    suspend fun editMessage(member: String?, m: MessageRow, body: String) =
        call<Unit>("PUT", "/comments/${enc(m.id)}${memberQuery(member, "?")}", null, json.encodeToString(ChatInputRow.serializer(), ChatInputRow(body, m.photos, files = m.files)))
    suspend fun deleteMessage(member: String?, id: String) = call<Unit>("DELETE", "/comments/${enc(id)}${memberQuery(member, "?")}", null)

    suspend fun notifications(limit: Int = 50): NotificationListRow = call("GET", "/notifications?limit=$limit", NotificationListRow.serializer())
    suspend fun markRead(ids: List<String>, all: Boolean = false) =
        call<Unit>("POST", "/notifications/read", null, json.encodeToString(MarkReadRow.serializer(), MarkReadRow(ids, all)))

    /** The comment thread on the member's whole [date] (created on first ask, like the website's Today). */
    suspend fun dayThread(date: java.time.LocalDate): String =
        call("GET", "/days/thread?date=$date", IdRow.serializer()).id
    /** Plain-language comments on the heart rate of the last weeks (English, like the website's). */
    /** A workout's charts, zones and splits, worked out by the server from what was recorded during it. */
    suspend fun workoutDetail(id: String, member: String? = null): app.anvilfit.core.hr.WorkoutDetail =
        call("GET", "/dashboard/workout?id=${enc(id)}" + memberQuery(member), app.anvilfit.core.hr.WorkoutDetail.serializer())
    /** Puts back the source app's version of an entry the member changed. */
    suspend fun revert(id: String) = call<Unit>("POST", "/records/${enc(id)}/revert", null, "{}")
    /** The instance's map tiles (set by its admin), for route maps. */
    suspend fun mapSettings(): MapSettingsRow = call("GET", "/meta/map", MapSettingsRow.serializer())
    suspend fun hrInsights(): List<app.anvilfit.core.hr.Insight> = call("GET", "/hr/insights", ListSerializer(app.anvilfit.core.hr.Insight.serializer()))
    suspend fun period(from: java.time.LocalDate, to: java.time.LocalDate): PeriodRow =
        call("GET", "/dashboard/period?from=$from&to=$to", PeriodRow.serializer())
    /** Comments on [record], and how many of them the reader hasn't seen, without marking anything read. */
    suspend fun commentCount(record: String, member: String? = null): ThreadCountRow =
        call("GET", "/comments/counts?records=${enc(record)}${memberQuery(member)}", MapSerializer(String.serializer(), ThreadCountRow.serializer()))[record] ?: ThreadCountRow()
    suspend fun comments(record: String, member: String? = null): List<MessageRow> =
        call("GET", "/comments?record=${enc(record)}${memberQuery(member)}", ListSerializer(MessageRow.serializer()))
    suspend fun comment(record: String, body: String, photos: List<String> = emptyList(), voice: String? = null, member: String? = null, files: List<StoredFile> = emptyList()) =
        call<Unit>("POST", "/comments${memberQuery(member, "?")}", null, json.encodeToString(NewMessage.serializer(), NewMessage(record, body, photos, voice, files)))

    private fun memberParam(c: ConversationRow?, me: String?, sep: String) = if (c != null && c.memberId != me) "${sep}member=${java.net.URLEncoder.encode(c.memberId, "UTF-8")}" else ""

    /** The account's time zone (days are counted in it, as on the website). */
    /** The product's front-of-pack photo, fetched by the server into the member's photos. */
    suspend fun productPhoto(code: String): ProductPhoto {
        require(code.all { it in '0'..'9' } && code.length in 8..14) { "not a barcode" }
        return call("POST", "/food/barcode/$code/photo", ProductPhoto.serializer())
    }

    /** The day's water target as the website shows it; null if it can't be asked. */
    suspend fun waterGoalOn(date: String): WaterGoalOnly? = runCatching { call("GET", "/dashboard/day?date=$date", WaterGoalOnly.serializer()) }.getOrNull()

    /** Sets only the account's time zone; gives the settings as they now are. */
    suspend fun setTimeZone(zone: String): PhoneSettings = call("PUT", "/settings/time-zone", PhoneSettings.serializer(), json.encodeToString(TimeZoneUpdate.serializer(), TimeZoneUpdate(zone)))

    suspend fun hrTimeline(from: kotlin.time.Instant, to: kotlin.time.Instant): HrTimelineRow =
        call("GET", "/hr/timeline?from=${enc(from.toString())}&to=${enc(to.toString())}", HrTimelineRow.serializer())

    suspend fun dayTarget(date: java.time.LocalDate): DayTargetRow = call("GET", "/dashboard/day?date=$date", DayTargetRow.serializer())

    /**
     * The settings as the server sends them, untyped, so the goal wizard keeps the parts of a goal this app
     * version doesn't know about.
     */
    suspend fun settingsJson(): kotlinx.serialization.json.JsonObject = call("GET", "/settings", kotlinx.serialization.json.JsonObject.serializer())
    /** Changes only what's named (see [setTo], [addTo], [removeFrom]); answers with all settings as they are then. */
    suspend fun changeSettings(change: kotlinx.serialization.json.JsonObject): app.anvilfit.core.model.UserSettings =
        call("PUT", "/settings/changes", app.anvilfit.core.model.UserSettings.serializer(), change.toString())
    suspend fun userSettings(): app.anvilfit.core.model.UserSettings = call("GET", "/settings", app.anvilfit.core.model.UserSettings.serializer())
    suspend fun goalPreview(settings: kotlinx.serialization.json.JsonObject, weightKg: Double?): GoalPreviewRow =
        call("POST", "/goals/preview", GoalPreviewRow.serializer(), json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(),
            kotlinx.serialization.json.buildJsonObject {
                put("settings", settings)
                if (weightKg != null) put("weightKg", kotlinx.serialization.json.JsonPrimitive(weightKg))
            }))

    suspend fun goalWeight(): Double? = call("GET", "/settings", GoalWeightOnly.serializer()).goalWeightKg

    suspend fun energyDays(from: java.time.LocalDate, to: java.time.LocalDate): List<EnergyDayRow> =
        call("GET", "/energy/days?from=$from&to=$to", ListSerializer(EnergyDayRow.serializer()))

    suspend fun phoneSettings(): PhoneSettings? = runCatching { call("GET", "/settings", PhoneSettings.serializer()) }.getOrNull()

    /** The server's VAPID public key (base64url), which signs its pushes. */
    suspend fun pushKey(): String = call("GET", "/push/key", PushKey.serializer()).publicKey

    suspend fun subscribe(s: NewSubscription) {
        call<Unit>("POST", "/push/subscriptions", null, json.encodeToString(NewSubscription.serializer(), s))
    }

    suspend fun unsubscribe(endpoint: String) {
        call<Unit>("DELETE", "/push/subscriptions?endpoint=" + java.net.URLEncoder.encode(endpoint, "UTF-8"), null)
    }

    /** Deletes the account and all its data on the server. */
    suspend fun deleteAccount(password: String) {
        call<Unit>("POST", "/account/delete", null, json.encodeToString(PasswordOnly.serializer(), PasswordOnly(password)))
    }

    /** Sets the name others see; "" clears it. */
    suspend fun setName(name: String) = call<Unit>("PUT", "/account/name", null, json.encodeToString(NameChange.serializer(), NameChange(name)))

    suspend fun logout() { runCatching { call<Unit>("POST", "/auth/logout", null) } }

    suspend fun push(changes: List<SyncChange>): PushResponse = try {
        call("POST", "/sync/changes", PushResponse.serializer(), json.encodeToString(PushRequest.serializer(), PushRequest(changes)))
    } catch (e: ApiException) {
        if (e.status == 413) throw app.anvilfit.core.sync.PushTooLargeException(e.message ?: "too large") else throw e
    }

    /** A coach's entries into an assigned member's account (check-ins and progress photos only; the server stamps them as the coach's). */
    suspend fun pushForMember(member: String, changes: List<SyncChange>): PushResponse =
        call("POST", "/sync/changes?member=${enc(member)}", PushResponse.serializer(), json.encodeToString(PushRequest.serializer(), PushRequest(changes)))

    suspend fun pull(since: Long, limit: Int = 500): ChangesResponse = call("GET", "/sync/changes?since=$since&limit=$limit", ChangesResponse.serializer())

    suspend fun uploadFile(name: String, chunks: List<ByteArray>): StoredFile =
        upload("/media/files", chunks, null, StoredFile.serializer(), "name=${enc(name)}")

    suspend fun downloadFile(file: StoredFile, member: String?, out: java.io.OutputStream) {
        require(Regex("[0-9a-fA-F-]{36}").matches(file.id))
        require(file.size in 1..app.anvilfit.core.media.Attachments.MAX_BYTES)
        download("/media/files/${file.id}" + memberQuery(member, "?")) { input ->
            val buffer = ByteArray(8192)
            var remaining = file.size
            while (remaining > 0) {
                val n = input.read(buffer, 0, minOf(remaining, buffer.size))
                if (n < 0) throw java.io.EOFException()
                out.write(buffer, 0, n)
                remaining -= n
            }
            if (input.read() != -1) throw IOException("Unexpected file length")
        }
    }

    /** Uploads a picture to the account's photos (the server turns it upright, shrinks it and strips its metadata). */
    suspend fun uploadPhoto(bytes: ByteArray, member: String? = null): StoredImageRow = upload("/media", listOf(bytes), member, StoredImageRow.serializer())
    /** Uploads a voice note (Opus in Ogg, as the phone records it); the server rewrites it into its own WebM. */
    suspend fun uploadVoice(bytes: ByteArray, member: String? = null): StoredVoiceRow = upload("/media/voice", listOf(bytes), member, StoredVoiceRow.serializer())

    /**
     * A workout from a route file (GPX, TCX, FIT, KML, KMZ or GeoJSON). A file without times uses [start] and
     * [minutes]; with [merge], a route overlapping a workout already there is added to it instead.
     */
    suspend fun importRoute(chunks: List<ByteArray>, filename: String, start: kotlin.time.Instant, minutes: Int, merge: Boolean): RouteImportRow =
        upload("/import/route", chunks, null, RouteImportRow.serializer(), "filename=${enc(filename)}&start=${enc(start.toString())}&durationMin=$minutes&merge=$merge")

    /** Sends [chunks] as one request body. With [member], a coach's upload for that member: it's stored in the member's account. */
    private suspend fun <T> upload(path: String, chunks: List<ByteArray>, member: String?, out: kotlinx.serialization.KSerializer<T>, query: String = ""): T = withContext(Dispatchers.IO) {
        require(member == null || Regex("[0-9a-fA-F-]{36}").matches(member)) { "not a member id" }
        val q = listOfNotNull(query.ifEmpty { null }, member?.let { "member=$it" }).joinToString("&")
        val conn = open("$base/api/v1$path" + (if (q.isEmpty()) "" else "?$q"))
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 120_000
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(chunks.sumOf { it.size })
            conn.setRequestProperty("Content-Type", "application/octet-stream")
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            conn.outputStream.use { stream -> chunks.forEach { stream.write(it) } }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (status !in 200..299) {
                val body = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                val msg = runCatching { body?.get("error")?.jsonPrimitive?.content }.getOrNull()
                val code = runCatching { body?.get("code")?.jsonPrimitive?.content }.getOrNull()
                val params = runCatching { body?.get("params")?.jsonObject?.mapValues { it.value.jsonPrimitive.content } }.getOrNull().orEmpty()
                throw ApiException(status, msg ?: "HTTP $status", code, params)
            }
            json.decodeFromString(out, text)
        } finally {
            conn.disconnect()
        }
    }

    private fun memberQuery(member: String?, separator: String = "&") = member?.let { "${separator}member=${enc(it)}" }.orEmpty()

    /** Includes only the route the server allows this coach to see. */
    suspend fun memberRecord(member: String, id: String): SyncRecord =
        call("GET", "/records/${enc(id)}?member=${enc(member)}", SyncRecord.serializer())

    /** The account's records of [kinds] between two times (without workout routes). */
    suspend fun records(kinds: List<String>, from: kotlin.time.Instant, to: kotlin.time.Instant, member: String? = null): List<SyncRecord> =
        call("GET", "/records?kinds=${kinds.joinToString(",")}&from=${enc(from.toString())}&to=${enc(to.toString())}&routes=0" + memberQuery(member), ListSerializer(SyncRecord.serializer()))

    /** The server filters a member’s gallery to the photos this coach may see. */
    suspend fun progressPhotos(member: String? = null): List<SyncRecord> =
        call("GET", "/records?kinds=progress_photo&from=2000-01-01T00:00:00Z&to=${enc(kotlin.time.Clock.System.now().plus(kotlin.time.Duration.parse("1d")).toString())}" +
            member?.let { "&member=${enc(it)}" }.orEmpty(), ListSerializer(SyncRecord.serializer()))

    /** A picture's bytes (a JPEG); [thumb] for the small version; [member] when it's in a member's account (a coach reading). */
    suspend fun photo(mediaId: String, thumb: Boolean, member: String? = null): ByteArray {
        require(Regex("[0-9a-fA-F-]{36}").matches(mediaId)) { "not a picture id" }
        require(member == null || Regex("[0-9a-fA-F-]{36}").matches(member)) { "not a member id" }
        val query = listOfNotNull("size=thumb".takeIf { thumb }, member?.let { "member=$it" }).joinToString("&")
        return image("/media/$mediaId" + if (query.isEmpty()) "" else "?$query")
    }

    private suspend fun image(path: String): ByteArray = download(path) { it.readBytes() }

    private suspend fun <T> download(path: String, read: (java.io.InputStream) -> T): T = withContext(Dispatchers.IO) {
        val conn = open("$base/api/v1$path")
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            val status = conn.responseCode
            if (status !in 200..299) throw ApiException(status, "HTTP $status", null)
            conn.inputStream.use(read)
        } finally {
            conn.disconnect()
        }
    }

    /** Streams the account's export (a zip that any AnvilFit server can import) into [out]. */
    suspend fun exportTo(out: java.io.OutputStream): Long = withContext(Dispatchers.IO) {
        val conn = open("$base/api/v1/account/export")
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 120_000
            conn.instanceFollowRedirects = false
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            val status = conn.responseCode
            if (status !in 200..299) {
                val text = conn.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
                val msg = runCatching { json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()
                throw ApiException(status, msg ?: "HTTP $status", null)
            }
            conn.inputStream.use { it.copyTo(out) }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun <T> call(method: String, path: String, out: KSerializer<T>?, body: String? = null, binary: ByteArray? = null): T = withContext(Dispatchers.IO) {
        val conn = open("$base/api/v1$path")
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept", "application/json")
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            val payload = binary ?: body?.toByteArray()
            if (payload != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(payload.size)
                conn.setRequestProperty("Content-Type", if (binary == null) "application/json" else "application/octet-stream")
                conn.outputStream.use { it.write(payload) }
            }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (status !in 200..299) {
                val body = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                val msg = runCatching { body?.get("error")?.jsonPrimitive?.content }.getOrNull()
                val code = runCatching { body?.get("code")?.jsonPrimitive?.content }.getOrNull()
                val params = runCatching { body?.get("params")?.jsonObject?.mapValues { it.value.jsonPrimitive.content } }.getOrNull().orEmpty()
                if (code == "rules_not_accepted") onRulesNeeded()
                throw ApiException(status, msg ?: "HTTP $status", code, params)
            }
            @Suppress("UNCHECKED_CAST")
            if (out == null) Unit as T else if (status == 204 || text.isEmpty()) null as T else json.decodeFromString(out, text)
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection {
        val u = URI(url).toURL()
        LocalNetwork.check(u)
        return u.openConnection() as HttpURLConnection
    }

    companion object {
        /** "fit.example.com" → "https://fit.example.com"; trailing slashes and a pasted "/api/v1" dropped. */
        fun normalize(url: String): String {
            var u = url.trim().trimEnd('/')
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
            return u.removeSuffix("/api/v1").trimEnd('/')
        }
    }
}

/** The instance's map tile server: {z}, {x} and {y} in [tileUrl] are replaced. */
@Serializable
data class MapSettingsRow(val enabled: Boolean = false, val tileUrl: String = "", val attribution: String = "", val maxZoom: Int = 19)
