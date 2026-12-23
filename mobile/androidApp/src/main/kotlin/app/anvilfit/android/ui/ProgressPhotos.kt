// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.net.StoredImageRow
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Instant

/** All poses share the first available EXIF date, interpreted in the photo owner's time zone. */
internal fun progressPhotoChanges(
    stored: Map<Payloads.Pose, StoredImageRow>, zone: ZoneId, now: Instant, newId: () -> String,
): List<SyncChange> {
    val at = stored.values.firstNotNullOfOrNull { it.takenAt }?.let { date ->
        runCatching { Instant.fromEpochMilliseconds(LocalDateTime.parse(date).atZone(zone).toInstant().toEpochMilli()) }
            .getOrNull()?.takeIf { it <= now }
    } ?: now
    return stored.map { (pose, image) ->
        SyncChange(newId(), RecordKinds.PROGRESS_PHOTO, Provenance.anvilfit(), at,
            payload = Payloads.encode(Payloads.ProgressPhoto.serializer(), Payloads.ProgressPhoto(pose, listOf(image.id))))
    }
}

/** A null viewer tag is the owner. Sharing the gallery never grants another coach write access. */
internal fun canDeleteProgressPhoto(viewerTag: String?, enteredBy: String?) =
    viewerTag == null || viewerTag == enteredBy
