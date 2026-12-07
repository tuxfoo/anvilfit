// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.coach

import app.anvilfit.core.activity.SessionMetrics
import app.anvilfit.core.model.SHARE_CATEGORIES
import app.anvilfit.core.model.kindsHiddenFromCoaches
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.dashboard.RecordQueries
import app.anvilfit.server.settings.SettingsRepository
import app.anvilfit.server.tasks.DayData
import app.anvilfit.server.tasks.Tasks
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * One member's last [days] days at a glance, for their coach. A number is null when the member
 * doesn't share that kind of data with coaches ([notShared] says which).
 */
@Serializable
data class MemberSummary(
    val member: PersonRef,
    val from: String,
    val to: String,
    /** Days of this coach's tasks ticked off (by hand or automatically), and how many there were. */
    val tasksDone: Int,
    val tasksTotal: Int,
    val workouts: Int?,
    val workoutMinutes: Int?,
    /** Days with at least one food entry. */
    val foodDays: Int?,
    /** Average over the days that have step data. */
    val avgSteps: Int?,
    /** The latest entry among workouts, food, check-ins and steps it may see. */
    val lastEntry: Instant?,
    val notShared: List<String>,
)

class CoachOverview(
    private val queries: RecordQueries,
    private val tasks: Tasks,
    private val settings: SettingsRepository,
    private val dayData: (UUID, LocalDate, TimeZone) -> DayData,
) {
    fun summaries(coach: UUID, members: List<PersonRef>, days: Int): List<MemberSummary> = members.map { m ->
        val id = UUID.fromString(m.id)
        val s = settings.get(id)
        val tz = TimeZone.of(s.timeZone)
        val today = Clock.System.now().toLocalDateTime(tz).date
        val from = today.minus(DatePeriod(days = days - 1))
        val hidden = s.kindsHiddenFromCoaches()
        val view = queries.hiding(hidden, Payloads.coachTag(coach.toString()))
        val recs = view.inRange(
            id, listOf(RecordKinds.EXERCISE_SESSION, RecordKinds.NUTRITION, RecordKinds.STEPS, RecordKinds.BODY_MEASUREMENT),
            from.atStartOfDayIn(tz), today.plus(DatePeriod(days = 1)).atStartOfDayIn(tz),
        )
        var done = 0; var total = 0
        var d = from
        while (d <= today) {
            val day = d
            for (t in tasks.day(id, day, withPersonal = false) { dayData(id, it, tz) }.filter { it.task.createdBy?.id == coach.toString() }) {
                total++; if (t.done) done++
            }
            d = d.plus(DatePeriod(days = 1))
        }
        val shown = { kind: String -> kind !in hidden }
        val workouts = recs.filter { it.kind == RecordKinds.EXERCISE_SESSION }
        val stepRecs = recs.filter { it.kind == RecordKinds.STEPS }.map(Payloads::steps)
        val stepsByDay = generateSequence(from) { it.plus(DatePeriod(days = 1)) }.takeWhile { it <= today }
            .associateWith { day -> SessionMetrics.stepsBetween(day.atStartOfDayIn(tz), day.plus(DatePeriod(days = 1)).atStartOfDayIn(tz), stepRecs) }
            .filterValues { it > 0 }
        MemberSummary(
            member = m, from = from.toString(), to = today.toString(), tasksDone = done, tasksTotal = total,
            workouts = workouts.size.takeIf { shown(RecordKinds.EXERCISE_SESSION) },
            workoutMinutes = workouts.sumOf { ((it.endTime ?: it.startTime) - it.startTime).inWholeMinutes.toInt() }.takeIf { shown(RecordKinds.EXERCISE_SESSION) },
            foodDays = recs.filter { it.kind == RecordKinds.NUTRITION }.map { it.startTime.toLocalDateTime(tz).date }.distinct().size.takeIf { shown(RecordKinds.NUTRITION) },
            avgSteps = stepsByDay.values.takeIf { it.isNotEmpty() && shown(RecordKinds.STEPS) }?.let { (it.sum() / it.size).toInt() },
            lastEntry = recs.maxOfOrNull { it.startTime },
            notShared = SHARE_CATEGORIES.keys.filter { it in s.hiddenFromCoaches },
        )
    }
}
