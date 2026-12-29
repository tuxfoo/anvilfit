// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.hr

import app.anvilfit.core.energy.Sex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class HrInsightsWebTest {
    private fun input(resting: List<Int>, zones: Map<Int, Int> = emptyMap(), workouts: Int = 0, peak: Int? = null, age: Int? = 30, sex: Sex? = Sex.MALE) =
        HrInsightInput(age, sex, resting, zones, workouts, maxHr = 187, maxHrEstimated = true, peakObserved = peak, elevatedThisWeek = 0)

    /**
     * The website shows insights from its message files (web/src/i18n/en.json, heart.insight) using [Insight.message]
     * and [Insight.params]; filled in the same way, the English there must say exactly what the server says.
     */
    @Test
    fun `the website's English for every insight matches the server's`() {
        val en = Json.parseToJsonElement(File("../web/src/i18n/en.json").readText()).jsonObject.getValue("heart").jsonObject
        fun text(obj: JsonObject, vararg path: String): String? =
            path.fold(obj as JsonObject?) { o, k -> o?.get(k) as? JsonObject ?: return o?.get(k)?.jsonPrimitive?.content }?.toString()
        fun fill(s: String, p: Map<String, String>) = Regex("""\{(\w+)\}""").replace(s) { p[it.groupValues[1]] ?: it.value }
        val inputs = listOf(
            input(List(21) { 47 } + List(7) { 53 }), input(List(21) { 70 } + List(7) { 62 }, sex = Sex.FEMALE, age = 50),
            input(List(7) { 90 }, age = 70), input(List(7) { 105 }), input(List(7) { 38 }), input(List(7) { 60 }, age = null, sex = null),
            input(emptyList(), zones = mapOf(2 to 20 * 60, 4 to 50 * 60, 5 to 20 * 60), workouts = 4),
            input(emptyList(), zones = mapOf(1 to 60 * 60, 2 to 30 * 60), workouts = 1), input(emptyList(), peak = 195),
            input(emptyList()).copy(peakObserved = 195, maxHrEstimated = false), input(emptyList()).copy(elevatedThisWeek = 4),
        )
        val seen = mutableSetOf<String>()
        for (i in inputs.flatMap { HrInsights.build(it) }) {
            seen += i.message
            val p = i.params.toMutableMap()
            p["band"]?.let { p["band"] = text(en, "band", it)!! }
            if ("sex" in p) p["who"] = text(en, "who", "${p["sex"]}_${p["age"]}")!!
            assertEquals(i.title, fill(text(en, "insight", i.message, "title")!!, p), i.message)
            val tip = i.params["band"]?.let { text(en, "bandTip", it) }
            assertEquals(i.text, fill(text(en, "insight", i.message, "text")!!, p) + (tip?.let { " $it" } ?: ""), i.message)
        }
        assertEquals((en.getValue("insight") as JsonObject).keys, seen, "every message is checked")
    }
}
