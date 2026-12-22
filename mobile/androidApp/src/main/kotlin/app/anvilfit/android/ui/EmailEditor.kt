// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.net.EmailStatusRow
import app.anvilfit.core.model.EmailNotify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One account's email page. Writes outlive the composition, including a trip to the mail app. */
internal class EmailEditor(
    private val scope: CoroutineScope,
    private val status: suspend () -> EmailStatusRow,
    private val preferences: suspend () -> Pair<EmailNotify, Boolean>,
    private val send: suspend () -> Unit,
    private val save: suspend (EmailChange) -> EmailNotify,
) {
    data class State(
        val address: EmailStatusRow? = null,
        val email: EmailNotify = EmailNotify(),
        val staff: Boolean = false,
        val busy: Boolean = false,
        val sent: Boolean = false,
        val actionError: Throwable? = null,
        val refreshError: Throwable? = null,
    ) {
        val error get() = refreshError ?: actionError
    }

    private val current = MutableStateFlow(State())
    val state = current.asStateFlow()
    private var refreshPending = false

    /** On resume the link may have been opened elsewhere. Never race a read against a write. */
    fun refresh() {
        val old = current.value
        if (old.busy) {
            refreshPending = true
            return
        }
        current.value = old.copy(busy = true, refreshError = null)
        run(refreshing = true) {
            val st = status()
            val next = if (st.serverSends && st.verified) {
                val (email, staff) = preferences()
                State(st, email, staff)
            } else State(st)
            if (st == old.address) next.copy(sent = old.sent, actionError = old.actionError) else next
        }
    }

    fun confirm() {
        val old = current.value
        val st = old.address ?: return
        if (old.busy || !st.serverSends || st.verified) return
        current.value = old.copy(busy = true, sent = false, actionError = null, refreshError = null)
        run {
            send()
            old.copy(sent = true, actionError = null, refreshError = null)
        }
    }

    fun change(edit: EmailChange) {
        val old = current.value
        val st = old.address ?: return
        if (old.busy || !st.serverSends || !st.verified) return
        current.value = old.copy(busy = true, actionError = null, refreshError = null)
        run { old.copy(email = save(edit), actionError = null, refreshError = null) }
    }

    private fun run(refreshing: Boolean = false, work: suspend () -> State) {
        scope.launch {
            current.value = try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (refreshing) current.value.copy(busy = false, refreshError = e)
                else current.value.copy(busy = false, actionError = e)
            }
            if (refreshPending) {
                refreshPending = false
                refresh()
            }
        }
    }
}
