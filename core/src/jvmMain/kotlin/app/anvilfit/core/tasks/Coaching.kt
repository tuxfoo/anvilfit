// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.tasks

import app.anvilfit.core.media.StoredFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

@Serializable
data class TaskGroup(val id: String, val name: String)

@Serializable
data class Audience(val memberIds: List<String> = emptyList(), val groupIds: List<String> = emptyList()) {
    val selected get() = memberIds.isNotEmpty() || groupIds.isNotEmpty()

    fun reach(groups: Map<String, List<String>>) =
        (memberIds + groupIds.flatMap { groups[it].orEmpty() }).toSet().size

    /** Tasks, announcements and workout/program assignments all take the audience at the top level. */
    inline fun <reified T> body(json: Json, fields: T): String =
        JsonObject(json.encodeToJsonElement(fields).jsonObject + json.encodeToJsonElement(this).jsonObject).toString()
}

@Serializable
data class AnnouncementInput(val body: String, val photos: List<String>, val files: List<StoredFile> = emptyList())

@Serializable
data class TaskProgress(
    val task: TaskInfo,
    val day: String,
    val done: List<TaskPerson>,
    val notDone: List<TaskPerson>,
    val notShared: List<TaskPerson> = emptyList(),
    val results: Map<String, Double> = emptyMap(),
    val streaks: Map<String, Int> = emptyMap(),
)
