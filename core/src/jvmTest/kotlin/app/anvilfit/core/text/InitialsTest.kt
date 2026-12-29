// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.text

import kotlin.test.Test
import kotlin.test.assertEquals

class InitialsTest {
    @Test fun firstLetterOfTheFirstTwoWords() {
        assertEquals("SJ", initials("sam jones"))
        assertEquals("S", initials("  Sam  "))
        assertEquals("AB", initials("Ann Bea Cole"))
    }

    @Test fun punctuationIsSkipped() {
        assertEquals("SD", initials("Sam (demo coach)"))
        assertEquals("S", initials("(Sam)"))
        assertEquals("JO", initials("“Jo” O'Neil"))
        assertEquals("S", initials("🏋 Sam"))
    }

    @Test fun nothingUsable() {
        assertEquals("?", initials(""))
        assertEquals("?", initials("— ()"))
    }

    @Test fun nonLatinAndSupplementary() {
        assertEquals("ÉZ", initials("élodie zoë"))
        assertEquals("𝐀", initials("𝐀lpha"))
    }
}
