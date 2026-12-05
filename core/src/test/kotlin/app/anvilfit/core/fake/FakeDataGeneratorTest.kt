// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.fake

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeDataGeneratorTest {
    @Test
    fun `same seed gives the same data`() {
        val a = FakeDataGenerator(seed = 1).generate(LocalDate(2026, 1, 5), 14)
        val b = FakeDataGenerator(seed = 1).generate(LocalDate(2026, 1, 5), 14)
        assertEquals(a, b)
    }

    @Test
    fun `generated data has the expected shape`() {
        val d = FakeDataGenerator().generate(LocalDate(2026, 1, 5), 7) // Mon..Sun
        assertEquals(6, d.sessions.count { it.id.startsWith("run-") })   // no Sunday run
        assertEquals(3, d.sessions.count { it.id.startsWith("class-") }) // Mon/Wed/Fri
        assertTrue(d.sessions.filter { it.id.startsWith("run-") }.all { it.route.isNotEmpty() })
        assertTrue(d.sessions.all { it.provenance.origin.startsWith("example.fake.") })
        assertEquals(7, d.sleep.size)
    }
}
