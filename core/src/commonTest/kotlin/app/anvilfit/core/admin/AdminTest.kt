// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.admin

import kotlin.test.*
import kotlinx.serialization.json.buildJsonObject

class AdminTest {
    @Test fun pagingRetainsFilters() {
        val search = AccountSearch("Sam", AdminRole.COACH, AccountStatus.ACTIVE)
        assertEquals(search, search.page(-1))
        assertEquals(search.copy(offset = 25), search.page(1))
        assertFalse(search.page(1).hasNext(50))
        assertTrue(search.page(1).hasNext(51))
    }

    @Test fun reportActions() {
        val r = AdminReport("r", "user", AdminPerson("u", "u@example.org", ""), reason = "spam", status = "open", createdAt = "")
        assertEquals(listOf(ReportAction.DISMISS), r.actions("u"))
        assertEquals(listOf(ReportAction.DISMISS, ReportAction.DISABLE), r.actions("a"))
        assertEquals(listOf(ReportAction.DISMISS, ReportAction.REMOVE), r.copy(kind = "comment", author = null).actions("a"))
        assertTrue(r.copy(status = "removed").actions("a").isEmpty())
    }

    @Test fun inviteScopeAndLimits() {
        val draft = InviteDraft(coachId = "c", group = AdminGroup("g", "Gym", listOf(AdminPerson("c", "", ""))), email = " a@b.c ")
        assertEquals(InviteInput(AdminRole.MEMBER, "c", "g", "a@b.c", null, 1, 14), draft.input())
        assertNull(draft.copy(coachId = "other").input()!!.groupId)
        assertEquals(InviteInput(AdminRole.COACH, null, null, "a@b.c", null, 1, 14), draft.copy(role = AdminRole.COACH).input())
        assertNull(draft.copy(role = AdminRole.ADMIN).input())
        assertNull(draft.copy(days = "91").input())
        assertNull(draft.copy(uses = "0").input())
    }

    @Test fun quota() {
        val s = AdminSettings(false, true, false, 100, buildJsonObject {})
        assertEquals(s.copy(photoQuotaMb = 0), s.withQuota("0"))
        assertNull(s.withQuota("-1"))
        assertNull(s.withQuota("10000001"))
        assertEquals(s.copy(photoQuotaMb = 500, coachQuotaMb = 0, adminQuotaMb = null), s.withQuotas("500", "0", " "))
        assertEquals(s.copy(coachQuotaMb = 2000, adminQuotaMb = 3000), s.withQuotas("100", "2000", "3000"))
        assertNull(s.withQuotas("", "0", "0"))
        assertNull(s.withQuotas("100", "lots", ""))
        assertEquals(7, s.withQuotas("100", "", "", "7")?.fileLimitMb)
        assertEquals(7, s.copy(fileLimitMb = 7).withQuotas("100", "", "")?.fileLimitMb)
        for (bad in listOf("", "0", "26", "1.5")) assertNull(s.withQuotas("100", "", "", bad))
    }
}
