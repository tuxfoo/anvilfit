// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.addTo
import app.anvilfit.android.net.removeFrom
import app.anvilfit.android.net.setTo
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/** What PUT /settings/changes is sent (the server's side is SettingsChangesTest). */
class SettingsChangeBodyTest {
    @Test
    fun `a change names only itself`() {
        assertEquals("""{"set":{"shareRoutes":true}}""", setTo("shareRoutes", JsonPrimitive(true)).toString())
        assertEquals("""{"set":{"goalWeightKg":null}}""", setTo("goalWeightKg", JsonNull).toString())
        assertEquals("""{"add":{"hiddenFromCoaches":["food"]}}""", addTo("hiddenFromCoaches", "food").toString())
        assertEquals("""{"remove":{"hiddenFromCoaches":["food"]}}""", removeFrom("hiddenFromCoaches", "food").toString())
    }
}
