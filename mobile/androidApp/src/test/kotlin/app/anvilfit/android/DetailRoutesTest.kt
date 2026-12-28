// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DetailRoutesTest {
    @Test fun adminRoute() {
        val route = AdminRoute("gym/a+b", AdminSection.REPORTS)
        assertEquals(route, AdminRoute.parse(route.screen()))
        assertNull(AdminRoute.parse("admin:gym/UNKNOWN"))
        assertNull(AdminRoute.parse("admin:/USERS"))
    }

    @Test fun memberWorkoutRoundTrip() {
        val route = MemberDetailRoute("account", "member", "workouts", "watch/a+b %2F", ZoneId.of("America/Argentina/Buenos_Aires"))
        assertEquals(route, MemberDetailRoute.parse(route.screen()))
    }

    @Test fun malformedMemberRoutes() {
        assertNull(MemberDetailRoute.parse("memberdetail:a/m/workouts"))
        assertNull(MemberDetailRoute.parse("memberdetail:a/m/workouts/watch/1/UTC"))
        assertNull(MemberDetailRoute.parse("memberdetail:a/m/workouts/%xx/UTC"))
        assertNull(MemberDetailRoute.parse("memberdetail:a/m/workouts/key/Invalid"))
    }

    @Test fun taskRoundTrip() {
        val screen = "tasks:" + routeParts("account", "2026-12-26", "task/a+b")
        assertEquals(listOf("account", "2026-12-26", "task/a+b"), taskRouteParts(screen))
        assertEquals(listOf("account"), taskRouteParts("tasks:account"))
        assertNull(taskRouteParts("tasks:account/bad-date/id"))
    }

    @Test fun coachTaskRoutes() {
        for (route in listOf(CoachTaskRoute("a"), CoachTaskRoute("a", "m/+"), CoachTaskRoute("a", task = "id/a+b %2F"))) {
            assertEquals(route, CoachTaskRoute.parse(route.screen()))
        }
        assertNull(CoachTaskRoute.parse("givetask:a/edit/"))
        assertNull(CoachTaskRoute.parse("givetask:a/no/t"))
        assertNull(CoachTaskRoute.parse("givetask:a/%zz"))
        assertNull(CoachTaskRoute.parse("tasks:a"))
    }

    @Test fun memberTaskKeepsDateZoneAndSubject() {
        val route = MemberDetailRoute("a", "m", "tasks", "2026-12-28/id/a+b", ZoneId.of("Pacific/Auckland"))
        assertEquals(route, MemberDetailRoute.parse(route.screen()))
        assertNull(MemberDetailRoute.parse(route.copy(key = "bad-date/id").screen()))
        assertNull(MemberDetailRoute.parse(route.copy(key = "2026-12-28/").screen()))
    }
}
