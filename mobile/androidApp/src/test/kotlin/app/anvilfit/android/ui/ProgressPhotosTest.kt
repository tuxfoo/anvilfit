// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.net.StoredImageRow
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.Payloads.Pose
import app.anvilfit.core.sync.RecordKinds
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class ProgressPhotosTest {
    private val now = Instant.parse("2025-01-10T02:00:00Z")
    private val zone = ZoneId.of("Pacific/Auckland")

    @Test fun posesUseOneMemberLocalDateAndLeaveAttributionToServer() {
        val images = linkedMapOf(
            Pose.FRONT to StoredImageRow("a"),
            Pose.SIDE to StoredImageRow("b", "2025-01-02T09:00:00"),
            Pose.BACK to StoredImageRow("c", "2025-01-02T09:01:00"),
        )
        var id = 0
        val changes = progressPhotoChanges(images, zone, now) { (++id).toString() }
        assertEquals(listOf("1", "2", "3"), changes.map { it.id })
        images.entries.zip(changes).forEach { (entry, change) ->
            assertEquals(RecordKinds.PROGRESS_PHOTO, change.kind)
            assertEquals(Instant.parse("2025-01-01T20:00:00Z"), change.startTime)
            assertEquals(Payloads.encode(Payloads.ProgressPhoto.serializer(),
                Payloads.ProgressPhoto(entry.key, listOf(entry.value.id))), change.payload)
            assertFalse(Payloads.ENTERED_BY in change.payload)
        }
    }

    @Test fun missingInvalidOrFutureMetadataUsesNow() {
        for (date in listOf(null, "bad", "2025-01-10T15:00:01")) {
            val images = mapOf(Pose.BACK to StoredImageRow("a", date))
            assertEquals(now, progressPhotoChanges(images, zone, now) { "id" }.single().startTime)
        }
    }

    @Test fun ownerMayDeleteAllButCoachMayDeleteOnlyOwnEntries() {
        val coach = Payloads.coachTag("one")
        assertTrue(canDeleteProgressPhoto(null, null))
        assertTrue(canDeleteProgressPhoto(null, coach))
        assertTrue(canDeleteProgressPhoto(coach, coach))
        assertFalse(canDeleteProgressPhoto(coach, null))
        assertFalse(canDeleteProgressPhoto(coach, Payloads.coachTag("two")))
    }
}
