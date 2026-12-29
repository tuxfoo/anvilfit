// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.PortalApi
import app.anvilfit.core.admin.*
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.*

class AdminApiTest {
    @Test fun adminCalls() = runBlocking {
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val user = """{"id":"u","email":"u@example.org","displayName":"U","role":"COACH","createdAt":"now","twoFactor":true}"""
        val invite = """{"id":"i","token":"a+b","role":"MEMBER","maxUses":1,"uses":0,"expiresAt":"later","revoked":false,"usable":true}"""
        val settings = """{"registrationOpen":false,"bookings":true,"foodLookup":false,"photoQuotaMb":50,"fileLimitMb":7,"map":{"tileUrl":"test"}}"""
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/") { exchange ->
            val uri = exchange.requestURI
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            requests.add("${exchange.requestMethod} ${uri.toString().removePrefix("/api/v1")}" to body)
            val response = when (uri.path.removePrefix("/api/v1")) {
                "/admin/users/search" -> """{"total":26,"users":[$user]}"""
                "/admin/users" -> "[$user]"
                "/admin/storage" -> """{"u":4000000000}"""
                "/admin/users/u/reset" -> """{"token":"r","expiresAt":"later"}"""
                "/admin/reports" -> """[{"id":"r","kind":"comment","author":$user,"reason":"spam","status":"open","createdAt":"now"}]"""
                "/admin/assignments" -> """[{"coach":$user,"member":$user,"notify":false}]"""
                "/admin/groups" -> """[{"id":"g","name":"Gym","coaches":[$user]}]"""
                "/invites" -> if (exchange.requestMethod == "GET") "[$invite]" else invite
                "/admin/settings" -> settings
                else -> "{}"
            }.toByteArray()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val api = PortalApi("http://127.0.0.1:${server.address.port}/api/v1")
            val page = api.adminUsers(AccountSearch(" u+1 ", AdminRole.COACH, AccountStatus.ACTIVE, 25))
            assertTrue(page.users.single().twoFactor)
            assertEquals(4000000000L, api.adminStorage()["u"])
            api.adminRole("u", AdminRole.MEMBER)
            api.adminDisabled("u", false)
            api.adminRemovePicture("u")
            api.adminResetTwoFactor("u")
            assertEquals("${api.base}/#/reset?token=r", api.resetUrl(api.adminReset("u").token))
            api.adminDelete("u")
            assertEquals("u", api.adminReports(false).single().author?.id)
            api.handleReport("r", ReportAction.DISABLE)
            api.adminReports(true)
            assertEquals(page.users, api.adminCoaches())
            assertTrue(api.adminGroups().single().accepts("u"))
            assertFalse(api.assignments().single().notify)
            val change = AssignmentChange("u", listOf("m"), emptyList(), false)
            for (action in AssignmentAction.entries) api.changeAssignments(action, change)
            val input = InviteDraft(coachId = "u", uses = "3").input()!!
            val created = api.createInvite(input)
            assertEquals("${api.base}/#/join?invite=a%2Bb", api.inviteUrl(created.token))
            assertEquals(created, api.invites().single())
            api.revokeInvite(created.id)
            val updated = api.adminSettings().copy(bookings = false)
            assertEquals(7, updated.fileLimitMb)
            api.updateAdminSettings(updated)
            api.updateRules(" Gym ", true)
            assertEquals(listOf(
                "GET /admin/users/search?q=u%2B1&role=COACH&status=active&limit=25&offset=25", "GET /admin/storage",
                "PUT /admin/users/u/role", "PUT /admin/users/u/disabled", "DELETE /admin/users/u/picture",
                "DELETE /admin/users/u/two-factor", "POST /admin/users/u/reset", "DELETE /admin/users/u",
                "GET /admin/reports", "POST /admin/reports/r", "GET /admin/reports?status=closed",
                "GET /admin/users", "GET /admin/groups", "GET /admin/assignments", "POST /admin/assignments/bulk",
                "POST /admin/assignments/remove", "POST /admin/assignments/notify", "POST /invites", "GET /invites",
                "DELETE /invites/i", "GET /admin/settings", "PUT /admin/settings", "PUT /admin/rules",
            ), requests.map { it.first })
            assertEquals("""{"role":"MEMBER"}""", requests[2].second)
            assertEquals("""{"disabled":false}""", requests[3].second)
            assertEquals("""{"action":"disable"}""", requests[9].second)
            assertEquals(change, Json.decodeFromString<AssignmentChange>(requests[14].second))
            val json = Json { explicitNulls = false }
            assertEquals(input, json.decodeFromString<InviteInput>(requests[17].second))
            assertEquals(updated, Json.decodeFromString<AdminSettings>(requests[21].second))
            assertEquals("""{"text":"Gym","askAgain":true}""", requests[22].second)
        } finally {
            server.stop(0)
        }
    }
}
