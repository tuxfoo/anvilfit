// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.NotificationRow
import app.anvilfit.android.net.PersonRefRow
import app.anvilfit.android.ui.NotificationTarget
import app.anvilfit.android.ui.facts
import app.anvilfit.android.ui.notificationTarget
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** Where tapping a bell item goes on the phone (like the website's openNotification). */
class NotificationTargetTest {
    private val me = PersonRefRow("me", "me@example.com", "Me")
    private val coach = PersonRefRow("coach", "coach@example.com", "")
    private val sam = PersonRefRow("sam", "sam@example.com", "Sam")
    private val zone = ZoneId.of("Pacific/Auckland")
    private val today = LocalDate.of(2026, 12, 13)

    private fun n(type: String, kind: String? = null, member: PersonRefRow = me, actor: PersonRefRow? = coach, start: String? = null, record: String? = "r1") =
        NotificationRow("n", type, member, actor, kind, record, start?.let(Instant::parse), updatedAt = Instant.parse("2026-12-13T00:00:00Z"))

    private fun target(row: NotificationRow) = notificationTarget(row, "me", "acc", zone, today)

    @Test
    fun `screens the app has`() {
        assertEquals(NotificationTarget.App("messages:acc/coach"), target(n("comment", "message")))
        assertEquals(NotificationTarget.App("groups:acc"), target(n("group_chat", "group_chat")))
        assertEquals(NotificationTarget.App("schedule:acc"), target(n("booking", "session_moved")))
        assertEquals(NotificationTarget.App("workouts:acc"), target(n("coach_entry", "program")))
        assertEquals(NotificationTarget.App("plans:acc"), target(n("coach_entry", "meal_plan")))
        assertEquals(NotificationTarget.App("records:acc"), target(n("record", "exercise_session", actor = me)))
        assertEquals(NotificationTarget.App("tasks:acc"), target(n("task", "task")))
    }

    @Test
    fun `today's day thread and announcements are on Home`() {
        assertEquals(NotificationTarget.Home, target(n("comment", "day", start = "2026-12-13T12:00:00Z")))
        assertEquals(NotificationTarget.Home, target(n("announcement", "announcement")))
    }

    @Test
    fun `the rest open the website`() {
        assertEquals(NotificationTarget.Web("#/today?date=2026-12-10&thread=1"), target(n("comment", "day", start = "2026-12-10T12:00:00Z")))
        // A workout late on the 12th UTC is the 13th in Auckland: the member's own day.
        assertEquals(NotificationTarget.Web("#/log?date=2026-12-13&open=r1"), target(n("comment", "exercise_session", start = "2026-12-12T20:00:00Z")))
        assertEquals(NotificationTarget.Web("#/today?mood=r1"), target(n("reaction", "mood")))
        assertEquals(NotificationTarget.Web("#/members"), target(n("member_entry", "nutrition", member = sam, actor = sam)))
        assertEquals(NotificationTarget.Web("#/admin?tab=reports"), target(n("report", "report", member = sam)))
    }

    @Test
    fun `worded from the reader's side`() {
        val f = n("comment", "exercise_session", member = sam, actor = sam).facts("me")
        assertEquals(false, f.mine); assertEquals(true, f.own); assertEquals("Sam", f.member)
        assertEquals("coach@example.com", n("comment", "day").facts("me").actor)
        assertEquals(true, n("comment", "day").facts("me").mine)
    }
}
