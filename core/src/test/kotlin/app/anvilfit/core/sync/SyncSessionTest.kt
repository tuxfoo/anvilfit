// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.sync

import app.anvilfit.core.model.Provenance
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class SyncSessionTest {
    private val t = Instant.parse("2026-12-01T08:00:00Z")
    private fun change(i: Int) = SyncChange("c$i", RecordKinds.HYDRATION, Provenance.anvilfit(), t, payload = JsonObject(emptyMap()))
    private fun record(id: String, seq: Long) = SyncRecord(id, RecordKinds.HYDRATION, Provenance.anvilfit(), t, payload = JsonObject(emptyMap()), version = 1, seq = seq, updatedAt = t, updatedBy = "test")

    /** The fakes never suspend, so the session runs to the end straight away. */
    private fun <T> blocking(block: suspend () -> T): T {
        var out: Result<T>? = null
        block.startCoroutine(Continuation(EmptyCoroutineContext) { out = it })
        return out!!.getOrThrow()
    }

    private class FakeOutbox(n: Int, make: (Int) -> SyncChange) : Outbox {
        val items = (1..n).map { it.toLong() to make(it) }.toMutableList()
        override fun peek(limit: Int) = items.take(limit)
        override fun ack(seqs: List<Long>) { items.removeAll { it.first in seqs } }
    }

    @Test
    fun `sends in batches, drops rejected changes, and pulls until the feed is done`() {
        val outbox = FakeOutbox(5, ::change)
        val pushed = mutableListOf<Int>()
        val pulls = mutableListOf<Long>()
        val stored = mutableListOf<SyncRecord>()
        val transport = object : SyncTransport {
            override suspend fun push(changes: List<SyncChange>): PushResponse {
                pushed += changes.size
                val bad = changes.filter { it.id == "c2" }
                val ok = (changes - bad.toSet()).mapIndexed { i, c -> record(c.id, i.toLong()) }
                // c4 was already on the server.
                return PushResponse(ok, bad.map { Rejection(it.id, "bad") }, unchanged = ok.filter { it.id == "c4" }.map { it.id })
            }
            override suspend fun pull(since: Long): ChangesResponse {
                pulls += since
                return if (since < 20) ChangesResponse(listOf(record("p$since", since + 10)), since + 10, hasMore = true)
                else ChangesResponse(emptyList(), since, hasMore = false)
            }
        }
        val res = blocking { SyncSession(transport, outbox, { stored += it }, batchSize = 2).run(cursor = 0) }
        assertEquals(listOf(2, 2, 1), pushed)
        assertEquals(0, outbox.items.size, "the rejected one doesn't block the queue")
        assertEquals(listOf("c2"), res.rejected.map { it.id })
        assertEquals(3, res.sent, "5 sent, 1 rejected, 1 already there")
        assertEquals(listOf(0L, 10L, 20L), pulls, "stops when the feed says there's no more")
        assertEquals(2, res.received)
        assertEquals(20, res.cursor)
        assertEquals(2, stored.size)
    }

    @Test
    fun `a push the server finds too large is sent in smaller batches, and one change that is still too large is rejected`() {
        val outbox = FakeOutbox(8, ::change)
        val tried = mutableListOf<Int>()
        val transport = object : SyncTransport {
            override suspend fun push(changes: List<SyncChange>): PushResponse {
                tried += changes.size
                // More than 2 at once is too large, and c5 is too large on its own.
                if (changes.size > 2 || changes.any { it.id == "c5" }) throw PushTooLargeException()
                return PushResponse(changes.mapIndexed { i, c -> record(c.id, i.toLong()) }, emptyList())
            }
            override suspend fun pull(since: Long) = ChangesResponse(emptyList(), since, hasMore = false)
        }
        val res = blocking { SyncSession(transport, outbox, {}, batchSize = 8).run(cursor = 0) }
        assertEquals(listOf(8, 4, 2, 2, 2, 1, 1, 1, 1), tried, "halves, then stays small for the rest of this sync")
        assertEquals(listOf("c5"), res.rejected.map { it.id })
        assertEquals(7, res.sent)
        assertEquals(0, outbox.items.size)
    }

    @Test
    fun `a long feed is cut off after the page limit and resumes next time`() {
        val transport = object : SyncTransport {
            override suspend fun push(changes: List<SyncChange>) = error("nothing to send")
            override suspend fun pull(since: Long) = ChangesResponse(listOf(record("r$since", since + 1)), since + 1, hasMore = true)
        }
        val res = blocking { SyncSession(transport, FakeOutbox(0, ::change), {}, maxPages = 3).run(cursor = 7) }
        assertEquals(10, res.cursor)
        assertEquals(3, res.received)
    }

    @Test
    fun `what may no longer be shared leaves the queue without being sent`() {
        val outbox = FakeOutbox(5, ::change)
        val pushed = mutableListOf<List<String>>()
        val transport = object : SyncTransport {
            override suspend fun push(changes: List<SyncChange>): PushResponse {
                pushed += changes.map { it.id }
                return PushResponse(changes.mapIndexed { i, c -> record(c.id, i.toLong()) }, emptyList())
            }
            override suspend fun pull(since: Long) = ChangesResponse(emptyList(), since, hasMore = false)
        }
        // c1 and c2 fill a whole batch, so that batch isn't sent at all.
        val res = blocking { SyncSession(transport, outbox, {}, batchSize = 2, allowed = { c -> c.takeIf { it.id !in setOf("c1", "c2", "c4") } }).run(cursor = 0) }
        assertEquals(listOf(listOf("c3"), listOf("c5")), pushed)
        assertEquals(0, outbox.items.size)
        assertEquals(2, res.sent)
    }
}
