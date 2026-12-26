// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.RecordsData
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecordsDataTest {
    @Test
    fun `only workout efforts link to the source id`() {
        val data = Json.decodeFromString(RecordsData.serializer(), """
            {
              "records": [{
                "sport": "run", "distanceM": 1000,
                "best": {"id":"w3", "source":"route", "seconds":300, "achievedAt":"2020-01-04T00:00:00Z"},
                "history": [
                  {"id":"w3", "source":"route", "seconds":300, "achievedAt":"2020-01-04T00:00:00Z"},
                  {"id":"manual-id", "source":"manual", "seconds":310, "achievedAt":"2020-01-03T00:00:00Z"},
                  {"id":"w2", "source":"distance", "seconds":320, "achievedAt":"2020-01-02T00:00:00Z"},
                  {"id":"w1", "source":"average", "seconds":330, "achievedAt":"2020-01-01T00:00:00Z"}
                ]
              }],
              "excluded": [{"workoutId":"left-out", "start":"2020-01-05T00:00:00Z"}]
            }
        """.trimIndent())
        val record = data.records.single()
        assertEquals("w3", record.best.workoutId)
        assertEquals(listOf("w3", null, "w2", "w1"), record.history.map { it.workoutId })
        assertEquals("manual-id", record.history[1].id)
        assertNull(record.best.copy(id = "").workoutId)
        assertEquals("left-out", data.excluded.single().workoutId)
    }
}
