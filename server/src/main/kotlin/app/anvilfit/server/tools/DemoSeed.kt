// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.tools

import app.anvilfit.core.energy.GoalSettings
import app.anvilfit.core.energy.Sex
import app.anvilfit.core.fake.FakeDataGenerator
import app.anvilfit.core.fake.FakeSync
import app.anvilfit.core.model.ProfileSettings
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.model.UserSettings
import app.anvilfit.server.Config
import app.anvilfit.server.admin.Branding
import app.anvilfit.server.admin.InstanceSettings
import app.anvilfit.server.admin.InstanceSettingsRepository
import app.anvilfit.server.auth.Accounts
import app.anvilfit.server.auth.Role
import app.anvilfit.server.coach.CoachAssignments
import app.anvilfit.server.comments.CommentInput
import app.anvilfit.server.comments.Comments
import app.anvilfit.server.comments.Conversations
import app.anvilfit.server.settings.SettingsRepository
import app.anvilfit.server.sync.SyncRepository
import app.anvilfit.server.tasks.AnnouncementInput
import app.anvilfit.server.tasks.AutoCheck
import app.anvilfit.server.tasks.DayData
import app.anvilfit.server.tasks.GroupInput
import app.anvilfit.server.tasks.Measure
import app.anvilfit.server.tasks.NewTask
import app.anvilfit.server.tasks.Repeat
import app.anvilfit.server.tasks.ResultRequest
import app.anvilfit.server.tasks.TaskPart
import app.anvilfit.server.tasks.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

@Serializable
data class DemoLogin(val email: String, val name: String, val role: String, val about: String)

/** What the sign-in page of a demo server shows: the shared accounts and their password. */
@Serializable
data class DemoInfo(val password: String, val accounts: List<DemoLogin>)

/**
 * A public demo server (ANVILFIT_DEMO=true) for testers and app reviewers: **wipes the whole server**,
 * then fills it with a made-up gym: an admin, a coach, and four members with 90 days of fake data,
 * a group, tasks (with past results), an announcement, messages and a comment. Run it nightly.
 * Everyone and everything here is invented; no real data is ever used.
 */
object DemoSeed {
    const val DOMAIN = "demo.example"
    const val PASSWORD = "anvilfit demo"

    private data class Person(val key: String, val name: String, val role: Role, val about: String, val seed: Long, val sex: Sex, val born: Int, val heightCm: Double, val startKg: Double, val tdee: Double)

    private val people = listOf(
        Person("admin", "Alex (demo admin)", Role.ADMIN, "Runs the server: branding, sign-ups, accounts, reports", 11, Sex.FEMALE, 1984, 168.0, 66.0, 2200.0),
        Person("coach", "Sam (demo coach)", Role.COACH, "Coaches the four members: tasks, announcements, messages", 12, Sex.MALE, 1990, 182.0, 84.0, 2700.0),
        Person("riley", "Riley (demo)", Role.MEMBER, "Member losing weight, in the 12-week program", 21, Sex.MALE, 1986, 178.0, 92.0, 2700.0),
        Person("jordan", "Jordan (demo)", Role.MEMBER, "Member training for a 10 km run", 22, Sex.FEMALE, 1995, 165.0, 63.0, 2300.0),
        Person("casey", "Casey (demo)", Role.MEMBER, "Member, newer to the gym", 23, Sex.FEMALE, 1979, 160.0, 78.0, 2100.0),
        Person("morgan", "Morgan (demo)", Role.MEMBER, "Member keeping fit", 24, Sex.MALE, 1968, 175.0, 81.0, 2400.0),
    )

    val info = DemoInfo(PASSWORD, people.map { DemoLogin("${it.key}@$DOMAIN", it.name, it.role.name.lowercase(), it.about) })

    fun isShared(email: String) = email.trim().lowercase().endsWith("@$DOMAIN")

    fun run(ds: DataSource, config: Config, days: Int = 90) {
        check(config.demo) { "seed-demo wipes the whole server: it only runs with ANVILFIT_DEMO=true" }
        wipe(ds)
        // The wipe empties the bundled exercise library too; a running server only loads it at start.
        app.anvilfit.server.exercises.ExerciseLibrary(ds).seed()
        val accounts = Accounts(ds, registrationOpen = { true }, tokenLifetime = 1.days)
        val settings = SettingsRepository(ds)
        val sync = SyncRepository(ds)
        val zone = TimeZone.of(config.demoTimeZone)
        val now = Clock.System.now()
        val today = now.toLocalDateTime(zone).date
        val ids = people.associate { p ->
            // Not agreed to the community rules: the first tester sees that step, as a new member would.
            val id = accounts.register("${p.key}@$DOMAIN", PASSWORD, p.name)
            if (p.role == Role.COACH) accounts.setRole(id, Role.COACH)
            settings.put(id, UserSettings(
                profile = ProfileSettings(p.sex, LocalDate(p.born, 3, 15), p.heightCm),
                goals = GoalSettings(weeklyChangeKg = if (p.key == "riley" || p.key == "casey") -0.4 else 0.0),
                timeZone = zone.id,
            ))
            val data = FakeDataGenerator(seed = p.seed, timeZone = zone).generate(
                today.minus(DatePeriod(days = days - 1)), days,
                trueTdee = p.tdee, dailyDeficit = if (p.key == "riley" || p.key == "casey") 400.0 else 0.0, startWeightKg = p.startKg,
                weighInDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY),
            )
            // Today only up to now: no dinner eaten or heart rate read before it happens.
            FakeSync.changes(data).filter { it.startTime <= now }.chunked(SyncRepository.MAX_PAGE).forEach { batch ->
                val res = sync.push(id, "seed", batch)
                check(res.rejected.isEmpty()) { "seed rejected: ${res.rejected.first()}" }
            }
            if (p.role == Role.MEMBER) {
                // Hours asleep by the day woken up, so moods follow the nights as they would.
                // Overlapping pieces (the watch re-records some) count once.
                val slept = data.sleep.groupBy { it.end.toLocalDateTime(zone).date }.mapValues { (_, nights) ->
                    var minutes = 0L; var until: kotlin.time.Instant? = null
                    for (n in nights.sortedBy { it.start }) {
                        val from = until?.let { maxOf(it, n.start) } ?: n.start
                        if (n.end > from) minutes += (n.end - from).inWholeMinutes
                        until = until?.let { maxOf(it, n.end) } ?: n.end
                    }
                    minutes / 60.0
                }
                moodCheckIns(sync, id, p.seed, today, days.coerceAtMost(60), zone, now, slept)
            }
            p.key to id
        }
        val admin = ids.getValue("admin"); val coach = ids.getValue("coach")
        val members = listOf("riley", "jordan", "casey", "morgan").map(ids::getValue)
        val (riley, jordan, casey, morgan) = members

        InstanceSettingsRepository(ds, InstanceSettings()).put(
            InstanceSettings(
                registrationOpen = true,
                branding = Branding(name = "Demo Gym", welcome = "Members: sign in with the email you gave at the front desk.", accentColor = "#2f6f4f"),
            ),
            admin,
        )
        val coaching = CoachAssignments(ds)
        members.forEach { coaching.assign(coach, it, admin) }

        val tasks = Tasks(ds)
        val group = tasks.createGroup(coach, GroupInput("12-week program", listOf(riley, jordan, casey).map(UUID::toString), listOf(coach.toString())), { true }, { true })
        val inGroup = listOf(group.id)
        fun daysAgo(n: Int) = today.minus(DatePeriod(days = n))
        tasks.create(coach, NewTask("8,000 steps", groupIds = inGroup, date = daysAgo(21).toString(), repeat = Repeat.DAILY, auto = AutoCheck("steps", 8000))) { true }
        val meals = tasks.create(coach, NewTask("Log every meal", "Breakfast, lunch, dinner and snacks: a rough entry beats none.", groupIds = inGroup, date = daysAgo(14).toString(), repeat = Repeat.DAILY)) { true }.first
        val mobility = tasks.create(coach, NewTask(
            "20 min mobility", "Hip openers, couch stretch, **90/90** (2 × 1 min each side).",
            memberIds = listOf(riley, morgan).map(UUID::toString), date = daysAgo(14).toString(), repeat = Repeat.WEEKDAYS,
        )) { true }.first
        val plank = tasks.create(coach, NewTask(
            "Plank test", "Hold a forearm plank as long as you can with good form.",
            groupIds = inGroup, date = daysAgo(35).toString(), repeat = Repeat.WEEKLY, measure = Measure("time", better = "higher"),
        )) { true }.first
        tasks.create(coach, NewTask(
            "Monthly fitness test", "Warm up first. Record what you managed; it's about your own progress.",
            memberIds = members.map(UUID::toString), date = today.toString(),
            parts = listOf(
                TaskPart(title = "1 km run", measure = Measure("time", better = "lower")),
                TaskPart(title = "Squats in 2 minutes", measure = Measure("reps", timerSeconds = 120)),
                TaskPart(title = "Cool-down stretch"),
            ),
        )) { true }
        val pullUps = tasks.createOwn(riley, NewTask("Pull-ups", date = daysAgo(14).toString(), repeat = Repeat.DAYS, weekdays = listOf(1, 3, 5), measure = Measure("reps")))

        // Some history, so streaks, "last time" and "best" have something to show.
        val noData: (LocalDate) -> DayData = { DayData(0, 0) }
        fun instanceOn(member: UUID, taskId: String, day: LocalDate) =
            tasks.day(member, day, data = noData).firstOrNull { it.task.id == taskId }?.id?.let(UUID::fromString)
        for (m in listOf(riley, jordan, casey)) for (n in 1..6) {
            if (m == casey && n % 3 == 0) continue
            instanceOn(m, meals.id, daysAgo(n))?.let { tasks.setDone(m, it, true) }
        }
        for (n in 1..5) instanceOn(riley, mobility.id, daysAgo(n))?.let { tasks.setDone(riley, it, true) }
        for ((i, m) in listOf(riley, jordan, casey).withIndex()) for (w in 4 downTo 1) {
            instanceOn(m, plank.id, daysAgo(w * 7))?.let { tasks.record(m, it, ResultRequest(value = 60.0 + i * 25 + (4 - w) * 12)) }
        }
        var d = daysAgo(13)
        var reps = 6.0
        while (d < today) {
            if (d.dayOfWeek.ordinal in setOf(0, 2, 4)) instanceOn(riley, pullUps.id, d)?.let { tasks.record(riley, it, ResultRequest(value = reps)); reps += 1 }
            d = d.plus(DatePeriod(days = 1))
        }

        tasks.announce(coach, AnnouncementInput(
            "Welcome to the **12-week program**! Each week has a plank test, and there's a fitness test today. Message me any time.",
            groupIds = inGroup,
        )) { true }
        // The group's chat, with a little going on.
        val chat = app.anvilfit.server.groupchat.GroupChat(ds)
        chat.setEnabled(coach, UUID.fromString(group.id), true)
        chat.access(coach, UUID.fromString(group.id))?.let { a ->
            val hello = chat.add(a, coach, app.anvilfit.server.groupchat.ChatInput("Welcome to the group chat! Share wins, questions and plans for training together."))
            chat.react(hello, jordan, "👏", true); chat.react(hello, riley, "💪", true)
            val run = chat.add(a, jordan, app.anvilfit.server.groupchat.ChatInput("Anyone keen for an easy 5 km on Saturday morning? Meeting at the park gates, 8:00."))
            chat.add(a, riley, app.anvilfit.server.groupchat.ChatInput("I'm in! Slow pace please 😅"), parent = run)
            chat.add(a, casey, app.anvilfit.server.groupchat.ChatInput("Maybe, if my knee's OK."), parent = run)
            chat.react(run, riley, "🔥", true)
        }
        val comments = Comments(ds)
        val conversations = Conversations(ds, comments)
        conversations.getOrCreate(coach, riley).let { c ->
            comments.add(riley, c, coach, CommentInput("Hi Riley, how did the long run feel on Saturday?"))
            comments.add(riley, c, riley, CommentInput("Good! Legs were tired by the end. Same time on Friday?"))
            comments.add(riley, c, coach, CommentInput("Sure, Friday **7:00** works. Bring your running shoes."))
        }
        conversations.getOrCreate(coach, jordan).let { c ->
            comments.add(jordan, c, jordan, CommentInput("Could we add some hill sessions before the 10 km?"))
        }
        latestWorkout(ds, jordan)?.let { comments.add(jordan, it, coach, CommentInput("Nice even pace on this one 👏")) }
        println("Demo server reset: ${people.size} accounts (password \"$PASSWORD\"), $days days of fake data each.")
    }

    /** Mood check-ins (made in AnvilFit, as on Today) on most evenings, so the Mood page has a story. */
    private fun moodCheckIns(sync: SyncRepository, member: UUID, seed: Long, today: LocalDate, days: Int, zone: TimeZone, now: kotlin.time.Instant, slept: Map<LocalDate, Double>) {
        val random = kotlin.random.Random(seed)
        val symptoms = listOf("headache", "sore legs", "tired", "stiff back", "low appetite")
        val changes = (days - 1 downTo 0).mapNotNull { n ->
            if (random.nextInt(10) < 2) return@mapNotNull null // a few days skipped, as people do
            val day = today.minus(DatePeriod(days = n))
            val at = kotlinx.datetime.LocalDateTime(day, kotlinx.datetime.LocalTime(20, random.nextInt(60))).toInstant(zone)
            if (at > now) return@mapNotNull null
            // Better after a good night and on weekends, with some days off either way; energy and
            // stress follow the mood.
            val weekend = day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY
            val night = slept[day]
            val rested = when { night == null -> 0; night >= 7.5 -> 1; night < 6.5 -> -1; else -> 0 }
            val noise = when (random.nextInt(5)) { 0 -> -1; 4 -> 1; else -> 0 }
            val mood = (3 + rested + (if (weekend) 1 else 0) + noise).coerceIn(1, 5)
            val payload = Payloads.Mood(
                mood = mood,
                energy = (mood + random.nextInt(-1, 2)).coerceIn(1, 5),
                stress = (6 - mood + random.nextInt(-1, 1)).coerceIn(1, 5),
                symptoms = if (mood <= 2) listOf(symptoms[random.nextInt(symptoms.size)]) else emptyList(),
            )
            SyncChange(
                id = UUID.randomUUID().toString(), kind = RecordKinds.MOOD,
                provenance = Provenance(Provenance.ORIGIN_ANVILFIT, clientRecordId = UUID.randomUUID().toString()),
                startTime = at, payload = Payloads.encode(Payloads.Mood.serializer(), payload),
            )
        }
        val res = sync.push(member, "seed", changes)
        check(res.rejected.isEmpty()) { "seed rejected: ${res.rejected.first()}" }
    }

    /** Empties every table but the migration history and the shared food-barcode cache. */
    private fun wipe(ds: DataSource) = ds.connection.use { c ->
        val tables = c.createStatement().use { st ->
            st.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE'").use { rs ->
                buildList { while (rs.next()) add(rs.getString(1)) }
            }
        }.filter { it !in setOf("flyway_schema_history", "food_products") }
        c.createStatement().use { it.execute("TRUNCATE ${tables.joinToString { "\"$it\"" }} CASCADE") }
    }

    private fun latestWorkout(ds: DataSource, member: UUID): UUID? = ds.connection.use { c ->
        c.prepareStatement("SELECT id FROM records WHERE user_id = ? AND kind = '${app.anvilfit.core.sync.RecordKinds.EXERCISE_SESSION}' AND NOT deleted ORDER BY start_time DESC LIMIT 1").use { st ->
            st.setObject(1, member)
            st.executeQuery().use { if (it.next()) it.getObject(1, UUID::class.java) else null }
        }
    }
}
