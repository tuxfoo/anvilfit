// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.addTo
import app.anvilfit.android.net.removeFrom
import app.anvilfit.android.net.setTo
import app.anvilfit.android.ui.EmailChange
import app.anvilfit.android.ui.goalChange
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** What PUT /settings/changes is sent (the server's side is SettingsChangesTest). */
class SettingsChangeBodyTest {
    @Test
    fun `email edits merge just the changed field and use current opt outs`() = runBlocking {
        val mode = EmailChange.Mode("daily").body { error("mode needs no settings read") }
        assertEquals("""{"merge":{"email":{"mode":"daily"}}}""", mode.toString())
        val disable = EmailChange.Kind("tasks", false)
        val current = setOf("messages", "member_entries")
        assertEquals("""{"merge":{"email":{"off":["member_entries","messages","tasks"]}}}""", disable.body { current }.toString())
        assertEquals("""{"merge":{"email":{"off":["member_entries"]}}}""", EmailChange.Kind("messages", true).body { current }.toString())
        assertEquals("""{"merge":{"email":{"off":[]}}}""", EmailChange.Kind("tasks", true).body { setOf("tasks") }.toString())
    }

    @Test
    fun `a change names only itself`() {
        assertEquals("""{"set":{"shareRoutes":true}}""", setTo("shareRoutes", JsonPrimitive(true)).toString())
        assertEquals("""{"set":{"goalWeightKg":null}}""", setTo("goalWeightKg", JsonNull).toString())
        assertEquals("""{"add":{"hiddenFromCoaches":["food"]}}""", addTo("hiddenFromCoaches", "food").toString())
        assertEquals("""{"remove":{"hiddenFromCoaches":["food"]}}""", removeFrom("hiddenFromCoaches", "food").toString())
    }

    @Test
    fun `the goal wizard names only the fields it asks about`() {
        fun settings(macros: Boolean) = Json.parseToJsonElement("""{"timeZone":"UTC","hiddenFromCoaches":["food"],"activityFactor":1.4,"goalWeightKg":null,
            "profile":{"sex":"MALE","birthDate":"1990-01-02","heightCm":180.0,"measuredBmr":1700.0},
            "goals":{"weeklyChangeKg":-0.5,"activityMode":{"type":"dynamic"},"floor":{"type":"standard"},"kcalPerKg":7000.0},
            "macros":{"enabled":$macros,"proteinGPerKg":1.6,"limits":{"sugar":50.0}}}""").jsonObject
        assertEquals(Json.parseToJsonElement("""{"set":{"activityFactor":1.4,"goalWeightKg":null},"merge":{
            "profile":{"sex":"MALE","birthDate":"1990-01-02","heightCm":180.0},
            "goals":{"weeklyChangeKg":-0.5,"activityMode":{"type":"dynamic"},"floor":{"type":"standard"}},
            "macros":{"enabled":true,"proteinGPerKg":1.6}}}"""), goalChange(settings(true)))
        assertEquals("""{"enabled":false}""", goalChange(settings(false))["merge"]!!.jsonObject["macros"].toString())
    }
}
