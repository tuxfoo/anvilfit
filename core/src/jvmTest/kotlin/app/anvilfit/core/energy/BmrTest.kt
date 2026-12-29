// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlin.test.Test
import kotlin.test.assertEquals

class BmrTest {
    @Test
    fun `mifflin st jeor matches published equation`() {
        // 10*80 + 6.25*180 - 5*30 + 5 = 1780
        assertEquals(1780.0, Bmr.mifflinStJeor(80.0, 180.0, 30, Sex.MALE), 0.001)
        // 10*60 + 6.25*165 - 5*35 - 161 = 1295.25
        assertEquals(1295.25, Bmr.mifflinStJeor(60.0, 165.0, 35, Sex.FEMALE), 0.001)
    }

    @Test
    fun `katch mcardle uses lean mass`() {
        assertEquals(370 + 21.6 * 65, Bmr.katchMcArdle(65.0), 0.001)
    }

    @Test
    fun `resolve prefers measured then lean mass then mifflin`() {
        val p = Profile(Sex.MALE, 40, 178.0)
        assertEquals(BmrMethod.MIFFLIN_ST_JEOR, resolveBmr(p, 90.0, null).method)
        assertEquals(BmrMethod.KATCH_MCARDLE, resolveBmr(p, 90.0, 68.0).method)
        assertEquals(BmrMethod.MEASURED, resolveBmr(p.copy(measuredBmr = 1900.0), 90.0, 68.0).method)
    }
}
