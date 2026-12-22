// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.ui.checkInValues
import app.anvilfit.core.model.MeasurementType
import app.anvilfit.core.model.UnitSystem
import org.junit.Assert.assertEquals
import org.junit.Test

class CheckInValuesTest {
    @Test fun emptyFieldsAreLeftOut() {
        val (values, bad) = checkInValues(mapOf(MeasurementType.WEIGHT to "", MeasurementType.WAIST to " "), UnitSystem.METRIC)
        assertEquals(emptyMap<MeasurementType, Double>(), values)
        assertEquals(emptySet<MeasurementType>(), bad)
    }

    @Test fun commaAsDecimalPoint() {
        val (values, _) = checkInValues(mapOf(MeasurementType.WAIST to "81,5"), UnitSystem.METRIC)
        assertEquals(81.5, values.getValue(MeasurementType.WAIST), 1e-9)
    }

    @Test fun poundsAreSavedAsKilograms() {
        val (values, _) = checkInValues(mapOf(MeasurementType.WEIGHT to "200"), UnitSystem.IMPERIAL)
        assertEquals(90.718474, values.getValue(MeasurementType.WEIGHT), 1e-6)
    }

    @Test fun unreadableOrOutOfRangeIsMarked() {
        val (values, bad) = checkInValues(
            mapOf(MeasurementType.WEIGHT to "abc", MeasurementType.BODY_FAT_PCT to "90", MeasurementType.CHEST to "100"), UnitSystem.METRIC,
        )
        assertEquals(setOf(MeasurementType.WEIGHT, MeasurementType.BODY_FAT_PCT), bad)
        assertEquals(setOf(MeasurementType.CHEST), values.keys)
    }
}
