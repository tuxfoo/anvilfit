// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android

import app.anvilfit.android.net.EmailStatusRow
import app.anvilfit.android.ui.EmailChange
import app.anvilfit.android.ui.EmailEditor
import app.anvilfit.core.model.EmailNotify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EmailEditorTest {
    // Run immediately until a test explicitly suspends a request.
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val unverified = EmailStatusRow("one@example.org", verified = false, serverSends = true)

    @Test
    fun `retry status and skip settings and actions when email is disabled`() {
        var offline = true
        val editor = EmailEditor(scope,
            status = { if (offline) error("offline") else unverified.copy(serverSends = false) },
            preferences = { error("unexpected settings read") },
            send = { error("unexpected confirmation") },
            save = { error("unexpected save") },
        )
        editor.refresh()
        assertEquals("offline", editor.state.value.error?.message)
        offline = false
        editor.refresh()
        editor.confirm()
        editor.change(EmailChange.Mode("daily"))
        assertEquals(false, editor.state.value.address?.serverSends)
        assertNull(editor.state.value.error)
    }

    @Test
    fun `rechecking keeps loaded settings through a failure and clears the error on recovery`() {
        val verified = unverified.copy(verified = true)
        val email = EmailNotify("daily", setOf("tasks"))
        var recheck: CompletableDeferred<EmailStatusRow>? = null
        val editor = EmailEditor(scope, { recheck?.await() ?: verified }, { email to true },
            send = { error("unexpected confirmation") }, save = { error("unexpected save") })
        editor.refresh()
        val loaded = EmailEditor.State(verified, email, staff = true)
        assertEquals(loaded, editor.state.value)

        recheck = CompletableDeferred()
        editor.refresh()
        assertEquals(loaded.copy(busy = true), editor.state.value)
        recheck.completeExceptionally(IllegalStateException("offline"))
        val failed = editor.state.value
        assertEquals("offline", failed.error?.message)
        assertEquals(loaded, failed.copy(refreshError = null))

        recheck = null
        editor.refresh()
        assertEquals(loaded, editor.state.value)
    }

    @Test
    fun `resuming during send keeps one result until the link is confirmed`() {
        val sent = CompletableDeferred<Unit>()
        var calls = 0
        var status = unverified
        val editor = EmailEditor(scope, { status }, { EmailNotify("daily") to true },
            send = { calls++; sent.await() }, save = { error("unexpected save") })
        editor.refresh()
        editor.confirm()
        editor.refresh()
        editor.confirm()
        assertTrue(editor.state.value.busy)
        sent.complete(Unit)
        assertEquals(1, calls)
        assertTrue(editor.state.value.sent)
        status = status.copy(verified = true)
        editor.refresh()
        assertFalse(editor.state.value.sent)
        assertTrue(editor.state.value.staff)
        assertEquals("daily", editor.state.value.email.mode)
    }

    @Test
    fun `a failed confirmation can be retried and its result belongs to that address`() {
        var status = unverified
        var fail = true
        val editor = EmailEditor(scope, { status }, { error("unexpected preferences") },
            send = { if (fail) error("rate limited") }, save = { error("unexpected save") })
        editor.refresh()
        editor.confirm()
        assertFalse(editor.state.value.busy)
        assertFalse(editor.state.value.sent)
        assertEquals("rate limited", editor.state.value.error?.message)
        fail = false
        editor.confirm()
        assertTrue(editor.state.value.sent)
        assertNull(editor.state.value.error)
        status = status.copy(address = "new@example.org")
        editor.refresh()
        assertFalse(editor.state.value.sent)
    }

    @Test
    fun `changing one kind uses the saved exclusions including another device's edit`() {
        var reads = 0
        val saved = EmailNotify("daily", setOf("comments", "tasks"))
        val editor = EmailEditor(scope, { unverified.copy(verified = true) },
            preferences = { reads++; EmailNotify("daily") to false },
            send = { error("unexpected send") },
            save = { edit ->
                assertEquals(EmailChange.Kind("comments", false), edit)
                saved
            })
        editor.refresh()
        editor.change(EmailChange.Kind("comments", false))
        assertEquals(1, reads)
        assertEquals(saved, editor.state.value.email)
    }

    @Test
    fun `failed save stays with the account and leaves the previous choice until success`() {
        var fail = true
        fun editor(address: String) = EmailEditor(scope, { unverified.copy(address = address, verified = true) },
            { EmailNotify("instant") to false }, { error("unexpected send") },
            { if (fail) error("save failed") else EmailNotify("daily", setOf("tasks")) })
        val a = editor("a@example.org")
        val b = editor("b@example.org")
        a.refresh()
        b.refresh()
        a.change(EmailChange.Mode("daily"))
        a.refresh()
        assertEquals("instant", a.state.value.email.mode)
        assertEquals("save failed", a.state.value.error?.message)
        assertNull(b.state.value.error)
        fail = false
        a.change(EmailChange.Mode("daily"))
        assertNull(a.state.value.error)
        assertEquals(EmailNotify("daily", setOf("tasks")), a.state.value.email)
        assertEquals("instant", b.state.value.email.mode)
    }
}
