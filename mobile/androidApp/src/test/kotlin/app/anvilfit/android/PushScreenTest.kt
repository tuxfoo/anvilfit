// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.push.appScreen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which app screen a push opens, from the website link the server puts in it (notificationUrl). */
class PushScreenTest {
    @Test
    fun `pages the app has open in the app`() {
        assertEquals("messages", appScreen("#/messages", "comment"))
        assertEquals("schedule", appScreen("#/schedule", "booking"))
        assertEquals("records", appScreen("#/records", "record"))
        assertEquals("workouts", appScreen("#/workouts?tab=programs", "coach_entry"))
        assertEquals("plans", appScreen("#/meal-plans", "coach_entry"))
        assertEquals("tasks", appScreen("#/today", "task"))
        assertEquals("groups", appScreen("#/groups", "group_chat"))
    }

    @Test
    fun `the rest open the website`() {
        assertNull(appScreen("#/members", "record"))
        assertNull(appScreen("#/today", "comment"))
        assertNull(appScreen("#/account", "test"))
    }
}
