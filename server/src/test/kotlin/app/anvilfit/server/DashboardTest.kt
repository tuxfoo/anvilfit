// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.model.UserSettings
import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.dashboard.DaySummary
import app.anvilfit.server.dashboard.EnergyDay
import app.anvilfit.server.dashboard.PeriodSummary
import app.anvilfit.server.dashboard.HrTimelineResponse
import app.anvilfit.server.db.Database
import app.anvilfit.server.tools.SeedFake
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DashboardTest {
    private lateinit var pg: EmbeddedPostgres
    private val email = "demo@example.com"
    private val password = "demo password 123"

    @BeforeAll
    fun setup() {
        pg = EmbeddedPostgres.start()
        Database.migrate(pg.postgresDatabase)
        SeedFake.run(pg.postgresDatabase, email, password, days = 120)
    }

    @AfterAll
    fun stop() = pg.close()

    private fun app(block: suspend (io.ktor.client.HttpClient, String) -> Unit) = testApplication {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = ""), pg.postgresDatabase) }
        val client = createClient { install(ContentNegotiation) { json() } }
        val token = client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json)
            setBody(LoginRequest(email, password, "test"))
        }.body<IssuedToken>().token
        block(client, token)
    }

    private val yesterday = Clock.System.now().toLocalDateTime(TimeZone.UTC).date.minus(DatePeriod(days = 1))

    @Test
    fun `a period adds up to its days`() = app { client, token ->
        val from = yesterday.minus(DatePeriod(days = 6))
        val p = client.get("/api/v1/dashboard/period?from=$from&to=$yesterday") { bearerAuth(token) }.body<PeriodSummary>()
        assertEquals(7, p.days)
        assertEquals(7, p.daily.size)
        val days = p.daily.map { d -> client.get("/api/v1/dashboard/day?date=${d.date}") { bearerAuth(token) }.body<DaySummary>() }
        // The same numbers as Today, day by day.
        for ((pd, day) in p.daily.zip(days)) {
            assertEquals(day.steps, pd.steps, "steps on ${pd.date}")
            assertEquals(day.intakeKcal, pd.intakeKcal ?: 0.0, 0.01, "intake on ${pd.date}")
            assertEquals(day.sleep?.minutes, pd.asleepMin, "sleep on ${pd.date}")
            assertEquals(day.restingHr, pd.restingHr, "resting HR on ${pd.date}")
            assertEquals(day.hydrationMl, pd.waterMl, 0.01, "water on ${pd.date}")
            // The adaptive TDEE starts 90 days before each request's first day and moves a limited amount a
            // day, so a day's estimate can differ by a fraction of a kcal between ranges; rounded, at most 1.
            val dayTarget = day.energy?.target?.targetKcal
            if (dayTarget == null) assertNull(pd.targetKcal, "target on ${pd.date}")
            else assertTrue(abs(dayTarget - (pd.targetKcal ?: Int.MIN_VALUE)) <= 1, "target on ${pd.date}: $dayTarget vs ${pd.targetKcal}")
        }
        assertEquals(days.sumOf { it.steps }, p.totalSteps)
        assertEquals(days.sumOf { it.sessions.size }, p.workoutCount)
        assertEquals(days.sumOf { it.distanceOnFootM }, p.distanceOnFootM, 1.0)
        assertEquals(p.workoutCount, p.workouts.sumOf { it.count })
        val fed = days.filter { it.intakeKcal > 0 }
        assertEquals(fed.size, p.foodDays)
        assertEquals(fed.map { it.intakeKcal }.average(), p.avgIntakeKcal!!, 0.01)
        assertNotNull(p.weightStartKg); assertNotNull(p.weightEndKg)

        // A year is fine; more than that, or backwards, isn't.
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/dashboard/period?from=${yesterday.minus(DatePeriod(days = 365))}&to=$yesterday") { bearerAuth(token) }.status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/v1/dashboard/period?from=${yesterday.minus(DatePeriod(days = 500))}&to=$yesterday") { bearerAuth(token) }.status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/v1/dashboard/period?from=$yesterday&to=$from") { bearerAuth(token) }.status)
    }

    @Test
    fun `day summary brings everything together`() = app { client, token ->
        val day = client.get("/api/v1/dashboard/day?date=$yesterday") { bearerAuth(token) }.body<DaySummary>()
        assertTrue(day.profileComplete)
        val energy = assertNotNull(day.energy)
        assertTrue(abs(energy.tdee.kcal - 2700) < 200, "tdee ${energy.tdee.kcal}")
        // -0.4 kg/week ≈ -440 kcal/day below TDEE
        assertTrue(abs(energy.target.targetKcal - (energy.tdee.kcal - 440)) < 2)
        assertTrue(day.intakeKcal > 1500)
        assertTrue(day.steps > 3000)
        assertNotNull(day.sleep)
        assertNotNull(day.restingHr)
        assertTrue(day.sessions.all { it.readOnly && it.avgHr != null })
        assertNotNull(day.latestWeightKg)
    }

    @Test
    fun `a workout's charts and heart-rate zones`() = app { client, token ->
        val days = ArrayList<DaySummary>()
        for (i in 0 until 7) days += client.get("/api/v1/dashboard/day?date=${yesterday.minus(DatePeriod(days = i))}") { bearerAuth(token) }.body<DaySummary>()
        val session = days.flatMap { it.sessions }.first { it.hasRoute }
        val d = client.get("/api/v1/dashboard/workout?id=${session.id}") { bearerAuth(token) }.body<app.anvilfit.core.hr.WorkoutDetail>()
        assertEquals(session.durationMin * 60, d.durationS.toLong(), "duration")
        assertTrue(abs(d.zones.sumOf { it.seconds } - d.durationS) <= 120, "zone time covers the workout")
        assertEquals(session.avgHr!!.toDouble(), d.avgHr!!.toDouble(), 3.0)
        assertTrue(d.heartRate.isNotEmpty() && d.elevation.isNotEmpty() && d.speed.isNotEmpty())
        assertTrue(d.splitsKm.isNotEmpty())
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/dashboard/workout?id=${java.util.UUID.randomUUID()}") { bearerAuth(token) }.status)
    }

    @Test
    fun `heart-rate feedback from the last weeks`() = app { client, token ->
        val insights = client.get("/api/v1/hr/insights") { bearerAuth(token) }.body<List<app.anvilfit.core.hr.Insight>>()
        val keys = insights.map { it.key }
        assertTrue(keys.any { it.startsWith("resting") }, "resting HR insight: $keys")
        assertTrue("activity-goal" in keys, "weekly minutes: $keys")
    }

    @Test
    fun `hr timeline for three days uses full points and for a month uses buckets`() = app { client, token ->
        val tz = TimeZone.UTC
        val to = yesterday.atStartOfDayIn(tz)
        val from3 = yesterday.minus(DatePeriod(days = 3)).atStartOfDayIn(tz)
        val three = client.get("/api/v1/hr/timeline?from=$from3&to=$to") { bearerAuth(token) }.body<HrTimelineResponse>()
        assertEquals(3 * 24 * 60, three.points.size)
        assertNull(three.buckets)
        assertTrue(three.sessions.isNotEmpty() && three.sleeps.isNotEmpty())
        assertEquals(5, three.zones.size)

        val from30 = yesterday.minus(DatePeriod(days = 30)).atStartOfDayIn(tz)
        val month = client.get("/api/v1/hr/timeline?from=$from30&to=$to") { bearerAuth(token) }.body<HrTimelineResponse>()
        assertTrue(month.points.isEmpty())
        assertEquals(30 * 48, month.buckets!!.size)
    }

    @Test
    fun `energy history has a value for each day`() = app { client, token ->
        val from = yesterday.minus(DatePeriod(days = 13))
        val days = client.get("/api/v1/energy/days?from=$from&to=$yesterday") { bearerAuth(token) }.body<List<EnergyDay>>()
        assertEquals(14, days.size)
        assertTrue(days.all { it.tdeeKcal != null && it.targetKcal != null && it.trendKg != null }, days.joinToString("\n"))
        // The fake user weighs in four days a week; the days between have the trend but no weigh-in.
        assertEquals(8, days.count { it.weightKg != null })
    }

    @Test
    fun `settings round trip and validation`() = app { client, token ->
        val s = client.get("/api/v1/settings") { bearerAuth(token) }.body<UserSettings>()
        val bad = client.put("/api/v1/settings") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(s.copy(timeZone = "Mars/Olympus"))
        }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        val ok = client.put("/api/v1/settings") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(s.copy(activityFactor = 1.5))
        }
        assertEquals(HttpStatusCode.OK, ok.status)
        assertEquals(1.5, client.get("/api/v1/settings") { bearerAuth(token) }.body<UserSettings>().activityFactor)
    }

    @Test
    fun `the goal wizard previews targets without saving them`() = app { client, token ->
        val saved = client.get("/api/v1/settings") { bearerAuth(token) }.body<app.anvilfit.core.model.UserSettings>()
        suspend fun preview(s: app.anvilfit.core.model.UserSettings, weightKg: Double? = null) = client.post("/api/v1/goals/preview") {
            bearerAuth(token); contentType(ContentType.Application.Json)
            setBody(app.anvilfit.server.dashboard.GoalPreviewRequest(s, weightKg))
        }
        val keep = preview(saved.copy(goals = saved.goals.copy(weeklyChangeKg = 0.0))).body<app.anvilfit.server.dashboard.GoalPreview>()
        val lose = preview(saved.copy(goals = saved.goals.copy(weeklyChangeKg = -0.5))).body<app.anvilfit.server.dashboard.GoalPreview>()
        assertNull(keep.missing)
        // Half a kilo a week is about 550 kcal a day less (unless the safety floor steps in).
        assertTrue(lose.target!!.targetKcal < keep.target!!.targetKcal)
        assertTrue(lose.target!!.floorApplied != null || kotlin.math.abs(keep.target!!.targetKcal - lose.target!!.targetKcal - 550) <= 2)
        // A weight entered in the wizard counts as today's weigh-in.
        assertTrue(preview(saved, weightKg = 150.0).body<app.anvilfit.server.dashboard.GoalPreview>().weightKg!! > keep.weightKg!!)
        // Without a profile there's nothing to work from.
        assertEquals("profile", preview(saved.copy(profile = null)).body<app.anvilfit.server.dashboard.GoalPreview>().missing)
        // Bad drafts are refused, and nothing was saved.
        assertEquals(HttpStatusCode.BadRequest, preview(saved.copy(goals = saved.goals.copy(weeklyChangeKg = -3.0))).status)
        assertEquals(HttpStatusCode.BadRequest, preview(saved, weightKg = 5.0).status)
        assertEquals(saved, client.get("/api/v1/settings") { bearerAuth(token) }.body<app.anvilfit.core.model.UserSettings>())
    }
}
