// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.exercises

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class EquipmentTest {
    private val pairs = OwnedEquipment("dumbbell", weightsKg = listOf(10.0, 5.0, 12.5, 5.0))
    private val adjustable = OwnedEquipment("dumbbell", "Adjustable", minKg = 2.0, maxKg = 24.0, stepKg = 2.0)

    @Test
    fun `weights are separate or a range, only on weighted things`() {
        assertNull(pairs.validationError())
        assertNull(adjustable.validationError())
        assertNull(OwnedEquipment("running_shoes").validationError())
        assertNull(OwnedEquipment("other", "Sandbag", weightsKg = listOf(20.0)).validationError())
        assertNotNull(OwnedEquipment("treadmill", weightsKg = listOf(5.0)).validationError(), "a treadmill has no weights")
        assertNotNull(OwnedEquipment("dumbbell", weightsKg = listOf(5.0), minKg = 1.0, maxKg = 9.0).validationError())
        assertNotNull(OwnedEquipment("dumbbell", minKg = 10.0, maxKg = 5.0).validationError())
        assertNotNull(OwnedEquipment("dumbbell", minKg = 10.0).validationError())
        assertNotNull(OwnedEquipment("dumbbell", minKg = 2.0, maxKg = 4.0, stepKg = 5.0).validationError())
        assertNotNull(OwnedEquipment("dumbbell", weightsKg = listOf(0.0)).validationError())
        assertNotNull(OwnedEquipment("dumbbell", weightsKg = listOf(Double.NaN)).validationError())
        assertNotNull(OwnedEquipment("barbell", weightsKg = listOf(600.0)).validationError())
        assertNotNull(OwnedEquipment("hoverboard").validationError())
        assertNotNull(OwnedEquipment("mat", name = " ").validationError())
        assertNotNull(List(101) { OwnedEquipment("mat") }.validationError())
    }

    @Test
    fun `the closest weight comes from every item of a kind`() {
        assertEquals(listOf(5.0, 10.0, 12.5), pairs.weights())
        assertEquals(12, adjustable.weights().size)
        assertEquals(12.5, pairs.closest(13.0))
        assertEquals(14.0, adjustable.closest(13.2))
        assertEquals(24.0, adjustable.closest(40.0))
        assertEquals(7.3, OwnedEquipment("kettlebell", minKg = 4.0, maxKg = 32.0).closest(7.3), "stepless: any weight in range")
        val mine = listOf(pairs, adjustable, OwnedEquipment("mat"))
        assertEquals(12.5, mine.closestWeight("dumbbell", 12.4))
        assertEquals(null, mine.closestWeight("kettlebell", 12.0))
        assertEquals(setOf("dumbbell", "mat"), mine.kinds())
        assertEquals(listOf(0.5, 0.75, 1.0), OwnedEquipment("dumbbell", minKg = 0.5, maxKg = 1.0, stepKg = 0.25).weights(), "no float drift")
    }
}
