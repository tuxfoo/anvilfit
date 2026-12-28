// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.sync

/** How a client reaches the server's sync API (`POST`/`GET /sync/changes`). */
interface SyncTransport {
    suspend fun push(changes: List<SyncChange>): PushResponse
    suspend fun pull(since: Long): ChangesResponse
}

/**
 * Thrown by a [SyncTransport] when the server refuses a push as too large (HTTP 413). The session
 * then sends smaller batches.
 */
class PushTooLargeException(message: String = "too large") : Exception(message)

/** Changes waiting to be sent to one account, oldest first. Each has a local sequence number. */
interface Outbox {
    fun peek(limit: Int): List<Pair<Long, SyncChange>>
    fun ack(seqs: List<Long>)
}

/** Where pulled records go on the device. */
fun interface RecordSink {
    fun store(records: List<SyncRecord>)

    /** Drop the device's copy of this account's server records (not what's waiting to be sent). */
    fun reset() {}
}

data class SyncResult(
    /** Changes the server stored (not counting ones it already had). */
    val sent: Int,
    val received: Int,
    /** The change-feed position to start from next time. */
    val cursor: Long,
    val rejected: List<Rejection>,
    /** The server's feed id, to pass to the next [SyncSession.run]. */
    val feed: String? = null,
    /** True when the device's copy was dropped and pulled again (a reset or restored server). */
    val reset: Boolean = false,
)

/**
 * One sync with one account: send everything in the outbox in batches, then pull the change feed.
 * The same steps for every mobile client (Android now, an iPhone app later); each only supplies its
 * networking ([SyncTransport]) and storage ([Outbox], [RecordSink]).
 *
 * Rejected changes are dropped from the outbox (and returned), so one bad record can't block the queue.
 * If the server says a batch is too large, smaller batches are sent.
 * [allowed] is asked just before sending: what it turns down is dropped from the outbox, so nothing queued
 * before the person stopped sharing it goes out afterwards.
 *
 * If the server's feed isn't the one synced before (the account was recreated), or the device is past
 * the server's newest change (the server was restored from a backup), the device's copy no longer
 * matches: it's dropped and pulled again from the start, once.
 */
class SyncSession(
    private val transport: SyncTransport,
    private val outbox: Outbox,
    private val sink: RecordSink,
    private val batchSize: Int = 500,
    private val maxPages: Int = 40,
    private val allowed: (SyncChange) -> SyncChange? = { it },
) {
    suspend fun run(cursor: Long, feed: String? = null): SyncResult {
        var sent = 0
        val rejected = mutableListOf<Rejection>()
        var size = batchSize
        while (true) {
            val batch = outbox.peek(size)
            if (batch.isEmpty()) break
            val changes = batch.mapNotNull { allowed(it.second) }
            if (changes.isEmpty()) { outbox.ack(batch.map { it.first }); continue }
            val res = try {
                transport.push(changes)
            } catch (_: PushTooLargeException) {
                // Halve the batch; a single change that's still too large is dropped as rejected.
                if (batch.size > 1) { size = maxOf(1, batch.size / 2); continue }
                rejected += Rejection(batch[0].second.id, "too large to send")
                outbox.ack(listOf(batch[0].first))
                continue
            }
            rejected += res.rejected
            outbox.ack(batch.map { it.first })
            sent += res.accepted.size - res.unchanged.size
        }
        var at = cursor
        var received = 0
        var current = feed
        var reset = false
        for (page in 1..maxPages) {
            var res = transport.pull(at)
            val otherFeed = current != null && res.feed != null && res.feed != current
            val ahead = at > 0 && res.latest != null && at > res.latest!!
            if (!reset && (otherFeed || ahead)) {
                reset = true
                sink.reset()
                at = 0
                received = 0
                res = transport.pull(0)
            }
            current = res.feed ?: current
            sink.store(res.records)
            received += res.records.size
            at = res.cursor
            if (!res.hasMore) break
        }
        return SyncResult(sent, received, at, rejected, current, reset)
    }
}
