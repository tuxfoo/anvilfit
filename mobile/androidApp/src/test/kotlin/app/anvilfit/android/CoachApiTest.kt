// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.AssignRow
import app.anvilfit.android.net.PortalApi
import app.anvilfit.core.tasks.AnnouncementInput
import app.anvilfit.core.tasks.Audience
import app.anvilfit.core.tasks.OwnTask
import app.anvilfit.core.media.StoredFile
import app.anvilfit.core.tasks.TaskPart
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoachApiTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val audience = Audience(listOf("member"), listOf("team"))

    @Test fun coachWritesAndMemberReads() = runBlocking {
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/") { exchange ->
            val uri = exchange.requestURI
            val body = exchange.requestBody.bufferedReader().use { it.readText() }
            requests.add("${exchange.requestMethod} ${uri.toString().removePrefix("/api/v1")}" to body)
            val response = when {
                uri.path.endsWith("/assign") -> """{"tasks":2}"""
                uri.path.endsWith("/tasks/day") -> """[{"id":"instance","day":"2026-12-28","done":false,"notShared":true,
                    "task":{"id":"t","date":"2026-12-28","title":"Walk","repeat":"DAILY","photos":["pic"],"files":[{"id":"file","name":"plan.pdf","type":"application/pdf","size":400}]}}]"""
                exchange.requestMethod == "GET" -> "[]"
                else -> "{}"
            }.toByteArray()
            exchange.sendResponseHeaders(200, response.size.toLong())
            exchange.responseBody.use { it.write(response) }
        }
        server.start()
        try {
            val api = PortalApi("http://127.0.0.1:${server.address.port}")
            val files = listOf(StoredFile("file", "plan.pdf", "application/pdf", 400))
            val task = OwnTask("Circuit", date = "2026-12-28", photos = listOf("kept", "new"), files = files,
                parts = listOf(TaskPart("stable", "Plank", exerciseId = "ex")))
            val post = AnnouncementInput("Hello", listOf("pic"), files)
            api.saveCoachTask(null, task, audience)
            api.saveCoachTask("t", task, audience)
            api.announce(null, post, audience)
            api.announce("a", post.copy(photos = emptyList()), audience)
            api.planWorkout("w", AssignRow(task.date), audience)
            api.startProgram("p", task.date, audience)
            for ((_, body) in requests) assertEquals(audience, json.decodeFromString<Audience>(body))
            assertEquals(task, json.decodeFromString<OwnTask>(requests[1].second))
            assertEquals(post, json.decodeFromString<AnnouncementInput>(requests[2].second))
            assertTrue(json.decodeFromString<AnnouncementInput>(requests[3].second).photos.isEmpty())
            api.deleteCoachTask("t")
            api.deleteAnnouncement("a")
            api.coachTasks()
            api.taskProgress()
            val day = api.tasksDay(task.date, "m+1").single()
            assertTrue(day.notShared)
            assertEquals(listOf("pic"), day.task.photos)
            assertEquals(files, OwnTask.from(day.task).tidy().files)
            api.taskHistory(day.id, "m+1")
            api.comments(day.id, "m+1")
            api.comment(day.id, "Well done", member = "m+1")
            api.taskHistory(day.id)
            assertEquals(listOf(
                "POST /coach/tasks", "PUT /coach/tasks/t", "POST /coach/announcements", "PUT /coach/announcements/a",
                "POST /workouts/w/assign", "POST /programs/p/assign", "DELETE /coach/tasks/t", "DELETE /coach/announcements/a",
                "GET /coach/tasks", "GET /coach/tasks/progress", "GET /tasks/day?date=2026-12-28&member=m%2B1",
                "GET /tasks/instance/history?member=m%2B1", "GET /comments?record=instance&member=m%2B1",
                "POST /comments?member=m%2B1", "GET /tasks/instance/history",
            ), requests.map { it.first })
        } finally {
            server.stop(0)
        }
    }
}
