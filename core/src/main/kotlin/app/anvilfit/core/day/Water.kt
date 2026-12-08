// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.day

import app.anvilfit.core.sync.Payloads
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.SyncRecord
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Water buttons: taking a drink back (the "−" next to "+"), as the website's water card does. */
object Water {
    /** Amounts a tap can add or take back, in ml. */
    val AMOUNTS = listOf(100, 150, 200, 250, 330, 500, 750, 1000)

    /**
     * The change that takes [ml] back off the latest of [drinks] (one day's water entries, the
     * phone's or the server's copy): that drink made smaller, or deleted when it's no bigger than
     * [ml]. Null when there's nothing to take back. Only entries made in AnvilFit are changed, so
     * another app's records are never edited by a tap.
     */
    fun takeBack(drinks: List<SyncRecord>, ml: Int): SyncChange? {
        val last = drinks
            .filter { it.kind == RecordKinds.HYDRATION && !it.deleted && !it.provenance.isExternal }
            .maxByOrNull { it.startTime } ?: return null
        val volume = (last.payload["volumeMl"] as? JsonPrimitive)?.doubleOrNull ?: return null
        val base = last.version.takeIf { it > 0 }
        return if (volume <= ml) SyncChange(last.id, last.kind, last.provenance, last.startTime, last.endTime, last.payload, deleted = true, baseVersion = base)
        else SyncChange(last.id, last.kind, last.provenance, last.startTime, last.endTime,
            Payloads.encode(Payloads.Hydration.serializer(), Payloads.Hydration(volume - ml)), baseVersion = base)
    }
}
