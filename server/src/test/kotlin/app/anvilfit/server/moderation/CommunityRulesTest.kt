// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.moderation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The website and the app show their own (translatable) copy of the default rules when a server uses
 * them, so people can read them in their language. Their English must say exactly what the server's does.
 */
class CommunityRulesTest {
    private fun file(path: String) = listOf(File(path), File("../$path")).first { it.exists() }

    @Test
    fun `the website's default rules match the server's`() {
        val en = Json.parseToJsonElement(file("web/src/i18n/en.json").readText()).jsonObject
        val web = en.getValue("rules").jsonObject.getValue("defaultText").jsonPrimitive.content
        assertEquals(DEFAULT_COMMUNITY_RULES, web)
    }

    @Test
    fun `the app's default rules match the server's`() {
        val xml = file("mobile/androidApp/src/main/res/values/strings.xml").readText()
        val raw = Regex("""<string name="rules_default">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).find(xml)!!.groupValues[1]
        // Android's escapes: \n, \' and \", and XML's entities.
        val app = raw.replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\"")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        assertEquals(DEFAULT_COMMUNITY_RULES, app)
    }
}
