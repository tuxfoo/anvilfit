// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.food

import app.anvilfit.core.food.MealPlan
import app.anvilfit.core.food.MealPlans
import app.anvilfit.core.food.PlanDay
import app.anvilfit.core.food.PlanTotals
import app.anvilfit.server.coach.PersonRef
import app.anvilfit.server.db.toKotlin
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.sql.ResultSet
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Instant

@Serializable
data class MealPlanView(
    val id: String,
    val plan: MealPlan,
    /** Who wrote it, when that's someone else (a coach). */
    val createdBy: PersonRef? = null,
    val active: Boolean = false,
    val startDate: LocalDate? = null,
    val averageKcal: Double? = null,
    val updatedAt: Instant,
)

@Serializable
data class ActivePlanRequest(val planId: String? = null, val startDate: LocalDate? = null)

/** Gives a copy of a plan to a member the coach coaches, or to another coach. */
@Serializable
data class GivePlanRequest(val userId: String)

/** What the active plan has for one day. */
@Serializable
data class PlanDayView(
    val planId: String,
    val name: String,
    /** 0-based: Monday = 0 for a weekly plan. */
    val dayIndex: Int,
    val days: Int,
    val weekdays: Boolean,
    val day: PlanDay,
    val totals: PlanTotals,
)

class MealPlanException(message: String) : Exception(message)

/** Meal plans in an account, and the one its holder follows. Who may read or change them is decided by the caller. */
class MealPlanStore(private val ds: DataSource) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun list(owner: UUID, author: UUID? = null): List<MealPlanView> = ds.connection.use { c ->
        c.prepareStatement("$SELECT WHERE p.owner_id = ? AND (?::uuid IS NULL OR p.created_by = ?) ORDER BY lower(p.plan ->> 'name'), p.created_at").use { st ->
            st.setObject(1, owner); st.setObject(2, author); st.setObject(3, author)
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) rs.toView(owner) else null }.toList() }
        }
    }

    fun get(owner: UUID, id: UUID, author: UUID? = null): MealPlanView? = ds.connection.use { c ->
        c.prepareStatement("$SELECT WHERE p.owner_id = ? AND p.id = ? AND (?::uuid IS NULL OR p.created_by = ?)").use { st ->
            st.setObject(1, owner); st.setObject(2, id); st.setObject(3, author); st.setObject(4, author)
            st.executeQuery().use { rs -> if (rs.next()) rs.toView(owner) else null }
        }
    }

    fun create(owner: UUID, by: UUID, plan: MealPlan): MealPlanView {
        check(plan)
        val id = UUID.randomUUID()
        ds.connection.use { c ->
            val n = c.prepareStatement("SELECT count(*) FROM meal_plans WHERE owner_id = ?").use { st ->
                st.setObject(1, owner); st.executeQuery().use { it.next(); it.getInt(1) }
            }
            if (n >= MAX_PLANS) throw MealPlanException("an account can keep $MAX_PLANS meal plans at most")
            c.prepareStatement("INSERT INTO meal_plans (id, owner_id, created_by, plan) VALUES (?, ?, ?, ?::jsonb)").use { st ->
                st.setObject(1, id); st.setObject(2, owner); st.setObject(3, by); st.setString(4, json.encodeToString(MealPlan.serializer(), clean(plan)))
                st.executeUpdate()
            }
        }
        return get(owner, id)!!
    }

    fun update(owner: UUID, id: UUID, plan: MealPlan): MealPlanView? {
        check(plan)
        val n = ds.connection.use { c ->
            c.prepareStatement("UPDATE meal_plans SET plan = ?::jsonb, updated_at = now() WHERE owner_id = ? AND id = ?").use { st ->
                st.setString(1, json.encodeToString(MealPlan.serializer(), clean(plan))); st.setObject(2, owner); st.setObject(3, id)
                st.executeUpdate()
            }
        }
        return if (n == 0) null else get(owner, id)
    }

    /** Deleting the followed plan stops following it. */
    fun delete(owner: UUID, id: UUID): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM meal_plans WHERE owner_id = ? AND id = ?").use { st ->
            st.setObject(1, owner); st.setObject(2, id); st.executeUpdate() > 0
        }
    }

    /** A copy of [from]'s plan [id] in [to]'s account, written by [by]. Null if there's no such plan. */
    fun copy(from: UUID, id: UUID, to: UUID, by: UUID): MealPlanView? {
        val plan = get(from, id)?.plan ?: return null
        return create(to, by, plan)
    }

    /** Follow [planId] from [start] (null: stop following a plan). */
    fun setActive(owner: UUID, planId: UUID?, start: LocalDate?) {
        ds.connection.use { c ->
            if (planId == null) {
                c.prepareStatement("DELETE FROM meal_plan_active WHERE user_id = ?").use { st -> st.setObject(1, owner); st.executeUpdate() }
                return
            }
            requireNotNull(start) { "a start date is needed" }
            if (get(owner, planId) == null) throw MealPlanException("no such meal plan")
            c.prepareStatement(
                """
                INSERT INTO meal_plan_active (user_id, plan_id, start_date) VALUES (?, ?, ?)
                ON CONFLICT (user_id) DO UPDATE SET plan_id = EXCLUDED.plan_id, start_date = EXCLUDED.start_date
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, owner); st.setObject(2, planId); st.setObject(3, java.time.LocalDate.parse(start.toString()))
                st.executeUpdate()
            }
        }
    }

    /** What the followed plan has for [date], or null (no plan, or before its start). */
    fun dayOf(owner: UUID, date: LocalDate, author: UUID? = null): PlanDayView? {
        val active = list(owner, author).firstOrNull { it.active } ?: return null
        val index = MealPlans.dayIndex(active.plan, active.startDate ?: return null, date) ?: return null
        val day = active.plan.days[index]
        return PlanDayView(active.id, active.plan.name, index, active.plan.days.size, active.plan.weekdays, day, MealPlans.totals(day))
    }

    private fun check(plan: MealPlan) {
        plan.validationError()?.let { throw MealPlanException(it) }
    }

    /** Trims names and drops empty notes and amounts, so stored plans stay tidy. */
    private fun clean(plan: MealPlan) = plan.copy(
        name = plan.name.trim(),
        description = plan.description.trim(),
        days = plan.days.map { d ->
            d.copy(
                note = d.note?.trim()?.ifEmpty { null },
                meals = d.meals.map { m ->
                    m.copy(note = m.note?.trim()?.ifEmpty { null }, items = m.items.map { it.copy(name = it.name.trim(), amount = it.amount?.trim()?.ifEmpty { null }) })
                },
            )
        },
    )

    private fun ResultSet.toView(owner: UUID): MealPlanView {
        val plan = json.decodeFromString(MealPlan.serializer(), getString("plan"))
        val by = getObject("created_by", UUID::class.java)
        return MealPlanView(
            id = getObject("id", UUID::class.java).toString(),
            plan = plan,
            createdBy = if (by != null && by != owner) PersonRef(by.toString(), getString("email") ?: "", getString("display_name") ?: "") else null,
            active = getObject("start_date") != null,
            startDate = getDate("start_date")?.toLocalDate()?.let { LocalDate.parse(it.toString()) },
            averageKcal = MealPlans.averageKcal(plan),
            updatedAt = getTimestamp("updated_at").toKotlin(),
        )
    }

    companion object {
        const val MAX_PLANS = 200
        private const val SELECT = """
            SELECT p.id, p.plan, p.created_by, p.updated_at, u.email, u.display_name, a.start_date
            FROM meal_plans p
            LEFT JOIN users u ON u.id = p.created_by
            LEFT JOIN meal_plan_active a ON a.plan_id = p.id AND a.user_id = p.owner_id"""
    }
}
