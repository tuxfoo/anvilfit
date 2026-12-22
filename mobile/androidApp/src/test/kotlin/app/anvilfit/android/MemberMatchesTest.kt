// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.CoachedMemberRow
import app.anvilfit.android.ui.memberMatches
import org.junit.Assert.assertEquals
import org.junit.Test

class MemberMatchesTest {
    private val list = listOf(
        CoachedMemberRow("1", "ana@example.com", "Ana Example"),
        CoachedMemberRow("2", "ben@example.com", ""),
        CoachedMemberRow("3", "cat@example.org", "Cat"),
    )

    @Test fun emptyQueryKeepsAll() = assertEquals(list, memberMatches(list, "  "))
    @Test fun nameIgnoringCase() = assertEquals(listOf("1"), memberMatches(list, "ANA").map { it.id })
    @Test fun email() = assertEquals(listOf("3"), memberMatches(list, "example.org").map { it.id })
    @Test fun memberWithoutName() = assertEquals(listOf("2"), memberMatches(list, " ben ").map { it.id })
}
