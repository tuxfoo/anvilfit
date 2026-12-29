// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OriginsTest {
    @Test fun `known apps, their sub-packages and the demo's made-up apps have names`() {
        assertEquals("openScale", Origins.appName("com.health.openscale"))
        assertEquals("Strava", Origins.appName("com.strava.wear"))
        assertEquals("Demo run tracker", Origins.appName("example.fake.runner"))
        assertNull(Origins.appName("com.stravaish"))
        assertNull(Origins.appName("example.fake"))
    }
}
