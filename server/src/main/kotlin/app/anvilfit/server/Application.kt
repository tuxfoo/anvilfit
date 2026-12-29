// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.sync.PushRequest
import app.anvilfit.core.sync.PushResponse
import app.anvilfit.server.moderation.view
import app.anvilfit.server.db.transaction
import app.anvilfit.server.admin.InstanceSettings
import app.anvilfit.server.admin.InstanceSettingsRepository
import app.anvilfit.server.admin.Branding
import app.anvilfit.server.admin.toPublic
import app.anvilfit.server.auth.Role
import app.anvilfit.server.media.StoredFile
import app.anvilfit.server.media.ImageKind
import app.anvilfit.server.media.MediaException
import app.anvilfit.server.media.PictureVersions
import app.anvilfit.server.media.MediaStore
import io.ktor.http.CacheControl
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.delete
import java.util.UUID
import app.anvilfit.core.model.ExerciseType
import app.anvilfit.core.routes.RouteFiles
import app.anvilfit.core.routes.RouteParseException
import app.anvilfit.server.routes.RouteImportConflict
import app.anvilfit.server.routes.RouteImporter
import app.anvilfit.core.routes.GpxWriter
import app.anvilfit.server.push.HttpPushTransport
import app.anvilfit.server.push.NewSubscription
import app.anvilfit.server.push.Push
import app.anvilfit.server.push.PushException
import app.anvilfit.server.push.PushFacts
import app.anvilfit.server.push.PushMessage
import app.anvilfit.server.push.PushTransport
import app.anvilfit.server.push.Vapid
import app.anvilfit.server.coach.CoachAssignments
import app.anvilfit.server.comments.CommentException
import app.anvilfit.server.comments.CommentInput
import app.anvilfit.server.comments.CommentThread
import app.anvilfit.server.comments.Comments
import app.anvilfit.server.comments.NewComment
import app.anvilfit.server.comments.ReactionRequest
import app.anvilfit.server.comments.Reactions
import app.anvilfit.server.comments.Conversations
import app.anvilfit.server.notify.MarkRead
import app.anvilfit.server.notify.NotificationType
import app.anvilfit.server.auth.NewInvite
import app.anvilfit.server.tasks.AnnouncementInput
import app.anvilfit.server.tasks.DayData
import app.anvilfit.server.tasks.DoneRequest
import app.anvilfit.server.tasks.GroupInput
import app.anvilfit.server.tasks.GroupPost
import app.anvilfit.server.tasks.NewTask
import app.anvilfit.server.tasks.PostInput
import app.anvilfit.server.tasks.ResultRequest
import app.anvilfit.server.tasks.TaskException
import app.anvilfit.server.tasks.Tasks
import app.anvilfit.server.notify.Notifications
import app.anvilfit.server.notify.notificationCategory
import app.anvilfit.server.notify.notificationText
import app.anvilfit.server.notify.notificationUrl
import app.anvilfit.core.sync.Payloads
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.days
import io.ktor.server.response.respondText
import app.anvilfit.server.auth.AccountException
import app.anvilfit.server.auth.AccountDisabledException
import app.anvilfit.server.auth.Accounts
import app.anvilfit.server.auth.UserPrincipal
import app.anvilfit.server.sync.SyncRepository
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
import io.ktor.server.auth.principal
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.request.contentType
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.application.ApplicationCall
import app.anvilfit.core.model.NutrientCatalog
import app.anvilfit.core.model.UserSettings
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.dashboard.DashboardService
import app.anvilfit.server.dashboard.RecordQueries
import app.anvilfit.core.model.kindsHiddenFromCoaches
import app.anvilfit.server.settings.SettingsRepository
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import app.anvilfit.server.account.AccountTransfer
import app.anvilfit.server.account.ImportException
import app.anvilfit.server.account.ImportOptions
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondOutputStream
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.hours
import io.ktor.server.http.content.staticFiles
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.compression.matchContentType
import io.ktor.server.plugins.compression.minimumSize
import java.io.File
import kotlin.time.Instant
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import javax.sql.DataSource
import app.anvilfit.server.security.BodyLimit
import app.anvilfit.server.security.PayloadTooLargeException
import app.anvilfit.server.security.RateLimiter
import app.anvilfit.server.security.SecurityHeaders
import app.anvilfit.server.security.TooManyAttemptsException
import app.anvilfit.server.security.bodyLimitFor
import app.anvilfit.server.security.clientAddress
import app.anvilfit.server.security.tileSource

/** Only display and sharing information needed on member pages. Keep UserSettings wire-compatible. */
@Serializable
private data class MemberSettings(
    val timeZone: String,
    val units: app.anvilfit.core.model.UnitSystem,
    val hiddenFromCoaches: Set<String>,
    val shareProgressPhotos: Boolean,
    val fasting: FastingDisplay,
) {
    @Serializable
    data class FastingDisplay(val enabled: Boolean)
}

@Serializable
data class RegisterRequest(
    val email: String, val password: String, val displayName: String = "", val invite: String? = null, val acceptRules: Boolean = false,
    /** The sign-up device's time zone (an IANA name): the account's days start there from the first sync. */
    val timeZone: String? = null,
)

/** Just the time zone, for apps that set it from the device (`PUT /settings/time-zone`). */
@Serializable
data class TimeZoneUpdate(val timeZone: String)

/** The web app manifest (see `GET /manifest.webmanifest`). */
@Serializable
data class WebManifest(
    val name: String,
    @kotlinx.serialization.SerialName("short_name") val shortName: String,
    @kotlinx.serialization.SerialName("theme_color") val themeColor: String,
    @kotlinx.serialization.SerialName("background_color") val backgroundColor: String,
    val icons: List<WebManifestIcon>,
    @kotlinx.serialization.SerialName("start_url") val startUrl: String = "/",
    val scope: String = "/",
    val display: String = "standalone",
)

@Serializable
data class WebManifestIcon(val src: String, val sizes: String, val type: String, val purpose: String)

private val manifestJson = kotlinx.serialization.json.Json { encodeDefaults = true }

/** An image's width and height from its header, or null if it can't be read. */
internal fun imageSize(bytes: ByteArray): Pair<Int, Int>? = runCatching {
    javax.imageio.ImageIO.createImageInputStream(java.io.ByteArrayInputStream(bytes)).use { stream ->
        val reader = javax.imageio.ImageIO.getImageReaders(stream).asSequence().firstOrNull() ?: return null
        try { reader.input = stream; reader.getWidth(0) to reader.getHeight(0) } finally { reader.dispose() }
    }
}.getOrNull()

/** An IANA zone name the server knows, or null. */
internal fun knownZone(name: String?): String? = name?.trim()?.takeIf { it.length in 1..64 && runCatching { TimeZone.of(it) }.isSuccess }

@Serializable
data class RegisterResponse(val userId: String)

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
    val deviceLabel: String = "unknown",
    /** The authenticator app's code (or a recovery code) for accounts with two-step sign-in. */
    val code: String? = null,
)

/** Confirming who's asking before a two-step sign-in change: the password, and a code when it's on. */
@Serializable
data class TwoFactorConfirm(val password: String, val code: String? = null)

@Serializable
data class TwoFactorCode(val code: String)

/** [credential]: the browser's PublicKeyCredential.toJSON(). */
@Serializable
data class PasskeySignIn(val challengeId: String, val credential: kotlinx.serialization.json.JsonObject, val deviceLabel: String = "unknown")

@Serializable
data class PasskeyAdd(val challengeId: String, val credential: kotlinx.serialization.json.JsonObject, val label: String = "")

@Serializable
data class PasswordOnly(val password: String)

@Serializable
data class MeResponse(
    val userId: String, val email: String, val role: Role, val isAdmin: Boolean, val isStaff: Boolean, val mustAcceptRules: Boolean = false,
    /** Scheduling and bookings are on for this server. */
    val bookings: Boolean = true,
    /** The name shown to others; "" when none was chosen. */
    val displayName: String = "",
    val picture: String? = null,
)

@Serializable
data class RoleRequest(val role: Role)

/** Which AnvilFit this server is: the release and the commit it was built from (null outside an image). */
@Serializable
data class VersionResponse(val version: String, val commit: String? = null)

object ServerVersion {
    val version: String = ServerVersion::class.java.getResource("/anvilfit-version.txt")?.readText()?.trim()?.takeIf { it.isNotEmpty() } ?: "dev"
    val commit: String? = System.getenv("ANVILFIT_COMMIT")?.trim()?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{7,40}")) }?.take(12)
}

@Serializable
data class PasswordChange(val current: String, val new: String)

@Serializable
data class NameChange(val displayName: String)

@Serializable
data class DeleteAccountRequest(val password: String)

@Serializable
data class DisableRequest(val disabled: Boolean)

@Serializable
data class ResetRequest(val token: String, val password: String)

@Serializable
data class BulkAssignment(val coachId: String, val memberIds: List<String> = emptyList(), val groupIds: List<String> = emptyList(), val notify: Boolean = true) {
    private fun uuid(s: String) = runCatching { UUID.fromString(s) }.getOrNull() ?: throw IllegalArgumentException("bad id")
    fun coach(): UUID = uuid(coachId)
    fun members(): List<UUID> = memberIds.map(::uuid)
    fun groups(): List<UUID> = groupIds.map(::uuid)
}

/** Whether a coach is told about a member's new entries and comments. */
@Serializable
data class NotifyRequest(val notify: Boolean)

@Serializable
data class BulkResult(val changed: Int, val assignments: List<app.anvilfit.server.coach.Assignment>)

@Serializable
data class AssignmentRequest(val coachId: String, val memberId: String, val notify: Boolean = true) {
    fun coachUuid(): UUID = runCatching { UUID.fromString(coachId) }.getOrNull() ?: throw IllegalArgumentException("bad coach id")
    fun memberUuid(): UUID = runCatching { UUID.fromString(memberId) }.getOrNull() ?: throw IllegalArgumentException("bad member id")
}

@Serializable
data class StorageUsage(val usedBytes: Long, val quotaBytes: Long?)

/** What staff may change about the portal's look (the logo has its own upload endpoint). */
@Serializable
data class BrandingUpdate(val name: String? = null, val welcome: String? = null, val accentColor: String? = null)

@Serializable
/** [code] is a stable value for clients to act on, e.g. "two_factor_required". */
data class ErrorResponse(val error: String, val code: String? = null, val params: Map<String, String>? = null)

typealias BarcodeResult = app.anvilfit.core.food.BarcodeResult
typealias FoodPhoto = app.anvilfit.core.food.FoodPhoto

fun Application.anvilfit(
    config: Config,
    dataSource: DataSource,
    pushTransport: PushTransport = HttpPushTransport(),
    // The admin's own mirror (ANVILFIT_FOOD_DB_URL) may be on the LAN; anything else must be public.
    foodHttp: app.anvilfit.server.food.FoodHttp = app.anvilfit.server.food.JavaFoodHttp(
        trustedHosts = setOfNotNull(runCatching { java.net.URI(config.foodDbUrl).host }.getOrNull()) - "world.openfoodfacts.org",
    ),
    mailSender: app.anvilfit.server.email.MailSender = app.anvilfit.server.email.Smtp,
) {
    val instance = InstanceSettingsRepository(dataSource, InstanceSettings(registrationOpen = config.registrationOpen))
    val accounts = Accounts(dataSource, { instance.get().registrationOpen }, config.tokenLifetime)
    /** The storage limit in MB for the account media is stored in; it follows that account's role (0 = no limit). */
    fun quotaMbOf(owner: UUID): Int = instance.get().quotaMbFor(accounts.roleOf(owner) ?: Role.MEMBER)
    val sync = SyncRepository(dataSource)
    val settingsRepo = SettingsRepository(dataSource)
    val queries = RecordQueries(dataSource)
    val dashboard = DashboardService(queries, settingsRepo)
    val personalRecords = app.anvilfit.server.records.PersonalRecords(dataSource, queries)
    val mealPlans = app.anvilfit.server.food.MealPlanStore(dataSource)
    val bookings = app.anvilfit.server.bookings.Bookings(dataSource)
    val exercises = app.anvilfit.server.exercises.ExerciseLibrary(dataSource)
    val workouts = app.anvilfit.server.exercises.WorkoutStore(dataSource)
    runCatching { exercises.seed() }
        .onSuccess { if (it > 0) log.info("loaded $it exercises into the library") }
        .onFailure { log.error("loading the exercise library failed", it) }
    if (config.mediaKeyFile == null) app.anvilfit.server.media.requireUnencryptedDatabase(dataSource)
    val mediaCrypto = config.mediaKeyFile?.let { app.anvilfit.server.media.loadMediaKey(dataSource, it, config.mediaKeyLost) { m -> log.error(m) } }
    val media = MediaStore(dataSource, mediaCrypto)
    fun ApplicationCall.pictures() = PictureVersions(media, principal<UserPrincipal>()!!)
    val twoFactor = app.anvilfit.server.auth.TwoFactor(dataSource, mediaCrypto)
    val passkeys = app.anvilfit.server.auth.Passkeys(dataSource)
    if (config.mediaKeyFile == null) log.warn("ANVILFIT_MEDIA_KEY_FILE is not set: photos are stored unencrypted")
    else launch(Dispatchers.IO) {
        runCatching { media.encryptExisting() }
            .onSuccess { if (it > 0) log.info("encrypted $it stored images") }
            .onFailure { log.error("encrypting stored images failed", it) }
    }
    val routeImporter = RouteImporter(dataSource, sync, queries)
    val coaching = CoachAssignments(dataSource)
    val comments = Comments(dataSource)
    val notifications = Notifications(dataSource)
    val mailer = app.anvilfit.server.email.Mailer(dataSource, instance, settingsRepo, notifications, mediaCrypto, mailSender)
    // Morning digests go out once each person's clock passes 7:00.
    launch(Dispatchers.IO) {
        while (isActive) {
            runCatching { mailer.digests() }.onFailure { log.warn("email digests failed", it) }
            delay(10.minutes)
        }
    }
    val vapid = config.pushKeyFile?.let { Vapid.fromKeyFile(it, config.pushContact) } ?: Vapid.ephemeral(config.pushContact)
    if (config.pushKeyFile == null) log.warn("ANVILFIT_PUSH_KEY_FILE is not set: push subscriptions stop working when the server restarts")
    val push = Push(dataSource, vapid, pushTransport, config.pushAllowPrivate)
    notifications.listener = { to, type, member, actor, kind, groupKey ->
        val title = app.anvilfit.server.notify.singleLine(instance.get().branding.name?.takeIf { it.isNotBlank() } ?: "AnvilFit")
        val category = notificationCategory(type, kind)
        val group = if (type == NotificationType.GROUP_CHAT) groupKey.removePrefix("chat:").let { runCatching { UUID.fromString(it) }.getOrNull() }?.let(notifications::groupName) else null
        val wanted = to.filter { category == null || category !in settingsRepo.get(it).pushOff }
        // The member reads "your workout"; their coaches read "Sam's workout".
        // Each recipient sees names as they may (no addresses between members of a group chat).
        for ((key, recipients) in to.groupBy { Triple(it == member, notifications.nameFor(actor, it), notifications.nameFor(member, it)) }) {
            val (mine, actorName, memberName) = key
            val body = notificationText(type, kind, actorName, memberName, mine, group)
            val url = notificationUrl(type, kind, mine)
            val pushTo = recipients.filter { it in wanted }
            if (pushTo.isNotEmpty()) {
                val facts = PushFacts(type, kind, actorName, memberName, mine = mine, own = actor == member, group = group)
                push.send(pushTo, PushMessage(title, body, url, groupKey.take(64), facts)) { user ->
                    notifications.canDeliver(user, groupKey, actor)
                }
            }
            mailer.notify(recipients, category, groupKey, title, body, url)
        }
    }
    val tasks = Tasks(dataSource)
    val reactions = Reactions(dataSource)
    val conversations = Conversations(dataSource, comments)
    val dayThreads = app.anvilfit.server.comments.DayThreads(dataSource)
    val invites = app.anvilfit.server.auth.Invites(dataSource)
    val food = app.anvilfit.server.food.FoodLookup(dataSource, config.foodDbUrl, foodHttp)
    val favourites = app.anvilfit.server.food.FoodFavourites(dataSource)
    val moderation = app.anvilfit.server.moderation.Moderation(dataSource)
    val groupChat = app.anvilfit.server.groupchat.GroupChat(dataSource)
    /** Has [user] agreed to the community rules since they last really changed? */
    fun rulesCurrent(user: UUID): Boolean {
        val at = accounts.rulesAcceptedAt(user) ?: return false
        val changed = instance.get().rules.changedAt?.let(java.time.Instant::parse) ?: return true
        return !at.isBefore(changed)
    }
    /** On a demo server, the shared accounts can't be locked, taken over or removed by one tester. */
    fun demoLocked(user: UUID) {
        if (config.demo && accounts.emailOf(user)?.let(app.anvilfit.server.tools.DemoSeed::isShared) == true)
            throw ForbiddenException("this is a shared demo account, so that's turned off: create your own account to try it")
    }
    /** People [user] blocked. Email addresses only of their coaches and members: fellow group members see names only. */
    fun blockedList(user: UUID): List<app.anvilfit.server.coach.PersonRef> {
        val known = (coaching.coachesOf(user) + coaching.membersOf(user)).map { it.id }.toSet()
        return moderation.blockedPeople(user).map { if (it.id in known) it else it.copy(email = "", displayName = app.anvilfit.server.groupchat.GroupChat.name(it.displayName)) }
    }
    /** A co-coach may keep an existing attachment. New uploads must be the writer's own. */
    fun checkAttachments(owner: UUID, photos: List<String>, files: List<StoredFile>,
                         task: UUID? = null, post: UUID? = null) {
        val kept = if (files.isNotEmpty() && (task != null || post != null)) tasks.managedFiles(owner, task, post) else emptyList()
        media.checkFiles(owner, files, photos, kept)
        val ids = photos.map { runCatching { UUID.fromString(it) }.getOrNull() ?: throw IllegalArgumentException("bad photo id") }
        if (media.owned(owner, ids, "photo").size != ids.toSet().size) throw IllegalArgumentException("unknown photo")
    }
    fun requireRules(user: UUID) { if (!rulesCurrent(user)) throw app.anvilfit.server.moderation.RulesNotAcceptedException() }
    /** Steps and workouts on a member's local day, for tasks that check themselves. */
    fun dayData(view: RecordQueries, member: UUID, day: LocalDate, tz: TimeZone): DayData {
        val from = day.atStartOfDayIn(tz)
        val to = day.plus(DatePeriod(days = 1)).atStartOfDayIn(tz)
        val recs = view.inRange(member, listOf(RecordKinds.STEPS, RecordKinds.EXERCISE_SESSION), from, to)
        return DayData(
            hidden = view.hidden,
            steps = app.anvilfit.core.activity.SessionMetrics.stepsBetween(from, to, recs.filter { it.kind == RecordKinds.STEPS }.map(Payloads::steps)),
            workouts = recs.count { it.kind == RecordKinds.EXERCISE_SESSION && it.startTime >= from },
        )
    }
    /** Coaches told about [member]'s entries and comments (shared coaches may have it off). */
    fun coachIds(member: UUID) = coaching.notifiedCoachesOf(member)
    /**
     * Who hears that [member] finished [task]: the coach who set it, and the other coaches of its groups
     * who are told about this member (e.g. one covering for a sick colleague).
     */
    fun taskDoneTo(task: app.anvilfit.server.tasks.TaskView, member: UUID): List<UUID> {
        if (task.auto?.hiddenBy(settingsRepo.get(member).kindsHiddenFromCoaches()) == true) return emptyList()
        val creator = task.createdBy?.id?.let(UUID::fromString)
        val cover = tasks.groupCoachesFor(UUID.fromString(task.id), member).intersect(coachIds(member).toSet())
        return (listOfNotNull(creator) + cover).distinct().filter { coaching.isAssigned(it, member) }
    }
    /** Notifications never get in the way of saving: failures are logged. */
    /** Sessions as a calendar: for a member, who runs each; for its coach, how many booked. */
    fun icsOf(reader: UUID, sessions: List<app.anvilfit.server.bookings.SessionView>, name: String): String {
        val now = Clock.System.now()
        val events = sessions.map { s ->
            val running = s.coach.id == reader.toString()
            val who = if (running) "Booked: ${s.booked} of ${s.capacity}" else "With ${s.coach.displayName.ifBlank { s.coach.email }}"
            app.anvilfit.server.bookings.IcsEvent(
                uid = "${s.id}@anvilfit", start = s.startsAt, end = s.endsAt, summary = s.title,
                description = listOf(s.description, who).filter { it.isNotBlank() }.joinToString("\n\n"),
                location = s.location, cancelled = s.cancelled, updated = s.updatedAt ?: now,
            )
        }
        return app.anvilfit.server.bookings.Ics.calendar(name, events, now)
    }
    fun tell(what: String, block: () -> Unit) = runCatching(block).onFailure { log.warn("notification ($what) failed", it) }
    fun tellAnnouncement(coach: UUID, post: GroupPost, members: List<UUID>) = tell("announcement") {
        for (m in members) notifications.notify(listOf(m), NotificationType.ANNOUNCEMENT, m, coach, "announcement",
            UUID.fromString(post.id), post.createdAt, "announcement:${post.id}")
    }
    /** Tells each person in a group chat on their own account (so the bell shows it), grouped per chat. */
    fun tellChat(group: UUID, to: List<UUID>, actor: UUID) = tell("group chat") {
        for (u in to) notifications.notify(listOf(u), NotificationType.GROUP_CHAT, u, actor, "group_chat", group, null, "chat:$group")
    }
    /** New personal records: the member hears it, and so do their coaches unless the member keeps workouts from them. */
    fun tellRecords(member: UUID, found: List<app.anvilfit.server.records.NewRecords>) = tell("records") {
        if (found.isEmpty()) return@tell
        val toCoaches = RecordKinds.EXERCISE_SESSION !in settingsRepo.get(member).kindsHiddenFromCoaches()
        val coaches = if (toCoaches) coachIds(member).filter { RecordKinds.EXERCISE_SESSION !in settingsRepo.get(it).mutedMemberKinds } else emptyList()
        for (n in found) {
            val workout = n.sourceId.takeIf { n.workout }
            notifications.notify(listOf(member), NotificationType.RECORD, member, null, "personal_record", workout, n.achievedAt, "record:${n.sourceId}", n.efforts.size)
            notifications.notify(coaches, NotificationType.RECORD, member, member, "personal_record", workout, n.achievedAt, "record:${n.sourceId}", n.efforts.size)
        }
    }
    /** Works out efforts for a member's new workouts after a sync, away from the request. */
    fun refreshRecords(member: UUID) = launch(Dispatchers.IO) {
        runCatching { tellRecords(member, personalRecords.refresh(member)) }.onFailure { log.warn("personal records failed", it) }
    }

    /**
     * Whose data a read is for: the caller's own, or with `?member=<id>`, a member the caller
     * (a coach or admin) is assigned to. Anything else is refused, whatever the caller's role.
     */
    /** This server as browsers see it, for passkeys: the configured public address, or the request's Host. */
    fun ApplicationCall.relyingParty(): app.anvilfit.server.auth.RelyingParty {
        val name = instance.get().branding.name?.takeIf { it.isNotBlank() } ?: "AnvilFit"
        config.publicUrl?.let { u ->
            val uri = java.net.URI(u)
            return app.anvilfit.server.auth.RelyingParty(setOf("${uri.scheme}://${uri.rawAuthority}"), uri.host, name)
        }
        val host = request.headers[HttpHeaders.Host]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("no Host header")
        val hostname = if (host.startsWith("[")) host.substringBefore("]") + "]" else host.substringBefore(':')
        return app.anvilfit.server.auth.RelyingParty(setOf("http://$host", "https://$host"), hostname, name)
    }

    fun ApplicationCall.subjectId(): UUID {
        val p = principal<UserPrincipal>()!!
        val raw = request.queryParameters["member"]?.takeIf { it.isNotBlank() } ?: return p.userId
        val member = runCatching { UUID.fromString(raw) }.getOrNull() ?: throw IllegalArgumentException("bad member id")
        if (member == p.userId) return member
        if (!p.isStaff || !coaching.isAssigned(p.userId, member)) throw ForbiddenException("you are not this member's coach")
        return member
    }
    /**
     * The record queries and dashboard for whoever's data this request is about: everything for the
     * member themself; for a coach, without the kinds the member keeps from coaches.
     */
    fun ApplicationCall.recordsView(): Pair<RecordQueries, DashboardService> {
        val subject = subjectId()
        val me = principal<UserPrincipal>()!!.userId
        if (subject == me) return queries to dashboard
        val s = settingsRepo.get(subject)
        val hidden = s.kindsHiddenFromCoaches() + if (s.shareProgressPhotos) emptySet() else setOf(RecordKinds.PROGRESS_PHOTO)
        val q = queries.hiding(hidden, Payloads.coachTag(me.toString()))
        return q to DashboardService(q, settingsRepo)
    }
    fun threadFor(me: UUID, subject: UUID, uuid: UUID, view: RecordQueries): CommentThread? =
        comments.readableThreads(me, subject, listOf(uuid), view)[uuid]

    fun ApplicationCall.commentable(recordId: String?): CommentThread {
        val uuid = recordId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: throw MissingException("no such entry")
        return threadFor(principal<UserPrincipal>()!!.userId, subjectId(), uuid, recordsView().first)
            ?: throw MissingException("no such entry")
    }
    // Preserve the empty-list contract only on the comments endpoint. Hidden DMs grant
    // no read receipts, reaction access, edits, attachment access or reporting rights.
    fun ApplicationCall.commentEndpointThread(recordId: String?, reader: UUID, member: UUID): CommentThread? {
        val id = runCatching { UUID.fromString(recordId) }.getOrNull() ?: throw MissingException("no such entry")
        threadFor(reader, member, id, recordsView().first)?.let { return it }
        if (conversations.hiddenFor(reader, member, id)) return null
        throw MissingException("no such entry")
    }

    fun ApplicationCall.requireCommentThread(member: UUID, id: UUID, me: UUID) {
        val comment = comments.get(member, id, me) ?: throw MissingException("no such comment")
        commentable(comment.recordId)
    }
    val overview = app.anvilfit.server.coach.CoachOverview(queries, tasks, settingsRepo, ::dayData)
    val transfer = AccountTransfer(dataSource, sync, settingsRepo, media, comments, personalRecords, mealPlans, workouts, favourites)
    // Photos nobody's entries use any more (never saved, removed, or entry deleted) are cleared hourly.
    launch(Dispatchers.IO) {
        while (isActive) {
            runCatching { media.deleteUnusedPhotos() }.onFailure { log.warn("photo cleanup failed", it) }
            runCatching { notifications.prune() }.onFailure { log.warn("notification cleanup failed", it) }
            runCatching { accounts.pruneExpired() }.onFailure { log.warn("token cleanup failed", it) }
            delay(1.hours)
        }
    }

    // Slowing down password guessing and sign-up spam (per client address, and per account).
    val loginFailuresByAddress = RateLimiter(50, 15.minutes)
    val loginFailuresByAccount = RateLimiter(10, 15.minutes)   // one email from one address
    val loginFailuresByEmail = RateLimiter(100, 60.minutes)    // one email from anywhere
    val signupsByAddress = RateLimiter(20, 60.minutes)
    val tokenMissesByAddress = RateLimiter(30, 15.minutes)     // reset links and invites that don't work
    val forgotByAddress = RateLimiter(10, 60.minutes)          // "forgot password" emails asked for
    val forgotByEmail = RateLimiter(3, 60.minutes)
    // Per account: wrong two-step codes, and wrong passwords from a signed-in session (changing the
    // password, deleting the account, two-step settings), so a stolen session can't guess the password.
    val secondStepFailures = RateLimiter(10, 60.minutes)
    val passkeyRequestsByAddress = RateLimiter(60, 15.minutes)  // passkey sign-in challenges handed out
    val foodLookupsByUser = RateLimiter(60, 10.minutes)        // barcode lookups (each may ask Open Food Facts)
    fun guard(vararg waits: Long?) { waits.filterNotNull().maxOrNull()?.let { throw TooManyAttemptsException(it) } }
    // Posts, comments, messages and their edits: each can notify a whole group, so a flood (a stuck
    // client, or someone spamming) is cut off. One every 5 seconds for 10 minutes is far above real use.
    val writesByUser = RateLimiter(120, 10.minutes)
    val reportsByUser = RateLimiter(20, 60.minutes)            // each report reaches the admins
    /** Before anything others will read: the current community rules are accepted, and not too much at once. */
    fun beforeWriting(user: UUID) {
        requireRules(user)
        writesByUser.retryAfter(user.toString())?.let { throw TooManyAttemptsException(it, "too_many_posts") }
        writesByUser.hit(user.toString())
    }

    install(SecurityHeaders) {
        imgSources = { instance.get().map.takeIf { it.enabled }?.let { listOfNotNull(tileSource(it.tileUrl)) }.orEmpty() }
    }
    install(BodyLimit) { limitFor = ::bodyLimitFor }
    install(io.ktor.server.plugins.cachingheaders.CachingHeaders)
    // HEAD works wherever GET does (uptime checks, link previews).
    install(io.ktor.server.plugins.autohead.AutoHeadResponse)
    // Text only (pages, scripts, JSON): photos, voice notes and exports are compressed already.
    install(io.ktor.server.plugins.compression.Compression) {
        gzip {
            minimumSize(1024)
            matchContentType(ContentType.Text.Any, ContentType.Application.Json, ContentType.Application.JavaScript,
                ContentType.Image.SVG, ContentType("application", "wasm"), ContentType("application", "manifest+json"))
        }
    }
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    install(StatusPages) {
        exception<TaskException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error")) }
        exception<app.anvilfit.server.moderation.RulesNotAcceptedException> { call, e -> call.respond(HttpStatusCode.Forbidden, ErrorResponse(e.message!!, "rules_not_accepted")) }
        exception<app.anvilfit.server.groupchat.ChatException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error")) }
        exception<app.anvilfit.server.moderation.ModerationException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error")) }
        exception<CommentException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error")) }
        exception<app.anvilfit.server.bookings.BookingException> { call, e -> call.respond(if (e.full) HttpStatusCode.Conflict else HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error", if (e.full) "session_full" else null)) }
        exception<ExerciseIsHidden> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error", "exercise_hidden", mapOf("names" to e.names.joinToString(", ")))) }
        exception<app.anvilfit.server.exercises.ExerciseException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error")) }
        exception<app.anvilfit.server.food.FavouriteException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error")) }
        exception<app.anvilfit.server.food.MealPlanException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error")) }
        exception<AccountException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "error", e.code, e.params)) }
        exception<AccountDisabledException> { call, e -> call.respond(HttpStatusCode.Forbidden, ErrorResponse(e.message ?: "disabled", "account_disabled")) }
        // A body cut off for being too large surfaces wrapped in a read or parse error.
        fun tooLarge(e: Throwable) = generateSequence(e) { it.cause }.take(8).filterIsInstance<PayloadTooLargeException>().firstOrNull()
        suspend fun malformed(call: ApplicationCall, e: Throwable) = tooLarge(e)
            ?.let { call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse(it.message ?: "too large")) }
            ?: call.respond(HttpStatusCode.BadRequest, ErrorResponse("malformed request"))
        exception<BadRequestException> { call, e -> malformed(call, e) }
        exception<SerializationException> { call, e -> malformed(call, e) }
        exception<ImportException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "import failed")) }
        exception<RouteParseException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "could not read the file")) }
        exception<PushException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "bad subscription")) }
        exception<RouteImportConflict> { call, e -> call.respond(HttpStatusCode.Conflict, ErrorResponse(e.message ?: "already imported")) }
        exception<app.anvilfit.server.media.UnsupportedFile> { call, e ->
            call.respond(HttpStatusCode.UnsupportedMediaType, ErrorResponse(e.message!!, "file_type"))
        }
        exception<app.anvilfit.server.media.FileTooLarge> { call, e ->
            call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse(e.message!!, "file_too_large", mapOf("limit" to instance.get().fileLimitMb.toString())))
        }
        exception<MediaException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "bad image")) }
        exception<app.anvilfit.server.media.StorageFullException> { call, e ->
            call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse(e.message ?: "storage is full", "storage_full", mapOf("quota" to e.quotaMb.toString())))
        }
        exception<MissingException> { call, e -> call.respond(HttpStatusCode.NotFound, ErrorResponse(e.message ?: "not found", e.code)) }
        exception<ForbiddenException> { call, e -> call.respond(HttpStatusCode.Forbidden, ErrorResponse(e.message ?: "forbidden")) }
        exception<IllegalArgumentException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "invalid request")) }
        exception<app.anvilfit.server.food.FoodLookupUnavailable> { call, e -> call.application.log.info("food database unavailable: {}", e.message); call.respond(HttpStatusCode.ServiceUnavailable, ErrorResponse(e.message ?: "food database unavailable")) }
        exception<PayloadTooLargeException> { call, e -> call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse(e.message ?: "too large")) }
        exception<TooManyAttemptsException> { call, e ->
            call.response.header(HttpHeaders.RetryAfter, e.retryAfterSeconds.toString())
            call.respond(HttpStatusCode.TooManyRequests, ErrorResponse(e.message ?: "too many attempts", e.code, mapOf("minutes" to ((e.retryAfterSeconds + 59) / 60).toString())))
        }
        exception<Throwable> { call, e ->
            val big = tooLarge(e)
            // Text PostgreSQL can't hold (a zero character): the request's fault, whichever field it was in.
            val unstorable = generateSequence(e) { it.cause }.take(8).any { it is java.sql.SQLException && it.sqlState in setOf("22021", "22P05") }
            if (big != null) call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse(big.message ?: "too large"))
            else if (unstorable) call.respond(HttpStatusCode.BadRequest, ErrorResponse("the text contains a character that can't be saved"))
            else {
                call.application.log.error("unhandled error on ${call.request.local.uri}", e)
                call.respond(HttpStatusCode.InternalServerError, ErrorResponse("something went wrong on the server", "server_error"))
            }
        }
    }
    val authenticatedToken = io.ktor.util.AttributeKey<String>("authenticatedToken")
    fun ApplicationCall.bearer() = attributes[authenticatedToken]
    install(Authentication) {
        bearer("api") {
            authenticate { credential ->
                accounts.verify(credential.token)?.also { attributes.put(authenticatedToken, credential.token) }
            }
        }
    }

    routing {
        get("/health") { call.respond(mapOf("status" to "ok")) }

        // What a phone uses when the site is added to its home screen: the server's own name, colour and
        // logo (a square logo becomes the icon; otherwise AnvilFit's icons stay).
        get("/manifest.webmanifest") {
            val b = instance.get().branding
            val logo = b.logoId?.let { id -> runCatching { UUID.fromString(id) }.getOrNull()?.let(media::get)?.let { id to it } }
            val logoIcon = logo?.let { (id, img) -> imageSize(img.bytes)?.takeIf { (w, h) -> w == h && w >= 192 }?.let { (w, _) ->
                WebManifestIcon("/api/v1/branding/logo?v=$id", "${w}x$w", img.contentType, "any")
            } }
            val name = b.name?.takeIf { it.isNotBlank() } ?: "AnvilFit"
            val colour = b.accentColor ?: "#1f6fc9"
            val icons = listOfNotNull(logoIcon) + listOf(
                WebManifestIcon("/icons/icon-192.png", "192x192", "image/png", "any maskable"),
                WebManifestIcon("/icons/icon-512.png", "512x512", "image/png", "any maskable"),
            )
            call.response.header(HttpHeaders.CacheControl, "no-cache")
            call.respondText(
                manifestJson.encodeToString(WebManifest.serializer(), WebManifest(name, name, colour, colour, icons)),
                ContentType("application", "manifest+json"),
            )
        }

        // The web app: a single-page app with hash routing, so only index.html and its assets are needed.
        config.webDir?.let(::File)?.takeIf { it.isDirectory }?.let { dir ->
            staticFiles("/", dir) {
                default("index.html")
                // WebAssembly must be served as application/wasm to compile (the JVM doesn't know the type).
                // The same goes for the web app manifest.
                contentType { f ->
                    when (f.extension) {
                        "wasm" -> ContentType("application", "wasm")
                        "webmanifest" -> ContentType("application", "manifest+json")
                        else -> null
                    }
                }
                // Built assets have content hashes in their names, so they never change; everything else
                // (index.html, the service worker) is checked on each load, so an update shows at once.
                cacheControl { url ->
                    if (url.path.contains("/assets/")) listOf(CacheControl.MaxAge(31_536_000, visibility = CacheControl.Visibility.Public))
                    else listOf(CacheControl.NoCache(null))
                }
            }
        }

        // An API path that doesn't exist answers 404 in JSON, not the web app's page (which the static
        // files would serve for any unknown path).
        route("/api/{...}") {
            handle { call.respond(HttpStatusCode.NotFound, ErrorResponse("no such API path", "not_found")) }
        }

        route("/api/v1") {
            post("/auth/register") {
                val req = call.receive<RegisterRequest>()
                if (config.demo && app.anvilfit.server.tools.DemoSeed.isShared(req.email)) throw AccountException("that address is kept for the demo's shared accounts")
                val addr = call.clientAddress(config.trustProxy)
                signupsByAddress.consume(addr)
                val id = accounts.register(req.email, req.password, req.displayName, req.invite?.takeIf { it.isNotBlank() }?.let(invites::hook), req.acceptRules)
                knownZone(req.timeZone)?.let { tz -> settingsRepo.put(id, settingsRepo.get(id).copy(timeZone = tz)) }
                call.respond(HttpStatusCode.Created, RegisterResponse(id.toString()))
            }
            // What an invite link offers, for the sign-up page.
            get("/auth/invite") {
                val addr = call.clientAddress(config.trustProxy)
                val preview = tokenMissesByAddress.attempt(addr) { invites.preview(call.requireParam("token")) }
                    ?: throw MissingException("this invite has expired or been used up: ask for a new one", "invite_invalid")
                call.respond(preview)
            }
            // The nutrient list clients use for forms and totals (one source: core's NutrientCatalog).
            get("/meta/nutrients") { call.respond(NutrientCatalog.all) }
            // The community rules, for the sign-up page and anyone who wants to read them.
            get("/community-rules") { call.respond(instance.get().rules.view()) }
            // Lets the sign-in page show or hide "Create account".
            get("/auth/registration") {
                val noUsers = accounts.noUsersYet()
                call.respond(RegistrationStatus(open = noUsers || instance.get().registrationOpen, firstUser = noUsers, demo = if (config.demo) app.anvilfit.server.tools.DemoSeed.info else null, email = mailer.ready && !config.demo))
            }
            // The portal's look, for the sign-in page (no account needed).
            get("/branding") { call.respond(instance.get().branding.toPublic()) }
            get("/branding/logo") {
                val img = instance.get().branding.logoId?.let { runCatching { UUID.fromString(it) }.getOrNull() }?.let(media::get)
                if (img == null) { call.respond(HttpStatusCode.NotFound, ErrorResponse("no logo")); return@get }
                // The URL carries the logo id (?v=), so a new logo gets a new URL and this one can be cached.
                call.response.header(HttpHeaders.CacheControl, "public, max-age=86400")
                call.response.header("X-Content-Type-Options", "nosniff")
                call.respondBytes(img.bytes, ContentType.parse(img.contentType))
            }
            post("/auth/login") {
                val req = call.receive<LoginRequest>()
                val addr = call.clientAddress(config.trustProxy)
                val email = req.email.trim().lowercase()
                fun checkLogin() = accounts.login(req.email, req.password, req.deviceLabel) { id ->
                    if (!twoFactor.isEnabled(id)) true
                    else req.code?.takeIf { it.isNotBlank() }?.let { code ->
                        secondStepFailures.check(id.toString()) { twoFactor.check(id, code) }
                    }
                }
                val token = try {
                    loginFailuresByAddress.attempt(addr) {
                        loginFailuresByAccount.attempt("$email|$addr") {
                            loginFailuresByEmail.attempt(email) { checkLogin() }
                        }
                    }
                } catch (e: app.anvilfit.server.auth.TwoFactorRequiredException) {
                    // The password was right: not a failed attempt, the next step.
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse(e.message!!, "two_factor_required"))
                    return@post
                }
                if (token == null) {
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse("invalid email or password", "invalid_credentials"))
                } else {
                    loginFailuresByAccount.clear("$email|$addr")
                    call.respond(token)
                }
            }

            // Signing in with a passkey: a challenge, then the browser's signed answer. A passkey needs
            // user verification on the device, so it stands in for both the password and a code.
            post("/auth/passkey/options") {
                val addr = call.clientAddress(config.trustProxy)
                passkeyRequestsByAddress.consume(addr)
                call.respond(passkeys.authenticationOptions(call.relyingParty()))
            }
            post("/auth/passkey") {
                val req = call.receive<PasskeySignIn>()
                val addr = call.clientAddress(config.trustProxy)
                val userId = loginFailuresByAddress.attempt(addr, { it is app.anvilfit.server.auth.PasskeyException }) {
                    passkeys.authenticate(req.challengeId, req.credential.toString(), call.relyingParty())
                }
                call.respond(accounts.signInVerified(userId, req.deviceLabel))
            }

            // Public: the link an admin passed on is the credential.
            // "Forgot password": a reset link by email, if the address is a confirmed one. Always the same answer.
            post("/auth/forgot") {
                val req = call.receive<app.anvilfit.server.email.ForgotRequest>()
                val addr = call.clientAddress(config.trustProxy)
                val key = req.email.trim().lowercase().take(254)
                forgotByAddress.consume(addr)
                forgotByEmail.consume(key)
                // Sent after answering: waiting for the mail server only when the account exists would
                // tell anyone timing the answer which addresses have accounts.
                val host = call.application
                host.launch(Dispatchers.IO) {
                    runCatching { mailer.forgot(req.email) { id -> accounts.issueReset(id, id, app.anvilfit.server.email.Mailer.RESET_LIFETIME).token } }
                        .onFailure { host.log.warn("password reset email failed", it) }
                }
                call.respond(HttpStatusCode.NoContent)
            }
            // The link from a confirmation email (no sign-in needed: the token is the proof).
            post("/auth/verify-email") {
                val req = call.receive<app.anvilfit.server.email.TokenRequest>()
                val addr = call.clientAddress(config.trustProxy)
                if (!tokenMissesByAddress.check(addr) { mailer.confirm(req.token) }) {
                    throw IllegalArgumentException("this link doesn't work any more: send a new one from your account page")
                }
                call.respond(HttpStatusCode.NoContent)
            }
            post("/auth/reset") {
                val req = call.receive<ResetRequest>()
                val addr = call.clientAddress(config.trustProxy)
                val email = tokenMissesByAddress.attempt(addr, { it is app.anvilfit.server.auth.InvalidResetLinkException }) {
                    accounts.resetPassword(req.token, req.password)
                }.trim().lowercase()
                // Proof of mailbox or admin-assisted recovery. Keep address-wide and MFA limits.
                loginFailuresByEmail.clear(email)
                loginFailuresByAccount.clear("$email|$addr")
                call.respond(HttpStatusCode.NoContent)
            }

            // A person's private calendar feed (the secret in the address is the only key: calendar apps can't sign in).
            get("/calendar/{file}") {
                val file = call.parameters["file"].orEmpty()
                val addr = call.clientAddress(config.trustProxy)
                guard(tokenMissesByAddress.retryAfter(addr))
                val user = if (file.endsWith(".ics") && instance.get().bookings) bookings.feedOwner(file.removeSuffix(".ics")) else null
                if (user == null) { tokenMissesByAddress.hit(addr); call.respond(HttpStatusCode.NotFound, ErrorResponse("no such calendar")); return@get }
                val name = instance.get().branding.name?.takeIf { it.isNotBlank() } ?: "AnvilFit"
                call.response.header(HttpHeaders.CacheControl, "private, max-age=300")
                call.respondText(icsOf(user, bookings.calendarFor(user), "$name bookings"), ContentType.parse("text/calendar; charset=utf-8"))
            }

            authenticate("api") {
                post("/auth/logout") {
                    accounts.revoke(call.bearer())
                    call.respond(HttpStatusCode.NoContent)
                }
                route("/admin") {
                    get("/settings") {
                        call.requireAdmin()
                        call.respond(instance.get())
                    }
                    get("/email") { call.requireAdmin(); call.respond(mailer.adminView()) }
                    put("/email") {
                        val p = call.requireAdmin()
                        call.respond(mailer.update(p.userId, call.receive<app.anvilfit.server.email.EmailAdminUpdate>()))
                    }
                    // Sends a test email to the admin, now, so any error shows.
                    post("/email/test") {
                        val p = call.requireAdmin()
                        try { withContext(Dispatchers.IO) { mailer.test(p.email) } }
                        catch (e: app.anvilfit.server.email.SmtpException) { throw IllegalArgumentException("sending failed: ${e.message}") }
                        catch (e: java.io.IOException) { throw IllegalArgumentException("couldn't reach the mail server: ${e.message}") }
                        catch (e: IllegalStateException) { throw IllegalArgumentException(e.message) }
                        call.respond(HttpStatusCode.NoContent)
                    }
                    put("/settings") {
                        val p = call.requireAdmin()
                        // Only the admin-only settings; branding has its own endpoints (coaches can change it too).
                        val s = call.receive<InstanceSettings>()
                        s.map.validationError()?.let { throw IllegalArgumentException(it) }
                        require(s.fileLimitMb in 1..25) { "file limit must be 1–25 MB" }
                        require(listOfNotNull(s.photoQuotaMb, s.coachQuotaMb, s.adminQuotaMb).all { it in 0..10_000_000 }) { "storage must be 0 (no limit) to 10,000,000 MB" }
                        call.respond(instance.update(p.userId) {
                            it.copy(registrationOpen = s.registrationOpen, map = s.map, photoQuotaMb = s.photoQuotaMb, coachQuotaMb = s.coachQuotaMb,
                                adminQuotaMb = s.adminQuotaMb, fileLimitMb = s.fileLimitMb, foodLookup = s.foodLookup, bookings = s.bookings)
                        })
                    }
                    // Replace the community rules (null text: the default). askAgain makes everyone agree again
                    // before they next write; leave it off for small fixes.
                    put("/rules") {
                        val p = call.requireAdmin()
                        val u = call.receive<app.anvilfit.server.moderation.RulesUpdate>()
                        val text = u.text?.trim()?.takeIf { it.isNotEmpty() }
                        require((text?.length ?: 0) <= app.anvilfit.server.moderation.MAX_RULES_LENGTH) { "the rules are too long (10,000 characters max)" }
                        val saved = instance.update(p.userId) {
                            it.copy(rules = app.anvilfit.server.moderation.RulesSettings(text, if (u.askAgain) java.time.Instant.now().toString() else it.rules.changedAt))
                        }
                        // The admin who changed them has agreed to them.
                        accounts.acceptRules(p.userId)
                        call.respond(saved.rules.view())
                    }
                    get("/users") {
                        call.requireAdmin()
                        call.respond(call.pictures().users(accounts.listUsers()))
                    }
                    // The accounts table: search by name or email, filter by role and status, a page at a time.
                    get("/users/search") {
                        call.requireAdmin()
                        val q = call.request.queryParameters
                        val role = q["role"]?.takeIf { it.isNotBlank() }?.let { runCatching { Role.fromDb(it) }.getOrNull() ?: throw IllegalArgumentException("unknown role") }
                        val disabled = when (q["status"]) { "disabled" -> true; "active" -> false; null, "", "all" -> null; else -> throw IllegalArgumentException("unknown status") }
                        val page = accounts.searchUsers(q["q"], role, disabled, q["limit"]?.toIntOrNull() ?: 25, q["offset"]?.toIntOrNull() ?: 0)
                        call.respond(page.copy(users = call.pictures().users(page.users)))
                    }
                    // Photo storage per account (bytes), by user id.
                    get("/storage") {
                        call.requireAdmin()
                        call.respond(media.usageByOwner())
                    }
                    get("/assignments") {
                        call.requireAdmin()
                        call.respond(coaching.all())
                    }
                    put("/assignments") {
                        val p = call.requireAdmin()
                        val a = call.receive<AssignmentRequest>()
                        coaching.assign(a.coachUuid(), a.memberUuid(), p.userId, a.notify)
                        call.respond(coaching.all())
                    }
                    // Many members and/or whole groups at once.
                    post("/assignments/bulk") {
                        val p = call.requireAdmin()
                        val b = call.receive<BulkAssignment>()
                        val n = coaching.assignMany(b.coach(), b.members(), b.groups(), p.userId, b.notify)
                        call.respond(BulkResult(n, coaching.all()))
                    }
                    // Turns a coach's notifications about many members on or off (access stays the same).
                    post("/assignments/notify") {
                        call.requireAdmin()
                        val b = call.receive<BulkAssignment>()
                        call.respond(BulkResult(coaching.setNotify(b.coach(), b.members(), b.notify), coaching.all()))
                    }
                    post("/assignments/remove") {
                        call.requireAdmin()
                        val b = call.receive<BulkAssignment>()
                        call.respond(BulkResult(coaching.unassignMany(b.coach(), b.members()), coaching.all()))
                    }
                    get("/groups") {
                        call.requireAdmin()
                        call.respond(coaching.allGroups())
                    }
                    delete("/assignments") {
                        call.requireAdmin()
                        val a = AssignmentRequest(call.requireParam("coachId"), call.requireParam("memberId"))
                        coaching.unassign(a.coachUuid(), a.memberUuid())
                        call.respond(coaching.all())
                    }
                    delete("/users/{id}") {
                        val p = call.requireAdmin()
                        val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                            ?: throw IllegalArgumentException("bad user id")
                        demoLocked(id)
                        if (id == p.userId) throw AccountException("delete your own account from the Account page")
                        accounts.delete(id)
                        call.respond(call.pictures().users(accounts.listUsers()))
                    }
                    // Reports from members and coaches: open ones, or (?status=closed) the latest handled.
                    get("/reports") {
                        call.requireAdmin()
                        call.respond(moderation.list(open = call.request.queryParameters["status"] != "closed"))
                    }
                    post("/reports/{id}") {
                        val p = call.requireAdmin()
                        val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: throw MissingException("no such report")
                        val r = moderation.get(id) ?: throw MissingException("no such report")
                        val action = call.receive<app.anvilfit.server.moderation.ReportAction>().action
                        val status = when (action) {
                            "dismiss" -> "dismissed"
                            "remove" -> "removed"
                            "disable" -> "disabled"
                            else -> throw IllegalArgumentException("unknown action")
                        }
                        dataSource.transaction { c ->
                            if (!moderation.close(c, id, p.userId, status)) throw MissingException("no such open report")
                            if (action == "disable") {
                                val author = r.author?.id?.let(UUID::fromString) ?: throw AccountException("the author's account no longer exists")
                                if (author == p.userId) throw AccountException("you can't disable your own account")
                                accounts.setDisabled(c, author, true)
                            }
                            if (action != "dismiss") moderation.removeContent(c, r.kind, UUID.fromString(r.targetId))
                        }
                        call.respond(moderation.list(open = true))
                    }
                    delete("/users/{id}/picture") {
                        call.requireAdmin()
                        val owner = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull()
                            ?: throw MissingException("no such picture")
                        media.removeProfile(owner)
                        call.respond(HttpStatusCode.NoContent)
                    }
                    put("/users/{id}/disabled") {
                        val p = call.requireAdmin()
                        val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                            ?: throw IllegalArgumentException("bad user id")
                        demoLocked(id)
                        if (id == p.userId) throw AccountException("you can't disable your own account")
                        accounts.setDisabled(id, call.receive<DisableRequest>().disabled)
                        call.respond(call.pictures().users(accounts.listUsers()))
                    }
                    // For someone who lost their phone and their recovery codes (check it's really them first).
                    delete("/users/{id}/two-factor") {
                        call.requireAdmin()
                        val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                            ?: throw IllegalArgumentException("bad user id")
                        demoLocked(id)
                        twoFactor.disable(id)
                        call.respond(HttpStatusCode.NoContent)
                    }
                    post("/users/{id}/reset") {
                        val p = call.requireAdmin()
                        val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                            ?: throw IllegalArgumentException("bad user id")
                        demoLocked(id)
                        call.respond(accounts.issueReset(id, p.userId))
                    }
                    put("/users/{id}/role") {
                        call.requireAdmin()
                        val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                            ?: throw IllegalArgumentException("bad user id")
                        demoLocked(id)
                        accounts.setRole(id, call.receive<RoleRequest>().role)
                        call.respond(call.pictures().users(accounts.listUsers()))
                    }
                }
                route("/branding") {
                    put {
                        val p = call.requireStaff()
                        val b = call.receive<BrandingUpdate>()
                        val clean = { s: String? -> s?.trim()?.takeIf { it.isNotEmpty() } }
                        val next = instance.get().branding.copy(name = clean(b.name), welcome = clean(b.welcome), accentColor = clean(b.accentColor))
                        next.validationError()?.let { throw IllegalArgumentException(it) }
                        call.respond(instance.update(p.userId) { it.copy(branding = next) }.branding.toPublic())
                    }
                    put("/logo") {
                        val p = call.requireStaff()
                        val stored = withContext(Dispatchers.IO) {
                            call.receiveChannel().toInputStream().use { media.putImage(null, it, ImageKind.LOGO) }
                        }
                        var old: String? = null
                        val s = instance.update(p.userId) { old = it.branding.logoId; it.copy(branding = it.branding.copy(logoId = stored.id.toString())) }
                        old?.let { runCatching { media.delete(UUID.fromString(it)) } }
                        call.respond(s.branding.toPublic())
                    }
                    delete("/logo") {
                        val p = call.requireStaff()
                        var old: String? = null
                        val s = instance.update(p.userId) { old = it.branding.logoId; it.copy(branding = it.branding.copy(logoId = null)) }
                        old?.let { runCatching { media.delete(UUID.fromString(it)) } }
                        call.respond(s.branding.toPublic())
                    }
                }
                // Photos for any record (food, workouts, progress). Only the owner can read them.
                get("/me/storage") {
                    val uid = call.principal<UserPrincipal>()!!.userId
                    val quota = quotaMbOf(uid)
                    call.respond(StorageUsage(media.usage(uid), if (quota > 0) quota * 1_048_576L else null))
                }
                put("/me/picture") {
                    val owner = call.principal<UserPrincipal>()!!.userId
                    // Others see it next to everything this account writes, so the same rules apply.
                    beforeWriting(owner)
                    val stored = withContext(Dispatchers.IO) {
                        call.receiveChannel().toInputStream().use { media.putImage(owner, it, ImageKind.PROFILE) }
                    }
                    call.respond(stored)
                }
                delete("/me/picture") {
                    media.removeProfile(call.principal<UserPrincipal>()!!.userId)
                    call.respond(HttpStatusCode.NoContent)
                }
                get("/profile-pictures/{id}") {
                    val p = call.principal<UserPrincipal>()!!
                    val owner = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull()
                    val picture = owner?.let { media.profile(it, p.userId, p.isAdmin) }
                    val current = picture != null && call.request.queryParameters["v"] == picture.id.toString()
                    call.response.header(HttpHeaders.CacheControl, if (current) "private, max-age=31536000, immutable" else "private, no-store")
                    if (picture == null) throw MissingException("no such picture")
                    call.response.header(HttpHeaders.Vary, HttpHeaders.Authorization)
                    call.response.header("X-Content-Type-Options", "nosniff")
                    call.respondBytes(picture.bytes, ContentType.Image.JPEG)
                }
                post("/media") {
                    val p = call.principal<UserPrincipal>()!!
                    // The account the photo is stored in (a coach's photo for a member goes in the member's).
                    val quota = quotaMbOf(call.subjectId())
                    if (quota > 0 && media.usage(call.subjectId()) >= quota * 1_048_576L) {
                        call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("photo storage is full ($quota MB). Delete some photos, or ask your server's admin for more space.", "storage_full", mapOf("quota" to quota.toString())))
                        return@post
                    }
                    val stored = withContext(Dispatchers.IO) {
                        // With ?member=, a coach's photo for an assigned member: the member owns it.
                        // The quota is checked again as the photo is stored, so uploads at once can't all slip past it.
                        call.receiveChannel().toInputStream().use { media.putImage(call.subjectId(), it, ImageKind.PHOTO, quotaBytes = quota * 1_048_576L) }
                    }
                    call.respond(HttpStatusCode.Created, stored)
                }
                // A voice note for a message, stored like a photo (in the viewed member's account for a coach).
                post("/media/voice") {
                    val quota = quotaMbOf(call.subjectId())
                    if (quota > 0 && media.usage(call.subjectId()) >= quota * 1_048_576L) {
                        call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("storage is full ($quota MB). Delete some photos or voice notes, or ask your server's admin for more space.", "storage_full", mapOf("quota" to quota.toString())))
                        return@post
                    }
                    val stored = withContext(Dispatchers.IO) {
                        call.receiveChannel().toInputStream().use { media.putVoice(call.subjectId(), it, quotaBytes = quota * 1_048_576L) }
                    }
                    call.respond(HttpStatusCode.Created, stored)
                }
                post("/media/files") {
                    val owner = call.principal<UserPrincipal>()!!.userId
                    val settings = instance.get()
                    val quota = quotaMbOf(owner) * 1_048_576L
                    if (quota > 0 && media.usage(owner) >= quota) throw app.anvilfit.server.media.StorageFullException("storage is full", quota / 1_048_576)
                    val name = call.requireParam("name")
                    val stored = withContext(Dispatchers.IO) {
                        call.receiveChannel().toInputStream().use { media.putFile(owner, name, it, settings.fileLimitMb, quota) }
                    }
                    call.respond(HttpStatusCode.Created, stored)
                }
                get("/account/files") {
                    call.respond(media.files(call.principal<UserPrincipal>()!!.userId, importedOnly = true))
                }
                delete("/account/files/{id}") {
                    if (!media.deleteImported(call.principal<UserPrincipal>()!!.userId, UUID.fromString(call.parameters["id"])))
                        throw MissingException("no such unused imported file")
                    call.respond(HttpStatusCode.NoContent)
                }
                get("/media/files/{id}") {
                    val principal = call.principal<UserPrincipal>()!!
                    val reader = principal.userId
                    val subject = call.subjectId()
                    val id = UUID.fromString(call.parameters["id"])
                    val blocked by lazy { moderation.blockedEitherWay(reader) }
                    val view by lazy { call.recordsView().first }
                    val (name, file) = media.file(id, reader) ?: run {
                        val visible = media.fileThreads(subject, id).any { (thread, author) ->
                            (author == null || author !in blocked) && threadFor(reader, subject, thread, view) != null
                        } || media.sharedWith(reader, id, file = true) ||
                            (principal.isStaff && tasks.managedFiles(reader, file = id).isNotEmpty())
                        if (visible) media.file(id, sharedReader = reader) else null
                    } ?: throw MissingException("no such file")
                    val encoded = java.net.URLEncoder.encode(name, Charsets.UTF_8).replace("+", "%20").replace("*", "%2A")
                    call.response.header(HttpHeaders.ContentDisposition, "attachment; filename*=UTF-8''$encoded")
                    call.response.header(HttpHeaders.CacheControl, "private, no-store")
                    call.response.header("X-Content-Type-Options", "nosniff")
                    call.response.header("Content-Security-Policy", "default-src 'none'; sandbox")
                    call.respondBytes(file.bytes, ContentType.parse(file.contentType))
                }
                get("/media/{id}") {
                    val p = call.principal<UserPrincipal>()!!
                    val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val subject = call.subjectId()
                    val visible = id != null && (subject == p.userId ||
                        settingsRepo.get(subject).let { s ->
                            val tag = Payloads.coachTag(p.userId.toString())
                            val view = queries.hiding(s.kindsHiddenFromCoaches(), tag)
                            val blocked by lazy { moderation.blockedEitherWay(p.userId) }
                            media.coachMayView(subject, id, tag, s.shareProgressPhotos, view.hidden) { thread, author ->
                                (author == null || author !in blocked) && threadFor(p.userId, subject, thread, view) != null
                            }
                        })
                    val thumb = call.request.queryParameters["size"] == "thumb"
                    val subjectImage = if (id != null && visible) media.getOwned(id, subject, thumb = thumb) else null
                    val img = if (id == null) null else subjectImage
                            // A coach's own picture on a task, while viewing a member.
                            ?: (if (subject != p.userId) media.getOwned(id, p.userId, thumb = thumb) else null)
                            // A task, announcement or group chat attachment that reached the reader.
                            ?: (if (media.sharedWith(p.userId, id)) media.getAny(id, thumb) else null)
                    if (img == null) { call.respond(HttpStatusCode.NotFound, ErrorResponse("no such photo")); return@get }
                    // Chat and task attachments can lose their audience even without a member query.
                    val cacheControl = if (subject == p.userId && subjectImage != null)
                        "private, max-age=31536000, immutable" else "private, no-store"
                    call.response.header(HttpHeaders.CacheControl, cacheControl)
                    call.response.header("X-Content-Type-Options", "nosniff")
                    call.respondBytes(img.bytes, ContentType.parse(img.contentType))
                }
                // ---- scheduling: coaches publish sessions, their members book them (an admin can turn it off) ----
                fun bookingsOn() { if (!instance.get().bookings) throw MissingException("scheduling is turned off on this server") }
                fun ApplicationCall.sessionId() = runCatching { UUID.fromString(parameters["id"]) }.getOrNull() ?: throw MissingException("no such session")
                fun ApplicationCall.range(): Pair<kotlin.time.Instant, kotlin.time.Instant> {
                    val now = Clock.System.now()
                    val from = request.queryParameters["from"]?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() ?: throw IllegalArgumentException("bad from") } ?: now
                    val to = request.queryParameters["to"]?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() ?: throw IllegalArgumentException("bad to") } ?: (now + 60.days)
                    require(to > from && to - from <= 400.days) { "choose up to 400 days" }
                    return from to to
                }
                fun tellBooking(to: UUID, member: UUID, actor: UUID, kind: String, s: app.anvilfit.server.bookings.SessionView) = tell("booking") {
                    notifications.notify(listOf(to), NotificationType.BOOKING, member, actor, kind, UUID.fromString(s.id), s.startsAt, "booking:${s.id}:$kind:$to")
                }
                route("/bookings") {
                    // Sessions I may book or have booked (default: the next 60 days).
                    get("/sessions") {
                        bookingsOn()
                        val (from, to) = call.range()
                        call.respond(bookings.forMember(call.principal<UserPrincipal>()!!.userId, from, to))
                    }
                    post("/sessions/{id}/book") {
                        bookingsOn()
                        val p = call.principal<UserPrincipal>()!!
                        val (s, created) = bookings.reserve(p.userId, call.sessionId())
                        if (created) tellBooking(UUID.fromString(s.coach.id), p.userId, p.userId, "booked", s)
                        call.respond(s)
                    }
                    delete("/sessions/{id}/book") {
                        bookingsOn()
                        val p = call.principal<UserPrincipal>()!!
                        val s = bookings.unbook(p.userId, call.sessionId()) ?: throw MissingException("no such booking of yours")
                        tellBooking(UUID.fromString(s.coach.id), p.userId, p.userId, "unbooked", s)
                        call.respond(s)
                    }
                    // One session as a calendar file, for someone who booked it or runs it.
                    get("/sessions/{id}/ics") {
                        bookingsOn()
                        val p = call.principal<UserPrincipal>()!!
                        val s = bookings.one(p.userId, call.sessionId())?.takeIf { it.mine || it.coach.id == p.userId.toString() } ?: throw MissingException("no such booking of yours")
                        call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"session.ics\"")
                        call.respondText(icsOf(p.userId, listOf(s), s.title), ContentType.parse("text/calendar; charset=utf-8"))
                    }
                    // The private calendar feed: whether there is one, a new address (the old one stops working), or none.
                    get("/feed") { bookingsOn(); call.respond(mapOf("active" to bookings.hasFeed(call.principal<UserPrincipal>()!!.userId))) }
                    post("/feed") { bookingsOn(); call.respond(bookings.newFeed(call.principal<UserPrincipal>()!!.userId)) }
                    delete("/feed") { bookings.deleteFeed(call.principal<UserPrincipal>()!!.userId); call.respond(HttpStatusCode.NoContent) }
                }
                route("/coach/sessions") {
                    get {
                        val p = call.requireStaff(); bookingsOn()
                        val (from, to) = call.range()
                        call.respond(bookings.forCoach(p.userId, from, to))
                    }
                    post {
                        val p = call.requireStaff(); bookingsOn()
                        val made = bookings.create(p.userId, call.receive<app.anvilfit.server.bookings.SessionInput>()) { tasks.groupOf(p.userId, it) != null }
                        call.respond(HttpStatusCode.Created, made)
                    }
                    put("/{id}") {
                        val p = call.requireStaff(); bookingsOn()
                        val (s, booked, moved) = bookings.update(p.userId, call.sessionId(), call.receive<app.anvilfit.server.bookings.SessionEdit>()) ?: throw MissingException("no such session of yours")
                        if (moved) booked.forEach { tellBooking(it, it, p.userId, "session_moved", s) }
                        call.respond(s)
                    }
                    // Cancels the session: it stays (marked cancelled) so it leaves people's calendars.
                    delete("/{id}") {
                        val p = call.requireStaff(); bookingsOn()
                        val id = call.sessionId()
                        val booked = bookings.cancel(p.userId, id) ?: throw MissingException("no such session of yours")
                        bookings.one(p.userId, id)?.let { s -> booked.forEach { tellBooking(it, it, p.userId, "session_cancelled", s) } }
                        call.respond(HttpStatusCode.NoContent)
                    }
                    delete("/{id}/bookings/{member}") {
                        val p = call.requireStaff(); bookingsOn()
                        val id = call.sessionId()
                        val member = runCatching { UUID.fromString(call.parameters["member"]) }.getOrNull() ?: throw MissingException("no such booking")
                        if (!bookings.removeBooking(p.userId, id, member)) throw MissingException("no such booking")
                        bookings.one(p.userId, id)?.let { tellBooking(member, member, p.userId, "booking_removed", it) }
                        call.respond(HttpStatusCode.NoContent)
                    }
                }

                // The exercise library: everyone searches what's published; coaches add, copy, adapt
                // and choose what members see.
                route("/exercises") {
                    fun ApplicationCall.exerciseId() = runCatching { UUID.fromString(parameters["id"]) }.getOrNull() ?: throw MissingException("no such exercise")
                    get {
                        val p = call.principal<UserPrincipal>()!!
                        val qp = call.request.queryParameters
                        fun opt(name: String) = qp[name]?.trim()?.takeIf { it.isNotEmpty() }
                        val hidden = opt("hidden")
                        if (hidden != null && !p.isStaff) throw ForbiddenException("admins and coaches only")
                        call.respond(
                            exercises.search(
                                app.anvilfit.server.exercises.ExerciseQuery(
                                    text = opt("q")?.take(100),
                                    muscle = opt("muscle"),
                                    equipment = opt("equipment"),
                                    category = opt("category"),
                                    level = opt("level"),
                                    // What the reader can do with the equipment in their settings.
                                    doableWith = if (opt("doable") == "true") settingsRepo.get(p.userId).equipment.map { it.kind }.toSet() else null,
                                    customOnly = opt("custom") == "true",
                                    includeHidden = p.isStaff && hidden != "false",
                                    hiddenOnly = hidden == "only",
                                    limit = opt("limit")?.toIntOrNull() ?: 50,
                                    offset = opt("offset")?.toIntOrNull() ?: 0,
                                ),
                            ),
                        )
                    }
                    post {
                        val p = call.requireStaff()
                        call.respond(HttpStatusCode.Created, exercises.create(p.userId, call.receive<app.anvilfit.core.exercises.Exercise>()))
                    }
                    get("/{id}") {
                        val p = call.principal<UserPrincipal>()!!
                        val ex = exercises.get(call.exerciseId(), includeHidden = p.isStaff) ?: throw MissingException("no such exercise")
                        // Members see who wrote it by display name only, never the writer's email address.
                        call.respond(if (p.isStaff) ex else ex.copy(createdBy = ex.createdBy?.displayName?.trim()?.takeIf { it.isNotEmpty() && '@' !in it }?.let { ex.createdBy.copy(email = "", displayName = it) }))
                    }
                    put("/{id}") {
                        call.requireStaff()
                        val ex = call.receive<app.anvilfit.core.exercises.Exercise>()
                        call.respond(exercises.update(call.exerciseId(), ex) ?: throw MissingException("no such exercise of your own (copy a bundled one to change it)"))
                    }
                    delete("/{id}") {
                        call.requireStaff()
                        if (!exercises.delete(call.exerciseId())) throw MissingException("no such exercise of your own")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    post("/{id}/copy") {
                        val p = call.requireStaff()
                        call.respond(HttpStatusCode.Created, exercises.copy(p.userId, call.exerciseId()) ?: throw MissingException("no such exercise"))
                    }
                    put("/{id}/published") {
                        call.requireStaff()
                        val req = call.receive<app.anvilfit.server.exercises.PublishRequest>()
                        call.respond(exercises.setPublished(call.exerciseId(), req.published) ?: throw MissingException("no such exercise"))
                    }
                }

                // Workouts and programs in your own account; put them on Today as tasks, for yourself
                // or (coaches) for members and groups.
                fun ApplicationCall.rowId(what: String) = runCatching { UUID.fromString(parameters["id"]) }.getOrNull() ?: throw MissingException("no such $what")
                /** Exercises in [w] that the people it's for can't see (hidden, deleted or unknown). */
                fun unseen(vararg ws: app.anvilfit.core.exercises.Workout): List<String> {
                    val items = ws.flatMap { it.items }.filter { it.exerciseId != null }
                    val ok = exercises.visible(items.mapNotNull { runCatching { UUID.fromString(it.exerciseId) }.getOrNull() })
                    return items.filter { runCatching { UUID.fromString(it.exerciseId) }.getOrNull() !in ok }.map { it.name }.distinct()
                }
                /** Makes the tasks; tells the members (once each). Nobody named: the caller's own tasks. */
                suspend fun ApplicationCall.makeTasks(p: UserPrincipal, list: List<app.anvilfit.server.tasks.NewTask>, forOthers: Boolean): Int {
                    if (!forOthers) {
                        if (tasks.ownTasks(p.userId).size + list.size > 100) throw TaskException("100 tasks of your own at most")
                        list.forEach { tasks.createOwn(p.userId, it) }
                        return list.size
                    }
                    val told = mutableSetOf<UUID>()
                    for (t in list) {
                        val (task, recipients) = tasks.create(p.userId, t) { coaching.isAssigned(p.userId, it) }
                        val fresh = recipients.filter { told.add(it) }
                        if (fresh.isNotEmpty()) tell("task") {
                            for (m in fresh) notifications.notify(listOf(m), NotificationType.TASK, m, p.userId, "task", UUID.fromString(task.id),
                                noonUtc(LocalDate.parse(task.date)), "task:${p.userId}:${Clock.System.now().toString().take(10)}")
                        }
                    }
                    return list.size
                }
                /** Whom a coach gives a copy to: a member they coach or another coach. */
                suspend fun ApplicationCall.giveTarget(p: UserPrincipal): UUID {
                    val to = runCatching { UUID.fromString(receive<app.anvilfit.server.food.GivePlanRequest>().userId) }.getOrNull() ?: throw MissingException("no such person")
                    if (to == p.userId) throw IllegalArgumentException("it's already yours")
                    val allowed = coaching.isAssigned(p.userId, to) || accounts.isStaff(to)
                    if (!allowed) throw MissingException("no such member of yours or coach")
                    return to
                }
                route("/workouts") {
                    get { call.respond(workouts.workouts(call.principal<UserPrincipal>()!!.userId)) }
                    post {
                        val p = call.principal<UserPrincipal>()!!
                        call.respond(HttpStatusCode.Created, workouts.createWorkout(p.userId, call.receive<app.anvilfit.core.exercises.Workout>()))
                    }
                    get("/{id}") {
                        val p = call.principal<UserPrincipal>()!!
                        call.respond(workouts.workout(p.userId, call.rowId("workout")) ?: throw MissingException("no such workout"))
                    }
                    put("/{id}") {
                        val p = call.principal<UserPrincipal>()!!
                        val w = call.receive<app.anvilfit.core.exercises.Workout>()
                        call.respond(workouts.updateWorkout(p.userId, call.rowId("workout"), w) ?: throw MissingException("no such workout"))
                    }
                    delete("/{id}") {
                        val p = call.principal<UserPrincipal>()!!
                        if (!workouts.deleteWorkout(p.userId, call.rowId("workout"))) throw MissingException("no such workout")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    post("/{id}/assign") {
                        val p = call.principal<UserPrincipal>()!!
                        val w = workouts.workout(p.userId, call.rowId("workout"))?.workout ?: throw MissingException("no such workout")
                        val req = call.receive<app.anvilfit.server.exercises.AssignWorkout>()
                        val forOthers = req.memberIds.isNotEmpty() || req.groupIds.isNotEmpty()
                        if (forOthers && !p.isStaff) throw ForbiddenException("admins and coaches only")
                        unseen(w).takeIf { it.isNotEmpty() }?.let { throw ExerciseIsHidden(it) }
                        val t = app.anvilfit.server.exercises.WorkoutTasks.task(w, req.date, req.repeat, req.weekdays, req.until, req.memberIds, req.groupIds)
                        call.respond(HttpStatusCode.Created, app.anvilfit.server.exercises.Assigned(call.makeTasks(p, listOf(t), forOthers)))
                    }
                    // A coach gives a copy to a member they coach, or to another coach.
                    post("/{id}/give") {
                        val p = call.requireStaff()
                        val to = call.giveTarget(p)
                        val copy = workouts.giveWorkout(p.userId, call.rowId("workout"), to) ?: throw MissingException("no such workout of yours")
                        tell("workout") {
                            notifications.notify(listOf(to), NotificationType.COACH_ENTRY, to, p.userId, "workout_plan", UUID.fromString(copy.id), null, "workout_plan:$to")
                        }
                        call.respond(HttpStatusCode.Created, copy)
                    }
                }
                route("/programs") {
                    get { call.respond(workouts.programs(call.principal<UserPrincipal>()!!.userId)) }
                    post {
                        val p = call.principal<UserPrincipal>()!!
                        call.respond(HttpStatusCode.Created, workouts.createProgram(p.userId, call.receive<app.anvilfit.core.exercises.Program>()))
                    }
                    get("/{id}") {
                        val p = call.principal<UserPrincipal>()!!
                        call.respond(workouts.program(p.userId, call.rowId("program")) ?: throw MissingException("no such program"))
                    }
                    put("/{id}") {
                        val p = call.principal<UserPrincipal>()!!
                        val prog = call.receive<app.anvilfit.core.exercises.Program>()
                        call.respond(workouts.updateProgram(p.userId, call.rowId("program"), prog) ?: throw MissingException("no such program"))
                    }
                    delete("/{id}") {
                        val p = call.principal<UserPrincipal>()!!
                        if (!workouts.deleteProgram(p.userId, call.rowId("program"))) throw MissingException("no such program")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    // A copy, with copies of its workouts, for a member they coach or another coach.
                    post("/{id}/give") {
                        val p = call.requireStaff()
                        val to = call.giveTarget(p)
                        val copy = workouts.giveProgram(p.userId, call.rowId("program"), to) ?: throw MissingException("no such program of yours")
                        tell("program") {
                            notifications.notify(listOf(to), NotificationType.COACH_ENTRY, to, p.userId, "program", UUID.fromString(copy.id), null, "program:$to")
                        }
                        call.respond(HttpStatusCode.Created, copy)
                    }
                    // Starts the program on a date: its sessions become tasks, as few as cover them.
                    post("/{id}/assign") {
                        val p = call.principal<UserPrincipal>()!!
                        val prog = workouts.program(p.userId, call.rowId("program"))?.program ?: throw MissingException("no such program")
                        val req = call.receive<app.anvilfit.server.exercises.AssignProgram>()
                        val forOthers = req.memberIds.isNotEmpty() || req.groupIds.isNotEmpty()
                        if (forOthers && !p.isStaff) throw ForbiddenException("admins and coaches only")
                        val start = runCatching { LocalDate.parse(req.startDate) }.getOrNull() ?: throw IllegalArgumentException("bad start date")
                        val byId = workouts.workouts(p.userId).associateBy { it.id }
                        // With a progression, workouts with weights get heavier: a task per step.
                        val progressing = if (prog.progression?.active == true) prog.workoutIds().filter { id -> byId[id]?.workout?.items?.any { it.target.weightKg != null } == true }.toSet() else emptySet()
                        val plan = app.anvilfit.core.exercises.Programs.schedule(prog, start, progressing)
                        if (plan.size > 100) throw app.anvilfit.server.exercises.ExerciseException(
                            "this program would make ${plan.size} tasks; 100 at most at once (" +
                                (if (progressing.isNotEmpty()) "each weight increase is a task of its own: add weight less often, or split the program" else "repeat the same week more, or split it") + ")",
                        )
                        unseen(*prog.workoutIds().mapNotNull { byId[it]?.workout }.toTypedArray()).takeIf { it.isNotEmpty() }?.let { throw ExerciseIsHidden(it) }
                        val list = plan.map { s ->
                            val w = byId[s.workoutId]?.workout?.let { app.anvilfit.core.exercises.Programs.progressed(it, prog.progression, s.step) }
                                ?: throw app.anvilfit.server.exercises.ExerciseException("a workout in the program is gone")
                            app.anvilfit.server.exercises.WorkoutTasks.task(
                                w, s.start.toString(),
                                repeat = if (s.weekdays != null) app.anvilfit.server.tasks.Repeat.DAYS else app.anvilfit.server.tasks.Repeat.ONCE,
                                weekdays = s.weekdays.orEmpty(), until = s.until?.toString(),
                                memberIds = req.memberIds, groupIds = req.groupIds, title = "${prog.name}: ${w.name}",
                            )
                        }
                        call.respond(HttpStatusCode.Created, app.anvilfit.server.exercises.Assigned(call.makeTasks(p, list, forOthers)))
                    }
                }

                // Meal plans in the member's account (or the viewed member's, for their coach), and the one they follow.
                route("/meal-plans") {
                    fun ApplicationCall.planId() = runCatching { UUID.fromString(parameters["id"]) }.getOrNull() ?: throw MissingException("no such meal plan")
                    // Food sharing covers meal plans too. A coach keeps access to plans they wrote.
                    fun ApplicationCall.planAuthor(member: UUID): UUID? = principal<UserPrincipal>()!!.userId.takeIf {
                        it != member && "food" in settingsRepo.get(member).hiddenFromCoaches
                    }
                    fun ApplicationCall.visiblePlan(member: UUID, id: UUID) =
                        mealPlans.get(member, id, planAuthor(member)) ?: throw MissingException("no such meal plan")
                    get {
                        val member = call.subjectId()
                        call.respond(mealPlans.list(member, call.planAuthor(member)))
                    }
                    post {
                        val p = call.principal<UserPrincipal>()!!
                        val member = call.subjectId()
                        val made = mealPlans.create(member, p.userId, call.receive<app.anvilfit.core.food.MealPlan>())
                        if (member != p.userId) tell("meal plan") {
                            notifications.notify(listOf(member), NotificationType.COACH_ENTRY, member, p.userId, "meal_plan", UUID.fromString(made.id), null, "meal_plan:$member")
                        }
                        call.respond(HttpStatusCode.Created, made)
                    }
                    // What the followed plan has for a day (204: no plan for that day).
                    get("/day") {
                        val date = runCatching { LocalDate.parse(call.requireParam("date")) }.getOrNull() ?: throw IllegalArgumentException("bad date")
                        val member = call.subjectId()
                        val day = mealPlans.dayOf(member, date, call.planAuthor(member))
                        if (day == null) call.respond(HttpStatusCode.NoContent) else call.respond(day)
                    }
                    put("/active") {
                        val req = call.receive<app.anvilfit.server.food.ActivePlanRequest>()
                        val id = req.planId?.let { runCatching { UUID.fromString(it) }.getOrNull() ?: throw MissingException("no such meal plan") }
                        if (id != null && req.startDate == null) throw IllegalArgumentException("a start date is needed")
                        val member = call.subjectId()
                        if (id != null) call.visiblePlan(member, id)
                        mealPlans.setActive(member, id, req.startDate)
                        call.respond(mealPlans.list(member, call.planAuthor(member)))
                    }
                    get("/{id}") { call.respond(call.visiblePlan(call.subjectId(), call.planId())) }
                    put("/{id}") {
                        val plan = call.receive<app.anvilfit.core.food.MealPlan>()
                        val member = call.subjectId()
                        val id = call.planId()
                        call.visiblePlan(member, id)
                        call.respond(mealPlans.update(member, id, plan) ?: throw MissingException("no such meal plan"))
                    }
                    delete("/{id}") {
                        val member = call.subjectId()
                        val id = call.planId()
                        call.visiblePlan(member, id)
                        if (!mealPlans.delete(member, id)) throw MissingException("no such meal plan")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    // A coach gives a copy of one of their own plans to a member they coach, or to another coach.
                    post("/{id}/give") {
                        val p = call.requireStaff()
                        val to = runCatching { UUID.fromString(call.receive<app.anvilfit.server.food.GivePlanRequest>().userId) }.getOrNull() ?: throw MissingException("no such person")
                        if (to == p.userId) throw IllegalArgumentException("it's already yours")
                        val allowed = coaching.isAssigned(p.userId, to) || accounts.isStaff(to)
                        if (!allowed) throw MissingException("no such member of yours or coach")
                        val copy = mealPlans.copy(p.userId, call.planId(), to, p.userId) ?: throw MissingException("no such meal plan of yours")
                        tell("meal plan") {
                            notifications.notify(listOf(to), NotificationType.COACH_ENTRY, to, p.userId, "meal_plan", UUID.fromString(copy.id), null, "meal_plan:$to")
                        }
                        call.respond(HttpStatusCode.Created, copy)
                    }
                }

                fun checkPhotos(member: UUID, photos: List<String>, voice: String? = null) {
                    val ids = photos.map(UUID::fromString)
                    if (media.owned(member, ids, "photo").size != ids.toSet().size) throw CommentException("unknown photo")
                    if (voice != null && media.owned(member, listOf(UUID.fromString(voice)), "voice").isEmpty()) throw CommentException("unknown voice note")
                }
                get("/comments") {
                    val p = call.principal<UserPrincipal>()!!
                    val member = call.subjectId()
                    val record = call.commentEndpointThread(call.request.queryParameters["record"], p.userId, member)?.id
                        ?: return@get call.respond(emptyList<app.anvilfit.server.comments.CommentView>())
                    val list = comments.list(member, record, p.userId)
                    comments.markRead(p.userId, record)
                    tell("read") { notifications.markThreadRead(p.userId, record) }
                    call.respond(call.pictures().comments(list))
                }
                post("/comments") {
                    val p = call.principal<UserPrincipal>()!!
                    beforeWriting(p.userId)
                    val req = call.receive<NewComment>()
                    val member = call.subjectId()
                    val rec = call.commentEndpointThread(req.recordId, p.userId, member)
                        ?: throw ForbiddenException("you can't write to this conversation")
                    // Blocking works both ways for writing: no messages to or from, no comments on the other's entries.
                    val others = rec.participants?.filter { it != p.userId } ?: listOf(member).filter { it != p.userId }
                    if (others.any { moderation.eitherBlocked(p.userId, it) }) throw ForbiddenException("you can't write to someone who blocked you or whom you blocked")
                    val input = CommentInput(req.body, req.photos, req.voice, req.files)
                    media.checkFiles(p.userId, input.files, input.photos)
                    runCatching { checkPhotos(member, input.photos, input.voice) }.onFailure { if (it is IllegalArgumentException) throw CommentException("bad photo id") else throw it }
                    val added = comments.add(member, rec.id, p.userId, input)
                    tell("comment") {
                        // Coaches with notifications off for this member still hear about threads they've written in.
                        notifications.notify(rec.participants ?: (coachIds(member) + member + comments.authors(member, rec.id)).distinct(), NotificationType.COMMENT, member, p.userId, rec.kind, rec.id, rec.startTime, "comment:${rec.id}")
                    }
                    call.respond(HttpStatusCode.Created, call.pictures().comments(listOf(added)).single())
                }
                put("/comments/{id}") {
                    val p = call.principal<UserPrincipal>()!!
                    beforeWriting(p.userId)
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such comment")
                    val input = call.receive<CommentInput>()
                    val member = call.subjectId()
                    call.requireCommentThread(member, id, p.userId)
                    runCatching { checkPhotos(member, input.photos) }.onFailure { if (it is IllegalArgumentException) throw CommentException("bad photo id") else throw it }
                    val updated = comments.edit(member, id, p.userId, input) ?: throw MissingException("no such comment of yours")
                    call.respond(call.pictures().comments(listOf(updated)).single())
                }
                delete("/comments/{id}") {
                    val p = call.principal<UserPrincipal>()!!
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such comment")
                    val member = call.subjectId()
                    call.requireCommentThread(member, id, p.userId)
                    if (!comments.delete(member, id, p.userId)) throw MissingException("no such comment you may delete")
                    call.respond(HttpStatusCode.NoContent)
                }
                // The comment thread on a whole day (?date=yyyy-mm-dd) of the member's (or the viewed member's).
                get("/days/thread") {
                    val day = runCatching { LocalDate.parse(call.requireParam("date")) }.getOrNull() ?: throw IllegalArgumentException("bad date")
                    call.respond(mapOf("id" to dayThreads.getOrCreate(call.subjectId(), day).toString()))
                }
                // Counts for entry lists: ?records=<id>,<id>... (200 max).
                get("/comments/counts") {
                    val p = call.principal<UserPrincipal>()!!
                    val ids = call.request.queryParameters["records"].orEmpty().split(',').filter { it.isNotBlank() }.take(200)
                        .mapNotNull { runCatching { UUID.fromString(it.trim()) }.getOrNull() }
                    val member = call.subjectId()
                    val counts = comments.counts(member, ids, p.userId)
                    val readable = comments.readableThreads(p.userId, member, counts.keys.map(UUID::fromString), call.recordsView().first)
                    call.respond(counts.filterKeys { UUID.fromString(it) in readable })
                }
                // Threads with comments I haven't read: mine and my members'.
                // Announcements to my groups (members; a coach viewing a member sees theirs).
                get("/announcements") {
                    val blocked = moderation.blockedEitherWay(call.principal<UserPrincipal>()!!.userId).map { it.toString() }.toSet()
                    call.respond(tasks.announcementsFor(call.subjectId(), reader = call.principal<UserPrincipal>()!!.userId).filter { it.author?.id !in blocked })
                }
                // ---- blocking and reporting ----
                get("/blocks") { call.respond(blockedList(call.principal<UserPrincipal>()!!.userId)) }
                post("/blocks") {
                    val p = call.principal<UserPrincipal>()!!
                    val id = runCatching { UUID.fromString(call.receive<app.anvilfit.server.moderation.BlockRequest>().userId) }.getOrNull()
                        ?: throw MissingException("no such person")
                    val known = coaching.coachesOf(p.userId).any { it.id == id.toString() } || coaching.membersOf(p.userId).any { it.id == id.toString() } ||
                        groupChat.together(p.userId, id)
                    if (!known) throw MissingException("no such person")
                    moderation.block(p.userId, id)
                    call.respond(blockedList(p.userId))
                }
                delete("/blocks/{id}") {
                    val p = call.principal<UserPrincipal>()!!
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such person")
                    moderation.unblock(p.userId, id)
                    call.respond(blockedList(p.userId))
                }
                post("/reports") {
                    val p = call.principal<UserPrincipal>()!!
                    guard(reportsByUser.retryAfter(p.userId.toString()))
                    reportsByUser.hit(p.userId.toString())
                    val knows = { u: UUID -> coaching.coachesOf(p.userId).any { it.id == u.toString() } || coaching.membersOf(p.userId).any { it.id == u.toString() } || groupChat.together(p.userId, u) }
                    val report = moderation.report(
                        p.userId, call.receive<app.anvilfit.server.moderation.ReportInput>(),
                        canSeeComment = { member, thread ->
                            val me = p.userId
                            when {
                                member == me -> threadFor(me, member, thread, queries) != null
                                !p.isStaff || !coaching.isAssigned(me, member) -> false
                                else -> threadFor(me, member, thread, queries.hiding(
                                    settingsRepo.get(member).kindsHiddenFromCoaches(), Payloads.coachTag(me.toString()),
                                )) != null
                            }
                        },
                        canSeeAnnouncement = { id -> tasks.announcementsFor(p.userId).any { it.id == id.toString() } },
                        knows = knows,
                        canSeeChat = { g -> groupChat.access(p.userId, g) != null },
                    )
                    tell("report") {
                        val admins = accounts.listUsers().filter { it.role == Role.ADMIN && !it.disabled }.map { UUID.fromString(it.id) }
                        // On each admin's own account, so the bell's coach-access check lets it through.
                        for (a in admins) notifications.notify(listOf(a), NotificationType.REPORT, a, p.userId, "report", UUID.fromString(report.id), null, "report")
                    }
                    call.respond(HttpStatusCode.Created, mapOf("id" to report.id))
                }
                // ---- group chats: a coach turns one on for a group; its coach and members post, comment and react ----
                route("/chats") {
                    get { call.respond(call.pictures().chats(groupChat.chatsFor(call.principal<UserPrincipal>()!!.userId))) }
                    fun ApplicationCall.chat(): app.anvilfit.server.groupchat.GroupChat.Access {
                        val id = runCatching { UUID.fromString(parameters["id"]) }.getOrNull() ?: throw MissingException("no such group chat")
                        return groupChat.access(principal<UserPrincipal>()!!.userId, id) ?: throw MissingException("no such group chat")
                    }
                    /** A message in this chat, by its id in the path. */
                    fun ApplicationCall.message(a: app.anvilfit.server.groupchat.GroupChat.Access, param: String): Pair<UUID, app.anvilfit.server.groupchat.GroupChat.Ref> {
                        val id = runCatching { UUID.fromString(parameters[param]) }.getOrNull() ?: throw MissingException("no such message")
                        val r = groupChat.ref(id, principal<UserPrincipal>()!!.userId)?.takeIf { it.group == a.group } ?: throw MissingException("no such message")
                        return id to r
                    }
                    fun checkChatPhotos(author: UUID, photos: List<String>, voice: String? = null) {
                        val ids = photos.map { runCatching { UUID.fromString(it) }.getOrNull() ?: throw app.anvilfit.server.groupchat.ChatException("bad photo id") }
                        if (media.owned(author, ids, "photo").size != ids.toSet().size) throw app.anvilfit.server.groupchat.ChatException("unknown photo")
                        if (voice != null) {
                            val v = runCatching { UUID.fromString(voice) }.getOrNull() ?: throw app.anvilfit.server.groupchat.ChatException("bad voice note id")
                            if (media.owned(author, listOf(v), "voice").isEmpty()) throw app.anvilfit.server.groupchat.ChatException("unknown voice note")
                        }
                    }
                    get("/{id}") {
                        val p = call.principal<UserPrincipal>()!!
                        val a = call.chat()
                        val before = call.request.queryParameters["before"]?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() }
                        val page = groupChat.page(p.userId, a, before)
                        if (before == null) groupChat.markRead(a.group, p.userId)
                        call.respond(call.pictures().chat(page))
                    }
                    post("/{id}/posts") {
                        val p = call.principal<UserPrincipal>()!!
                        beforeWriting(p.userId)
                        val a = call.chat()
                        val input = call.receive<app.anvilfit.server.groupchat.ChatInput>()
                        checkChatPhotos(p.userId, input.photos, input.voice)
                        media.checkFiles(p.userId, input.files, input.photos)
                        val id = groupChat.add(a, p.userId, input)
                        tellChat(a.group, groupChat.people(a), p.userId)
                        call.respond(HttpStatusCode.Created, mapOf("id" to id.toString()))
                    }
                    post("/{id}/posts/{post}/comments") {
                        val p = call.principal<UserPrincipal>()!!
                        beforeWriting(p.userId)
                        val a = call.chat()
                        val (post, r) = call.message(a, "post")
                        if (r.parent != null) throw app.anvilfit.server.groupchat.ChatException("reply to the post, not to a comment")
                        val input = call.receive<app.anvilfit.server.groupchat.ChatInput>()
                        checkChatPhotos(p.userId, input.photos, input.voice)
                        media.checkFiles(p.userId, input.files, input.photos)
                        val id = groupChat.add(a, p.userId, input, parent = post)
                        // The post's author and the others in its thread, while they're still in the chat.
                        val inChat = groupChat.people(a).toSet()
                        tellChat(a.group, groupChat.thread(post).filter { it in inChat }, p.userId)
                        call.respond(HttpStatusCode.Created, mapOf("id" to id.toString()))
                    }
                    put("/{id}/messages/{msg}") {
                        val p = call.principal<UserPrincipal>()!!
                        beforeWriting(p.userId)
                        val (id, _) = call.message(call.chat(), "msg")
                        if (!groupChat.edit(id, p.userId, call.receive())) throw ForbiddenException("you can only edit your own messages")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    delete("/{id}/messages/{msg}") {
                        val p = call.principal<UserPrincipal>()!!
                        val a = call.chat()
                        val (id, _) = call.message(a, "msg")
                        if (!groupChat.delete(id, p.userId, asCoach = a.isCoach)) throw ForbiddenException("you can only delete your own messages")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    put("/{id}/messages/{msg}/reactions") {
                        val p = call.principal<UserPrincipal>()!!
                        val (id, _) = call.message(call.chat(), "msg")
                        val req = call.receive<app.anvilfit.server.groupchat.ChatReactionRequest>()
                        if (req.on) beforeWriting(p.userId)
                        groupChat.react(id, p.userId, req.emoji, req.on)
                        call.respond(HttpStatusCode.NoContent)
                    }
                }
                // ---- tasks: a member's day (theirs, or a coach viewing them) ----
                get("/tasks/day") {
                    val subject = call.subjectId()
                    val tz = TimeZone.of(settingsRepo.get(subject).timeZone)
                    val day = call.request.queryParameters["date"]?.let { LocalDate.parse(it) } ?: Clock.System.now().toLocalDateTime(tz).date
                    // A member's own tasks are theirs alone: a coach viewing them doesn't see those.
                    val own = subject == call.principal<UserPrincipal>()!!.userId
                    val view = call.recordsView().first
                    call.respond(tasks.day(subject, day, withPersonal = own) { dayData(view, subject, it, tz) })
                }
                // Record a result (a time, reps…) or tick off a part of a task day; done = false clears it.
                post("/tasks/{id}/result") {
                    val p = call.principal<UserPrincipal>()!!
                    if (call.subjectId() != p.userId) throw ForbiddenException("only the member can record their results")
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such task")
                    val (task, day, completed) = tasks.record(p.userId, id, call.receive<ResultRequest>()) ?: throw MissingException("no such task")
                    if (completed && !task.personal) tell("task done") {
                        notifications.notify(taskDoneTo(task, p.userId), NotificationType.TASK_DONE, p.userId, p.userId, "task", id, noonUtc(day), "task_done:$id")
                    }
                    call.respond(HttpStatusCode.NoContent)
                }
                // Earlier results behind a task day, for "how did I do before" (the member, or their coach).
                get("/tasks/{id}/history") {
                    val subject = call.subjectId()
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such task")
                    val own = subject == call.principal<UserPrincipal>()!!.userId
                    val (task, _) = tasks.instance(subject, id) ?: throw MissingException("no such task")
                    if (task.personal && !own) throw MissingException("no such task")
                    call.respond(tasks.historyFor(subject, id) ?: throw MissingException("no such task"))
                }
                // A member's own tasks (planks every Sunday, a 5 km time each month…): only they see them.
                get("/tasks/mine") { call.respond(tasks.ownTasks(call.principal<UserPrincipal>()!!.userId)) }
                post("/tasks/mine") {
                    val p = call.principal<UserPrincipal>()!!
                    if (tasks.ownTasks(p.userId).size >= 100) throw TaskException("100 tasks of your own at most")
                    call.respond(HttpStatusCode.Created, tasks.createOwn(p.userId, call.receive<NewTask>().also { checkAttachments(p.userId, it.photos, it.files) }))
                }
                put("/tasks/mine/{id}") {
                    val p = call.principal<UserPrincipal>()!!
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such task of yours")
                    call.respond(tasks.update(p.userId, id, call.receive<NewTask>().also { checkAttachments(p.userId, it.photos, it.files) }, own = true)?.first ?: throw MissingException("no such task of yours"))
                }
                delete("/tasks/mine/{id}") {
                    val p = call.principal<UserPrincipal>()!!
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such task of yours")
                    if (!tasks.delete(p.userId, id, own = true)) throw MissingException("no such task of yours")
                    call.respond(HttpStatusCode.NoContent)
                }
                post("/tasks/{id}/done") {
                    val p = call.principal<UserPrincipal>()!!
                    if (call.subjectId() != p.userId) throw ForbiddenException("only the member can tick off their tasks")
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such task")
                    val done = call.receive<DoneRequest>().done
                    val (task, day) = tasks.setDone(p.userId, id, done) ?: throw MissingException("no such task")
                    if (done && !task.personal) tell("task done") {
                        notifications.notify(taskDoneTo(task, p.userId), NotificationType.TASK_DONE, p.userId, p.userId, "task", id, noonUtc(day), "task_done:$id")
                    }
                    call.respond(HttpStatusCode.NoContent)
                }
                // My conversations: with my coaches, and (coaches) with my members.
                get("/messages") {
                    val p = call.principal<UserPrincipal>()!!
                    val list = conversations.list(p.userId, coaching.coachesOf(p.userId), readerIsCoach = false) +
                        (if (p.isStaff) conversations.list(p.userId, coaching.membersOf(p.userId), readerIsCoach = true) else emptyList())
                    call.respond(call.pictures().conversations(list)
                        .sortedWith(compareByDescending<app.anvilfit.server.comments.ConversationView> { it.last?.createdAt }.thenBy { it.with.displayName.lowercase() }))
                }
                // ---- push notifications to this user's devices ----
                get("/push/key") { call.respond(mapOf("publicKey" to push.vapid.publicKey)) }
                get("/push/subscriptions") { call.respond(push.list(call.principal<UserPrincipal>()!!.userId)) }
                post("/push/subscriptions") {
                    push.subscribe(call.principal<UserPrincipal>()!!.userId, call.receive<NewSubscription>())
                    call.respond(HttpStatusCode.NoContent)
                }
                delete("/push/subscriptions") {
                    push.unsubscribe(call.principal<UserPrincipal>()!!.userId, call.requireParam("endpoint"))
                    call.respond(HttpStatusCode.NoContent)
                }
                post("/push/test") {
                    val n = withContext(Dispatchers.IO) { push.test(call.principal<UserPrincipal>()!!.userId) }
                    call.respond(mapOf("delivered" to n))
                }
                get("/notifications") {
                    val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 30
                    call.respond(notifications.list(call.principal<UserPrincipal>()!!.userId, limit))
                }
                post("/notifications/read") {
                    notifications.markRead(call.principal<UserPrincipal>()!!.userId, call.receive<MarkRead>())
                    call.respond(HttpStatusCode.NoContent)
                }
                // Reactions on an entry, a task day or a comment (the member and their coaches).
                put("/reactions") {
                    val p = call.principal<UserPrincipal>()!!
                    val member = call.subjectId()
                    val req = call.receive<ReactionRequest>()
                    if (req.on) beforeWriting(p.userId)
                    val target = runCatching { UUID.fromString(req.targetId) }.getOrNull() ?: throw MissingException("no such entry")
                    // The thing reacted to: an entry or task day (owned by the member), or a comment (owned by its author).
                    val thread = runCatching { call.commentable(req.targetId) }.getOrNull()
                    val comment = if (thread == null) comments.get(member, target, p.userId) else null
                    val on = thread ?: comment?.let { runCatching { call.commentable(it.recordId) }.getOrNull() } ?: throw MissingException("no such entry")
                    val owner = if (comment != null) comment.author?.id?.let(UUID::fromString) else member
                    if (reactions.set(member, target, p.userId, req.emoji, req.on) && req.on && owner != null) tell("reaction") {
                        notifications.notify(listOf(owner), NotificationType.REACTION, member, p.userId, on.kind, on.id, on.startTime, "reaction:$target")
                    }
                    call.respond(reactions.on(member, listOf(target), p.userId)[target.toString()].orEmpty())
                }
                get("/reactions") {
                    val p = call.principal<UserPrincipal>()!!
                    val ids = call.request.queryParameters["targets"].orEmpty().split(',').filter { it.isNotBlank() }.take(300)
                        .mapNotNull { runCatching { UUID.fromString(it.trim()) }.getOrNull() }
                    val member = call.subjectId()
                    val result = reactions.on(member, ids, p.userId)
                    val targets = result.keys.map(UUID::fromString)
                    val parents = comments.threadsOfComments(member, targets)
                    val threads = targets.map { parents[it] ?: it }
                    val readable = comments.readableThreads(p.userId, member, threads, call.recordsView().first)
                    call.respond(result.filterKeys {
                        val target = UUID.fromString(it)
                        (parents[target] ?: target) in readable
                    })
                }
                get("/comments/inbox") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    // Members' threads on kinds they keep from coaches stay out of a coach's inbox.
                    val hidden = HashMap<String, Set<String>>()
                    val threads = comments.inbox(me).filter { t ->
                        t.member.id == me.toString() ||
                            t.kind !in hidden.getOrPut(t.member.id) { settingsRepo.get(UUID.fromString(t.member.id)).kindsHiddenFromCoaches() }
                    }
                    call.respond(call.pictures().inbox(threads))
                }
                get("/meta/map") { call.respond(instance.get().map) }
                // The member's recent distinct foods, to log again with one tap.
                get("/food/recent") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    call.respond(withContext(Dispatchers.IO) { food.recentEntryIds(me).mapNotNull { queries.byId(me, it) } })
                }
                // Favourite foods: copies of the member's own entries, to log again with one tap.
                get("/food/favourites") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    call.respond(withContext(Dispatchers.IO) { favourites.list(me) })
                }
                post("/food/favourites") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    val entry = runCatching { UUID.fromString(call.receive<FavouriteRequest>().entryId) }.getOrNull()
                        ?: throw app.anvilfit.server.food.FavouriteException("no such food entry")
                    call.respond(HttpStatusCode.Created, FavouriteCreated(withContext(Dispatchers.IO) { favourites.add(me, entry) }))
                }
                delete("/food/favourites/{id}") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: throw MissingException("no such favourite")
                    if (!withContext(Dispatchers.IO) { favourites.remove(me, id) }) throw MissingException("no such favourite")
                    call.respond(HttpStatusCode.NoContent)
                }
                // A packaged food by barcode: the member's own earlier entry, and Open Food Facts (asked by this server).
                get("/food/barcode/{code}") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    val code = app.anvilfit.core.food.Barcodes.normalize(call.parameters["code"].orEmpty())
                        ?: throw IllegalArgumentException("that isn't a valid barcode (EAN or UPC)")
                    val mine = food.latestEntryId(me, code)?.let { queries.byId(me, it) }
                    val result = if (!instance.get().foodLookup) BarcodeResult(code, "off", mine = mine)
                    else {
                        guard(foodLookupsByUser.retryAfter(me.toString())); foodLookupsByUser.hit(me.toString())
                        try {
                            val p = withContext(Dispatchers.IO) { food.product(code) }
                            BarcodeResult(code, if (p != null) "found" else "not_found", p, mine)
                        } catch (e: app.anvilfit.server.food.FoodLookupUnavailable) {
                            log.info("barcode lookup failed: {}", e.message)
                            BarcodeResult(code, "unavailable", mine = mine)
                        }
                    }
                    call.respond(result)
                }
                // The product's front-of-pack photo, stored in the member's photos (counts toward their quota).
                post("/food/barcode/{code}/photo") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    if (!instance.get().foodLookup) throw ForbiddenException("food lookups are turned off on this server")
                    val code = app.anvilfit.core.food.Barcodes.normalize(call.parameters["code"].orEmpty())
                        ?: throw IllegalArgumentException("that isn't a valid barcode (EAN or UPC)")
                    val quota = quotaMbOf(me)
                    if (quota > 0 && media.usage(me) >= quota * 1_048_576L) {
                        call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("photo storage is full ($quota MB). Delete some photos, or ask your server's admin for more space.", "storage_full", mapOf("quota" to quota.toString())))
                        return@post
                    }
                    guard(foodLookupsByUser.retryAfter(me.toString())); foodLookupsByUser.hit(me.toString())
                    val bytes = withContext(Dispatchers.IO) { food.photo(code) } ?: throw MissingException("there's no photo of this product")
                    val stored = withContext(Dispatchers.IO) { media.putImage(me, bytes.inputStream(), ImageKind.PHOTO) }
                    call.respond(HttpStatusCode.Created, FoodPhoto(stored.id.toString(), app.anvilfit.core.food.OpenFoodFacts.PHOTO_CREDIT))
                }
                // ---- coaches: groups and tasks for their members ----
                route("/coach") {
                    get("/groups") { val p = call.requireStaff(); call.respond(tasks.groupsOf(p.userId, p.isAdmin)) }
                    // An admin may put any member in a group (they assign members to coaches anyway); a coach, their own.
                    fun mayAdd(p: UserPrincipal): (UUID) -> Boolean = if (p.isAdmin) { m -> accounts.emailOf(m) != null } else { m -> coaching.isAssigned(p.userId, m) }
                    post("/groups") {
                        val p = call.requireStaff()
                        call.respond(HttpStatusCode.Created, tasks.createGroup(p.userId, call.receive<GroupInput>(), mayAdd(p), coaching::canCoach, p.isAdmin))
                    }
                    put("/groups/{id}") {
                        val p = call.requireStaff()
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such group")
                        call.respond(tasks.updateGroup(p.userId, id, call.receive<GroupInput>(), mayAdd(p), coaching::canCoach, p.isAdmin) ?: throw MissingException("no such group of yours"))
                    }
                    delete("/groups/{id}") {
                        val p = call.requireStaff()
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such group")
                        if (!tasks.deleteGroup(p.userId, id, p.isAdmin)) throw MissingException("no such group of yours")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    // A coach who was added to a group stops coaching it.
                    post("/groups/{id}/leave") {
                        val p = call.requireStaff()
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such group")
                        if (!tasks.leaveGroup(p.userId, id)) throw MissingException("no such group you were added to")
                        call.respond(tasks.groupsOf(p.userId))
                    }
                    // The server's coaches, to add to a group.
                    get("/coaches") {
                        call.requireStaff()
                        call.respond(call.pictures().people(accounts.staff()))
                    }
                    // Turn a group's chat on or off.
                    put("/groups/{id}/chat") {
                        val p = call.requireStaff()
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such group")
                        if (!groupChat.setEnabled(p.userId, id, call.receive<app.anvilfit.server.groupchat.ChatEnable>().enabled, p.isAdmin)) throw MissingException("no such group of yours")
                        call.respond(tasks.groupsOf(p.userId, p.isAdmin))
                    }
                    get("/groups/{id}/posts") {
                        val p = call.requireStaff()
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such group")
                        call.respond(tasks.postsOf(p.userId, id))
                    }
                    post("/groups/{id}/posts") {
                        val p = call.requireStaff()
                        beforeWriting(p.userId)
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such group")
                        val (post, members) = tasks.post(p.userId, id, call.receive<PostInput>().also { checkAttachments(p.userId, it.photos, it.files) }) { coaching.isAssigned(p.userId, it) }
                            ?: throw MissingException("no such group of yours")
                        tellAnnouncement(p.userId, post, members)
                        call.respond(HttpStatusCode.Created, post)
                    }
                    // Announcements to any mix of members and groups.
                    get("/announcements") { call.respond(tasks.announcementsBy(call.requireStaff().userId)) }
                    post("/announcements") {
                        val p = call.requireStaff()
                        beforeWriting(p.userId)
                        val (post, members) = tasks.announce(p.userId, call.receive<AnnouncementInput>().also { checkAttachments(p.userId, it.photos, it.files) }) { coaching.isAssigned(p.userId, it) }
                        tellAnnouncement(p.userId, post, members)
                        call.respond(HttpStatusCode.Created, post)
                    }
                    put("/announcements/{id}") {
                        val p = call.requireStaff()
                        beforeWriting(p.userId)
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such announcement")
                        val (post, added) = tasks.editAnnouncement(p.userId, id, call.receive<AnnouncementInput>().also { checkAttachments(p.userId, it.photos, it.files, post = id) }) { coaching.isAssigned(p.userId, it) }
                            ?: throw MissingException("no such announcement of yours")
                        tellAnnouncement(p.userId, post, added)
                        call.respond(post)
                    }
                    delete("/announcements/{id}") {
                        val p = call.requireStaff()
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such announcement")
                        if (!tasks.deletePost(p.userId, id)) throw MissingException("no such announcement of yours")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    delete("/posts/{id}") {
                        val p = call.requireStaff()
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such post")
                        if (!tasks.deletePost(p.userId, id)) throw MissingException("no such post of yours")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    get("/tasks") { call.respond(tasks.createdBy(call.requireStaff().userId)) }
                    put("/tasks/{id}") {
                        val p = call.requireStaff()
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such task of yours")
                        val (task, added) = tasks.update(p.userId, id, call.receive<NewTask>().also { checkAttachments(p.userId, it.photos, it.files, task = id) }, mayAdd = { coaching.isAssigned(p.userId, it) })
                            ?: throw MissingException("no such task of yours")
                        tell("task") {
                            for (m in added) notifications.notify(listOf(m), NotificationType.TASK, m, p.userId, "task", UUID.fromString(task.id),
                                noonUtc(LocalDate.parse(task.date)), "task:${p.userId}:${Clock.System.now().toString().take(10)}")
                        }
                        call.respond(task)
                    }
                    post("/tasks") {
                        val p = call.requireStaff()
                        val (task, recipients) = tasks.create(p.userId, call.receive<NewTask>().also { checkAttachments(p.userId, it.photos, it.files) }) { coaching.isAssigned(p.userId, it) }
                        tell("task") {
                            for (m in recipients) notifications.notify(listOf(m), NotificationType.TASK, m, p.userId, "task", UUID.fromString(task.id),
                                noonUtc(LocalDate.parse(task.date)), "task:${p.userId}:${Clock.System.now().toString().take(10)}")
                        }
                        call.respond(HttpStatusCode.Created, task)
                    }
                    delete("/tasks/{id}") {
                        val p = call.requireStaff()
                        val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such task")
                        if (!tasks.delete(p.userId, id)) throw MissingException("no such task of yours")
                        call.respond(HttpStatusCode.NoContent)
                    }
                    // Today's tasks (each member's own today) and who has done them.
                    // Each member's last days (default a week): tasks done, workouts, food logged, steps.
                    get("/overview") {
                        val p = call.requireStaff()
                        val days = call.request.queryParameters["days"]?.toIntOrNull()?.coerceIn(1, 31) ?: 7
                        call.respond(withContext(Dispatchers.IO) { overview.summaries(p.userId, coaching.membersOf(p.userId), days) })
                    }
                    get("/tasks/progress") {
                        val p = call.requireStaff()
                        val members = coaching.membersOf(p.userId)
                        val settings = members.associate { UUID.fromString(it.id).let { id -> id to settingsRepo.get(id) } }
                        val tzOf = settings.mapValues { TimeZone.of(it.value.timeZone) }
                        val views = settings.mapValues { queries.hiding(it.value.kindsHiddenFromCoaches(), Payloads.coachTag(p.userId.toString())) }
                        call.respond(tasks.progress(p.userId, { Clock.System.now().toLocalDateTime(tzOf.getValue(it)).date }, members) { m, d -> dayData(views.getValue(m), m, d, tzOf.getValue(m)) })
                    }
                }
                // Invite links: admins invite members (any coach) and coaches; coaches invite members to themselves.
                get("/invites") { val p = call.requireStaff(); call.respond(invites.visibleTo(p.userId, p.isAdmin)) }
                post("/invites") {
                    val p = call.requireStaff()
                    call.respond(HttpStatusCode.Created, invites.create(p.userId, p.isAdmin, call.receive<NewInvite>(), coaching::canCoach, tasks::groupCoaches))
                }
                delete("/invites/{id}") {
                    val p = call.requireStaff()
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such invite")
                    if (!invites.revoke(p.userId, p.isAdmin, id)) throw MissingException("no such invite of yours")
                    call.respond(HttpStatusCode.NoContent)
                }
                // Members a coach may view (read-only, with ?member=<id> on read endpoints).
                get("/coach/members") {
                    val p = call.requireStaff()
                    call.respond(call.pictures().members(coaching.coachedBy(p.userId)))
                }
                // A coach chooses whether they're told about one of their members' entries and comments.
                put("/coach/members/{id}/notify") {
                    val p = call.requireStaff()
                    val id = runCatching { UUID.fromString(call.parameters["id"]) }.getOrNull() ?: throw MissingException("no such member of yours")
                    if (!coaching.isAssigned(p.userId, id)) throw MissingException("no such member of yours")
                    coaching.setNotify(p.userId, listOf(id), call.receive<NotifyRequest>().notify)
                    call.respond(call.pictures().members(coaching.coachedBy(p.userId)))
                }
                // Who can see my data.
                get("/me/coaches") { call.respond(call.pictures().people(coaching.coachesOf(call.principal<UserPrincipal>()!!.userId))) }
                put("/account/name") {
                    val p = call.principal<UserPrincipal>()!!
                    demoLocked(p.userId)
                    accounts.setDisplayName(p.userId, call.receive<NameChange>().displayName)
                    call.respond(HttpStatusCode.NoContent)
                }
                post("/account/password") {
                    val p = call.principal<UserPrincipal>()!!
                    demoLocked(p.userId)
                    val req = call.receive<PasswordChange>()
                    val key = p.userId.toString()
                    secondStepFailures.attempt(key, { it is AccountException && it.code == "current_password_wrong" }) {
                        accounts.changePassword(p.userId, req.current, req.new, call.bearer())
                    }
                    call.respond(HttpStatusCode.NoContent)
                }
                // Two-step sign-in with an authenticator app.
                route("/account/two-factor") {
                    /** The password (and, when it's on, a current code) before any change; wrong ones count toward a limit. */
                    fun confirm(userId: UUID, req: TwoFactorConfirm, needCode: Boolean) {
                        demoLocked(userId)
                        val key = userId.toString()
                        val ok = secondStepFailures.check(key) {
                            accounts.checkPassword(userId, req.password) &&
                                (!needCode || req.code?.let { twoFactor.check(userId, it) } == true)
                        }
                        if (!ok) {
                            throw if (needCode) AccountException("the password or code isn't right", "password_or_code_wrong") else AccountException("the password isn't right", "current_password_wrong")
                        }
                    }
                    get { call.respond(twoFactor.status(call.principal<UserPrincipal>()!!.userId)) }
                    post("/setup") {
                        val p = call.principal<UserPrincipal>()!!
                        confirm(p.userId, call.receive(), needCode = false)
                        val issuer = instance.get().branding.name?.takeIf { it.isNotBlank() } ?: "AnvilFit"
                        call.respond(twoFactor.begin(p.userId, issuer, p.email))
                    }
                    post("/enable") {
                        val p = call.principal<UserPrincipal>()!!
                        val key = p.userId.toString()
                        val code = call.receive<TwoFactorCode>().code
                        val codes = secondStepFailures.attempt(key, { it is AccountException }) { twoFactor.enable(p.userId, code) }
                        call.respond(codes)
                    }
                    post("/recovery-codes") {
                        val p = call.principal<UserPrincipal>()!!
                        confirm(p.userId, call.receive(), needCode = true)
                        call.respond(twoFactor.regenerateRecoveryCodes(p.userId))
                    }
                    post("/disable") {
                        val p = call.principal<UserPrincipal>()!!
                        confirm(p.userId, call.receive(), needCode = true)
                        twoFactor.disable(p.userId)
                        call.respond(HttpStatusCode.NoContent)
                    }
                }
                // Passkeys on this account: list, add (needs the password), remove.
                route("/account/passkeys") {
                    get { call.respond(passkeys.list(call.principal<UserPrincipal>()!!.userId)) }
                    post("/options") {
                        val p = call.principal<UserPrincipal>()!!
                        demoLocked(p.userId)
                        val key = p.userId.toString()
                        val password = call.receive<PasswordOnly>().password
                        if (!secondStepFailures.check(key) { accounts.checkPassword(p.userId, password) }) {
                            throw AccountException("the password isn't right")
                        }
                        call.respond(passkeys.registrationOptions(p.userId, p.email, p.email, call.relyingParty()))
                    }
                    post {
                        val p = call.principal<UserPrincipal>()!!
                        val req = call.receive<PasskeyAdd>()
                        call.respond(HttpStatusCode.Created, passkeys.register(p.userId, req.challengeId, req.credential.toString(), req.label, call.relyingParty()))
                    }
                    delete("/{id}") {
                        if (!passkeys.remove(call.principal<UserPrincipal>()!!.userId, call.parameters["id"].orEmpty())) throw MissingException("no such passkey")
                        call.respond(HttpStatusCode.NoContent)
                    }
                }
                // Where this account is signed in, and signing devices out (a lost phone, a shared computer).
                get("/account/sessions") {
                    call.respond(accounts.sessions(call.principal<UserPrincipal>()!!.userId, call.bearer()))
                }
                delete("/account/sessions/{id}") {
                    if (!accounts.revokeSession(call.principal<UserPrincipal>()!!.userId, call.parameters["id"].orEmpty())) throw MissingException("no such device")
                    call.respond(HttpStatusCode.NoContent)
                }
                post("/account/sessions/sign-out-others") {
                    val n = accounts.revokeOthers(call.principal<UserPrincipal>()!!.userId, call.bearer())
                    call.respond(mapOf("signedOut" to n))
                }
                // Deletes the signed-in account and all its data. Needs the password again.
                post("/account/delete") {
                    val p = call.principal<UserPrincipal>()!!
                    demoLocked(p.userId)
                    val key = p.userId.toString()
                    val password = call.receive<DeleteAccountRequest>().password
                    if (!secondStepFailures.check(key) { accounts.checkPassword(p.userId, password) }) {
                        throw AccountException("password is wrong", "current_password_wrong")
                    }
                    accounts.delete(p.userId)
                    call.respond(HttpStatusCode.NoContent)
                }
                // Signed in only: an outsider doesn't learn which release (and so which known bugs) it runs.
                get("/version") { call.respond(VersionResponse(ServerVersion.version, ServerVersion.commit)) }
                get("/me") {
                    val p = call.principal<UserPrincipal>()!!
                    call.respond(MeResponse(p.userId.toString(), p.email, p.role, p.isAdmin, p.isStaff, !rulesCurrent(p.userId), instance.get().bookings, accounts.displayName(p.userId), call.pictures().own()))
                }
                // Email: whether the address is confirmed, and sending the confirmation link.
                get("/account/email") { call.respond(mailer.status(call.principal<UserPrincipal>()!!.userId)) }
                post("/account/email/confirm") {
                    val p = call.principal<UserPrincipal>()!!
                    if (config.demo) throw ForbiddenException("the demo doesn't send email")
                    try { withContext(Dispatchers.IO) { mailer.sendConfirmation(p.userId) } }
                    catch (e: app.anvilfit.server.email.Mailer.TooManyException) { throw TooManyAttemptsException(120) }
                    catch (e: app.anvilfit.server.email.Mailer.SendFailedException) { call.respond(HttpStatusCode.BadGateway, ErrorResponse(e.message!!)); return@post }
                    catch (e: IllegalStateException) { throw IllegalArgumentException(e.message) }
                    call.respond(HttpStatusCode.Accepted)
                }
                // Agree to the community rules as they are now.
                post("/account/rules") {
                    accounts.acceptRules(call.principal<UserPrincipal>()!!.userId)
                    call.respond(HttpStatusCode.NoContent)
                }
                get("/sync/changes") {
                    val p = call.principal<UserPrincipal>()!!
                    val since = call.request.queryParameters["since"]?.toLongOrNull() ?: 0L
                    val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 500
                    call.respond(sync.pull(p.userId, since, limit))
                }
                get("/settings") {
                    val member = call.subjectId()
                    val s = settingsRepo.get(member)
                    if (member == call.principal<UserPrincipal>()!!.userId) call.respond(s)
                    else call.respond(MemberSettings(
                        s.timeZone, s.units, s.hiddenFromCoaches, s.shareProgressPhotos,
                        MemberSettings.FastingDisplay(s.fasting.enabled && "fasting" !in s.hiddenFromCoaches),
                    ))
                }
                put("/settings") {
                    val p = call.principal<UserPrincipal>()!!
                    val settings = call.receive<UserSettings>()
                    settings.validationError()?.let { throw IllegalArgumentException(it) }
                    settingsRepo.put(p.userId, settings)
                    call.respond(settings)
                }
                // Only what's named, leaving everything else as it is now: what the website and the app use.
                put("/settings/changes") {
                    call.respond(settingsRepo.update(call.principal<UserPrincipal>()!!.userId, app.anvilfit.server.settings.SettingsChange.read(call.receive<JsonObject>())))
                }
                // Only the time zone (the app sets it from the phone's), leaving the other settings as they are.
                put("/settings/time-zone") {
                    val p = call.principal<UserPrincipal>()!!
                    val tz = knownZone(call.receive<TimeZoneUpdate>().timeZone) ?: throw IllegalArgumentException("unknown time zone")
                    call.respond(settingsRepo.update(p.userId) { it.copy(timeZone = tz) })
                }
                // The goal wizard: the targets these settings would give, without saving them.
                post("/goals/preview") {
                    val p = call.principal<UserPrincipal>()!!
                    val req = call.receive<app.anvilfit.server.dashboard.GoalPreviewRequest>()
                    req.settings.validationError()?.let { throw IllegalArgumentException(it) }
                    require(req.weightKg == null || req.weightKg in 20.0..400.0) { "weight must be between 20 and 400 kg" }
                    call.respond(withContext(Dispatchers.IO) { dashboard.preview(p.userId, req.settings, req.weightKg) })
                }
                get("/dashboard/day") {
                    val uid = call.subjectId()
                    val date = call.request.queryParameters["date"]?.let(LocalDate::parse)
                        ?: Clock.System.now().toLocalDateTime(TimeZone.of(settingsRepo.get(uid).timeZone)).date
                    call.respond(call.recordsView().second.day(uid, date))
                }
                get("/dashboard/workout") {
                    val detail = call.recordsView().second.workout(call.subjectId(), call.requireParam("id"))
                    if (detail == null) call.respond(HttpStatusCode.NotFound, ErrorResponse("no such workout")) else call.respond(detail)
                }
                // Personal records: fastest 1 km, 5 km… per sport, with how each got there.
                get("/personal-records") {
                    val uid = call.subjectId()
                    val me = call.principal<UserPrincipal>()!!.userId
                    val hidden = if (uid == me) emptySet() else settingsRepo.get(uid).kindsHiddenFromCoaches()
                    if (RecordKinds.EXERCISE_SESSION in hidden) {
                        call.respond(app.anvilfit.server.records.RecordsView(emptyList(), emptyList())); return@get
                    }
                    call.respond(withContext(Dispatchers.IO) {
                        tellRecords(uid, personalRecords.refresh(uid))
                        personalRecords.list(uid, hideActivity = RecordKinds.DISTANCE in hidden).let { if (uid == me) it else it.copy(excluded = emptyList()) }
                    })
                }
                post("/personal-records") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    val m = call.receive<app.anvilfit.server.records.ManualEffort>()
                    val (id, found) = personalRecords.addManual(me, m)
                    tellRecords(me, found)
                    call.respond(HttpStatusCode.Created, mapOf("id" to id))
                }
                // A hand-entered effort is deleted; a workout is left out of records (all its distances).
                delete("/personal-records/{id}") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    if (!personalRecords.remove(me, call.parameters["id"].orEmpty())) throw MissingException("no such record")
                    call.respond(HttpStatusCode.NoContent)
                }
                delete("/personal-records/excluded/{id}") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    if (!personalRecords.restore(me, call.parameters["id"].orEmpty())) throw MissingException("that workout isn't left out")
                    call.respond(HttpStatusCode.NoContent)
                }
                get("/dashboard/period") {
                    val uid = call.subjectId()
                    val from = LocalDate.parse(call.requireParam("from"))
                    val to = LocalDate.parse(call.requireParam("to"))
                    call.respond(call.recordsView().second.period(uid, from, to))
                }
                get("/energy/days") {
                    val uid = call.subjectId()
                    val from = LocalDate.parse(call.requireParam("from"))
                    val to = LocalDate.parse(call.requireParam("to"))
                    call.respond(call.recordsView().second.energyDays(uid, from, to))
                }
                get("/hr/insights") { call.respond(call.recordsView().second.hrInsights(call.subjectId())) }
                get("/hr/timeline") {
                    val uid = call.subjectId()
                    val from = Instant.parse(call.requireParam("from"))
                    val to = Instant.parse(call.requireParam("to"))
                    call.respond(call.recordsView().second.hrTimeline(uid, from, to))
                }
                get("/records") {
                    val uid = call.subjectId()
                    val kinds = call.requireParam("kinds").split(',').map { it.trim() }
                    require(kinds.all { it in RecordKinds.ALL }) { "unknown kind" }
                    val from = Instant.parse(call.requireParam("from"))
                    val to = Instant.parse(call.requireParam("to"))
                    var recs = call.recordsView().first.inRange(uid, kinds, from, to, limit = 5000)
                    val me = call.principal<UserPrincipal>()!!.userId
                    if (uid != me) { val s = settingsRepo.get(uid); val seed = accounts.routeZoneSeed(uid); recs = recs.map { it.routeFor(s, seed) } }
                    // ?routes=0: workouts without their GPS routes (~100 KB each), for lists and trends that
                    // only need times; GET /records/{id} still has the whole workout.
                    if (call.request.queryParameters["routes"] == "0") recs = recs.map { r ->
                        if (r.kind == RecordKinds.EXERCISE_SESSION && ("route" in r.payload || "routeZones" in r.payload))
                            r.copy(payload = JsonObject(r.payload - "route" - "routeZones")) else r
                    }
                    call.respond(recs)
                }
                // Another app's record the member edited: the app's own latest version, and undoing the edit.
                get("/records/{id}/source") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val v = id?.let { sync.sourceVersion(me, it) } ?: throw MissingException("the app's version of this entry wasn't kept")
                    call.respond(v)
                }
                post("/records/{id}/revert") {
                    val me = call.principal<UserPrincipal>()!!.userId
                    val id = call.parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val rec = id?.let { sync.revert(me, "user:$me", it) } ?: throw MissingException("the app's version of this entry wasn't kept")
                    call.respond(rec)
                }
                // One record (to open it from a summary). Same progress-photo rule as /records.
                get("/records/{id}") {
                    val uid = call.subjectId()
                    val me = call.principal<UserPrincipal>()!!.userId
                    val rec = call.recordsView().first.byId(uid, call.parameters["id"].orEmpty())
                        ?: throw MissingException("no such entry")
                    call.respond(if (uid != me) rec.routeFor(settingsRepo.get(uid), accounts.routeZoneSeed(uid)) else rec)
                }
                // A workout's route as a GPX file (with heart rate when there is some). Coaches get only what they may see.
                get("/records/{id}/gpx") {
                    val uid = call.subjectId()
                    val me = call.principal<UserPrincipal>()!!.userId
                    val (view, _) = call.recordsView()
                    var rec = view.byId(uid, call.parameters["id"].orEmpty())?.takeIf { it.kind == RecordKinds.EXERCISE_SESSION }
                        ?: throw MissingException("no such workout")
                    if (uid != me) rec = rec.routeFor(settingsRepo.get(uid), accounts.routeZoneSeed(uid))
                    val session = Payloads.decode(Payloads.Session.serializer(), rec)
                    if (session.route.isEmpty()) throw MissingException("this workout has no route")
                    val end = rec.endTime ?: session.route.last().t
                    val hr = view.inRange(uid, listOf(RecordKinds.HEART_RATE_SERIES), rec.startTime - 1.days, end)
                        .flatMap { Payloads.decode(Payloads.HeartRateSeries.serializer(), it).samples }
                        .filter { it.t >= rec.startTime && it.t <= end }
                    val name = (session.title ?: session.type.name.lowercase()).replace(Regex("[^A-Za-z0-9-]+"), "-").trim('-').ifEmpty { "workout" }
                    call.response.header(
                        HttpHeaders.ContentDisposition,
                        ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "$name-${rec.startTime.toString().take(10)}.gpx").toString(),
                    )
                    call.respondText(GpxWriter.write(session, rec.startTime, hr), ContentType.parse("application/gpx+xml"))
                }
                get("/account/export") {
                    val p = call.principal<UserPrincipal>()!!
                    val date = Clock.System.now().toLocalDateTime(TimeZone.UTC).date
                    call.response.header(
                        HttpHeaders.ContentDisposition,
                        ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "anvilfit-export-$date.zip").toString(),
                    )
                    call.respondOutputStream(ContentType.Application.Zip) {
                        withContext(Dispatchers.IO) { transfer.export(p.userId, this@respondOutputStream) }
                    }
                }
                post("/account/import/preview") {
                    val body = call.receiveChannel().toInputStream()
                    call.respond(withContext(Dispatchers.IO) { transfer.preview(body) })
                }
                // A workout from a GPX, TCX, KML, KMZ, FIT or GeoJSON file (raw bytes in the body).
                post("/import/route") {
                    val p = call.principal<UserPrincipal>()!!
                    val q = call.request.queryParameters
                    val bytes = withContext(Dispatchers.IO) {
                        call.receiveChannel().toInputStream().use { it.readNBytes(RouteFiles.MAX_BYTES + 1) }
                    }
                    if (bytes.size > RouteFiles.MAX_BYTES) throw RouteParseException("file is too large (max 50 MB)")
                    val result = withContext(Dispatchers.Default) {
                        routeImporter.import(
                            p.userId, q["filename"], bytes,
                            type = q["type"]?.takeIf { it.isNotBlank() }?.let { runCatching { ExerciseType.valueOf(it) }.getOrNull() ?: throw IllegalArgumentException("unknown workout type") },
                            title = q["title"],
                            start = q["start"]?.takeIf { it.isNotBlank() }?.let(Instant::parse),
                            duration = q["durationMin"]?.toDoubleOrNull()?.takeIf { it > 0 && it < 7 * 24 * 60 }?.minutes,
                            merge = q["merge"]?.toBooleanStrictOrNull() ?: false,
                        )
                    }
                    refreshRecords(p.userId)
                    call.respond(HttpStatusCode.Created, result)
                }
                post("/account/import") {
                    val p = call.principal<UserPrincipal>()!!
                    val q = call.request.queryParameters
                    val options = ImportOptions(
                        kinds = call.requireParam("kinds").split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
                        since = q["since"]?.takeIf { it.isNotBlank() }?.let(LocalDate::parse),
                        includeSettings = q["settings"]?.toBooleanStrictOrNull() ?: false,
                        includeFiles = q["files"]?.toBooleanStrictOrNull() ?: true,
                    )
                    val body = call.receiveChannel().toInputStream()
                    call.respond(withContext(Dispatchers.IO) { transfer.import(p.userId, body, options, quotaMbOf(p.userId) * 1_048_576L, instance.get().fileLimitMb) })
                    refreshRecords(p.userId)
                }
                post("/sync/changes") {
                    val p = call.principal<UserPrincipal>()!!
                    // BodyLimit checks nesting on application/json bytes. Do not let content
                    // negotiation select another JSON subtype or transcode after that check.
                    val type = call.request.contentType()
                    if (!type.match(ContentType.Application.Json) || !(type.parameter("charset") ?: "UTF-8").equals("UTF-8", true)) {
                        call.respond(HttpStatusCode.UnsupportedMediaType, ErrorResponse("expected UTF-8 application/json"))
                        return@post
                    }
                    val req = call.receive<PushRequest>()
                    if (req.changes.size > SyncRepository.MAX_PAGE) {
                        call.respond(HttpStatusCode.BadRequest, ErrorResponse("at most ${SyncRepository.MAX_PAGE} changes per push"))
                        return@post
                    }
                    val subject = call.subjectId()
                    if (subject == p.userId) {
                        val res = sync.push(p.userId, "user:${p.userId}", req.changes)
                        if (res.accepted.any { it.kind == RecordKinds.EXERCISE_SESSION }) refreshRecords(p.userId)
                        val created = res.newEntries()
                        if (created.isNotEmpty()) tell("member entries") {
                            val mine = settingsRepo.get(p.userId)
                            val hidden = mine.kindsHiddenFromCoaches()
                            notifications.memberEntries(p.userId, coachIds(p.userId), created.filter { it.kind !in hidden }, mine.shareProgressPhotos) { settingsRepo.get(it).mutedMemberKinds }
                        }
                        call.respond(res)
                        return@post
                    }
                    // A coach entering data for an assigned member: check-ins and progress photos only,
                    // stamped as theirs; they can change or delete only what they entered.
                    val tag = Payloads.coachTag(p.userId.toString())
                    val res = sync.push(subject, tag, req.changes)
                    tell("coach entries") { notifications.coachEntries(subject, p.userId, res.newEntries()) }
                    call.respond(res)
                }
            }
        }
    }
}

internal fun PushResponse.newEntries() = accepted.filter { !it.deleted && it.version == 1L && it.id !in unchanged }

/** What a coach may write into an assigned member's account. */
internal val COACH_WRITABLE = setOf(RecordKinds.BODY_MEASUREMENT, RecordKinds.PROGRESS_PHOTO)

@Serializable
data class FavouriteRequest(val entryId: String)

@Serializable
data class FavouriteCreated(val id: String)

class ForbiddenException(message: String) : Exception(message)
class MissingException(message: String, val code: String? = null) : Exception(message)

@Serializable
data class RegistrationStatus(val open: Boolean, val firstUser: Boolean, val demo: app.anvilfit.server.tools.DemoInfo? = null, val email: Boolean = false)

private fun ApplicationCall.requireAdmin(): UserPrincipal {
    val p = principal<UserPrincipal>()!!
    if (!p.isAdmin) throw ForbiddenException("admins only")
    return p
}

private fun ApplicationCall.requireStaff(): UserPrincipal {
    val p = principal<UserPrincipal>()!!
    if (!p.isStaff) throw ForbiddenException("admins and coaches only")
    return p
}

private fun ApplicationCall.requireParam(name: String): String =
    request.queryParameters[name] ?: throw IllegalArgumentException("missing query parameter '$name'")

/** A day as an instant (noon UTC), for notifications about a day rather than a moment. */
internal fun noonUtc(day: LocalDate): Instant = LocalDateTime(day, LocalTime(12, 0)).toInstant(TimeZone.UTC)

/**
 * A member's workout as a coach sees it: without the GPS route unless the member shares routes (all, or
 * this one with `"shareRoute": true`), and then without the parts near its start and end
 * (`routePrivacyM`), with `"routeZones"`: circles to draw where it was hidden, shifted by the member's
 * [seed] so they don't point at the places. `"routeHidden": true` tells the app there was a route.
 */
private fun app.anvilfit.core.sync.SyncRecord.routeFor(settings: app.anvilfit.core.model.UserSettings, seed: Long): app.anvilfit.core.sync.SyncRecord {
    if (kind != RecordKinds.EXERCISE_SESSION) return this
    // Zones are generated for this response only. Never echo stored coordinates from an old view.
    val payload = JsonObject(this.payload - "routeZones")
    if ("route" !in payload) return copy(payload = payload)
    if (!settings.shareRoutes && (payload["shareRoute"] as? JsonPrimitive)?.content != "true") {
        return copy(payload = JsonObject(payload - "route" + ("routeHidden" to JsonPrimitive(true))))
    }
    val route = (payload["route"] as? kotlinx.serialization.json.JsonArray)
        ?: return copy(payload = JsonObject(payload - "route"))
    fun num(p: kotlinx.serialization.json.JsonElement, k: String) = ((p as? JsonObject)?.get(k) as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
    val hidden = app.anvilfit.core.routes.RoutePrivacy.zones(route, settings.routePrivacyM, seed, { num(it, "lat") }, { num(it, "lon") })
    // "gap": the route went through a hidden part before this point, so no line is drawn to it.
    val shared = app.anvilfit.core.routes.RoutePrivacy.outside(route, hidden, { num(it, "lat") }, { num(it, "lon") }).flatMapIndexed { i, part ->
        if (i == 0) part else listOf(JsonObject((part.first() as JsonObject) + ("gap" to JsonPrimitive(true)))) + part.drop(1)
    }
    val zones = hidden.map { z ->
        // About a metre is plenty for drawing a circle.
        buildJsonObject { put("lat", Math.round(z.lat * 1e5) / 1e5); put("lon", Math.round(z.lon * 1e5) / 1e5); put("radiusM", z.radiusM) }
    }
    return copy(payload = JsonObject(payload + ("route" to kotlinx.serialization.json.JsonArray(shared)) +
        (if (zones.isEmpty()) emptyMap() else mapOf("routeZones" to kotlinx.serialization.json.JsonArray(zones)))))
}

/** Words for record kinds in push texts. */

/** A workout uses exercises members can't see. */
class ExerciseIsHidden(val names: List<String>) :
    Exception("members can't see ${names.joinToString(", ")}: show them in the library first, or take them out")
