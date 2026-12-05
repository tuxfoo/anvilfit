// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.energy

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WaterGoalTest {
    @Test
    fun `fixed goal`() = assertEquals(2000, WaterGoal().targetMl(80.0))

    @Test
    fun `by weight rounds to 50 ml`() =
        assertEquals(3000, WaterGoal(mode = WaterGoal.Mode.BY_WEIGHT, mlPerKg = 35.0).targetMl(85.6)) // 2996 ml

    @Test
    fun `by weight without a weight uses the fixed amount`() =
        assertEquals(2500, WaterGoal(mode = WaterGoal.Mode.BY_WEIGHT, fixedMl = 2500).targetMl(null))

    @Test
    fun `off`() = assertNull(WaterGoal(enabled = false).targetMl(80.0))

    @Test
    fun `validation`() {
        assertNotNull(WaterGoal(fixedMl = 50).validationError())
        assertNull(WaterGoal().validationError())
    }
}
