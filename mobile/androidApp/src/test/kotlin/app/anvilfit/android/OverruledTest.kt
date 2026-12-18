// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.data.withoutOverruled
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class OverruledTest {
    private fun change(id: String, fromSource: Boolean) =
        SyncChange(id, RecordKinds.EXERCISE_SESSION, Provenance("app.example.tracker"), Instant.parse("2026-11-04T06:00:00Z"), fromSource = fromSource)

    @Test fun `an app's later say doesn't hide the person's change`() {
        val first = change("a", true); val mine = change("a", false); val again = change("a", true); val other = change("b", true)
        assertEquals(listOf(first, mine, other), withoutOverruled(listOf(first, mine, again, other)))
    }
}
