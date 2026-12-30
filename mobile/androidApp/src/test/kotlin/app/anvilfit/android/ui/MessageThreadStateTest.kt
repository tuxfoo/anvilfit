// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.android.ui

import app.anvilfit.android.net.MessageRow
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class MessageThreadStateTest {
    private val rows = listOf(MessageRow(id = "1", mine = false, body = "Hi", createdAt = Instant.fromEpochMilliseconds(0)))

    @Test fun unchangedMessagesClearAnEarlierPollError() = runBlocking {
        val thread = MessageThreadState()
        thread.applyLoad(Result.success(rows)) { error("unexpected failure") }
        thread.applyLoad(Result.failure(IOException())) { "offline" }
        assertEquals(rows, thread.messages)
        assertEquals("offline", thread.error)

        thread.applyLoad(Result.success(rows)) { error("unexpected failure") }
        assertNull(thread.error)
    }

    @Test fun cancelledPollCannotRestoreAnErrorAfterSuccess() = runBlocking {
        val thread = MessageThreadState()
        thread.applyLoad(Result.success(rows)) { error("unexpected failure") }
        launch {
            cancel()
            thread.applyLoad(Result.failure(IOException())) { "offline" }
        }.join()
        assertNull(thread.error)
    }
}
