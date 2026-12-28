// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.push

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.sql.DataSource
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@Serializable
data class SubscriptionKeys(val p256dh: String, val auth: String)

/** What a browser's PushSubscription.toJSON() gives, plus a label for the device list. */
@Serializable
data class NewSubscription(val endpoint: String, val keys: SubscriptionKeys, val label: String? = null)

@Serializable
data class SubscriptionView(val endpoint: String, val label: String?, val createdAt: Instant)

/** What the service worker / app shows. [url] is the page to open (a hash route). */
@Serializable
data class PushMessage(val title: String, val body: String, val url: String = "#/", val tag: String? = null, val n: PushFacts? = null)

/**
 * What a push is about, so the app and the website can word it in the reader's language ([PushMessage.body]
 * is the English, for clients that don't). The same facts as a bell item, for one item: [type] is a
 * NotificationType, [kind] the record kind ("message" for a direct message), [mine] whether the entry is
 * the reader's own and [own] whether the actor acted on their own entry.
 */
@Serializable
data class PushFacts(val type: String, val kind: String? = null, val actor: String? = null, val member: String? = null, val mine: Boolean = false, val own: Boolean = false, val group: String? = null)

class PushException(message: String) : Exception(message)

/**
 * Push notifications to a user's devices. Sends happen on a background thread; a device whose
 * push service says it's gone (404/410) is forgotten. The same [PushMessage.tag] isn't pushed to a
 * user more than once per [quiet] (the bell still counts every item), so a member logging five
 * foods doesn't buzz their coach's phone five times.
 */
class Push(
    private val ds: DataSource,
    val vapid: Vapid,
    private val transport: PushTransport,
    private val allowPrivate: Boolean = false,
    private val quiet: Duration = 30.minutes,
) {
    private val log = LoggerFactory.getLogger(Push::class.java)
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "push").apply { isDaemon = true } }
    private val lastSent = ConcurrentHashMap<String, Instant>()
    private val json = Json { encodeDefaults = false }

    fun subscribe(user: UUID, s: NewSubscription) {
        PushEndpoints.check(s.endpoint, allowPrivate)?.let { throw PushException(it) }
        val p256dh = runCatching { WebPushCrypto.unb64(s.keys.p256dh) }.getOrNull()
        if (p256dh == null || runCatching { WebPushCrypto.publicKey(p256dh) }.isFailure) throw PushException("bad p256dh key")
        if (runCatching { WebPushCrypto.unb64(s.keys.auth) }.getOrNull()?.size != 16) throw PushException("bad auth secret")
        ds.connection.use { c ->
            // An endpoint belongs to one device; if it was someone else's (shared browser), it's theirs no longer.
            c.prepareStatement(
                """
                INSERT INTO push_subscriptions (id, user_id, endpoint, p256dh, auth, label) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (endpoint) DO UPDATE SET id = EXCLUDED.id, last_ok_at = NULL, user_id = EXCLUDED.user_id, p256dh = EXCLUDED.p256dh, auth = EXCLUDED.auth,
                    label = EXCLUDED.label, created_at = now()
                """.trimIndent(),
            ).use { st ->
                st.setObject(1, UUID.randomUUID()); st.setObject(2, user); st.setString(3, s.endpoint)
                st.setString(4, s.keys.p256dh); st.setString(5, s.keys.auth); st.setString(6, s.label?.take(120))
                st.executeUpdate()
            }
        }
    }

    fun unsubscribe(user: UUID, endpoint: String): Boolean = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM push_subscriptions WHERE user_id = ? AND endpoint = ?").use { st ->
            st.setObject(1, user); st.setString(2, endpoint); st.executeUpdate() > 0
        }
    }

    fun list(user: UUID): List<SubscriptionView> = ds.connection.use { c ->
        c.prepareStatement("SELECT endpoint, label, created_at FROM push_subscriptions WHERE user_id = ? ORDER BY created_at DESC").use { st ->
            st.setObject(1, user)
            st.executeQuery().use { rs ->
                generateSequence { if (rs.next()) SubscriptionView(rs.getString(1), rs.getString(2), Instant.fromEpochMilliseconds(rs.getTimestamp(3).time)) else null }.toList()
            }
        }
    }

    /** Queues [message] for every device of each of [users]. */
    fun send(users: Collection<UUID>, message: PushMessage, allowed: (UUID) -> Boolean = { true }) {
        val now = Clock.System.now()
        val due = users.distinct().filter { u ->
            val key = "$u:${message.tag}"
            message.tag == null || lastSent[key]?.let { now - it >= quiet } != false
        }
        if (due.isEmpty()) return
        message.tag?.let { t -> due.forEach { lastSent["$it:$t"] = now } }
        if (lastSent.size > 10_000) lastSent.entries.removeIf { now - it.value >= quiet }
        val subs = subscriptionsOf(due)
        if (subs.isEmpty()) return
        val payload = json.encodeToString(PushMessage.serializer(), message).toByteArray()
        for (s in subs) pool.execute { deliver(s, payload, message.tag, allowed) }
    }

    /** Sends synchronously and reports per device (the "send a test" button). */
    fun test(user: UUID): Int {
        val payload = json.encodeToString(PushMessage.serializer(), PushMessage("AnvilFit", "Notifications work on this device.", "#/account", "test", PushFacts("test"))).toByteArray()
        return subscriptionsOf(listOf(user)).count { deliver(it, payload, "test") }
    }

    private class Sub(val id: UUID, val endpoint: String, val p256dh: String, val auth: String)

    private fun subscriptionsOf(users: List<UUID>): List<Sub> = ds.connection.use { c ->
        c.prepareStatement("SELECT s.id, endpoint, p256dh, auth FROM push_subscriptions s JOIN users u ON u.id = s.user_id WHERE user_id = ANY(?) AND NOT u.disabled").use { st ->
            st.setArray(1, c.createArrayOf("uuid", users.toTypedArray()))
            st.executeQuery().use { rs -> generateSequence { if (rs.next()) Sub(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getString(3), rs.getString(4)) else null }.toList() }
        }
    }

    private fun deliver(s: Sub, payload: ByteArray, tag: String?, allowed: (UUID) -> Boolean = { true }): Boolean = try {
        PushEndpoints.check(s.endpoint, allowPrivate)?.let { throw PushException(it) }
        val body = WebPushCrypto.encrypt(payload, WebPushCrypto.unb64(s.p256dh), WebPushCrypto.unb64(s.auth))
        val headers = buildMap {
            put("Authorization", vapid.authorization(s.endpoint))
            put("Content-Encoding", "aes128gcm")
            put("Content-Type", "application/octet-stream")
            put("TTL", "86400")
            put("Urgency", "normal")
            tag?.let { put("Topic", it.replace(Regex("[^A-Za-z0-9_-]"), "").take(32)) }
        }
        // A shared browser may have changed hands while this job waited in the queue.
        val owner = ds.connection.use { c ->
            c.prepareStatement("SELECT s.user_id FROM push_subscriptions s JOIN users u ON u.id = s.user_id WHERE s.id = ? AND NOT u.disabled").use { st ->
                st.setObject(1, s.id); st.executeQuery().use { if (it.next()) it.getObject(1, UUID::class.java) else null }
            }
        }
        if (owner == null || !allowed(owner)) false else when (val status = transport.send(s.endpoint, headers, body)) {
            in 200..299 -> { mark(s.id); true }
            404, 410 -> { forget(s.id); false }
            else -> { log.info("push to {} failed: HTTP {}", hostOf(s.endpoint), status); false }
        }
    } catch (e: Exception) {
        log.info("push to {} failed: {}", hostOf(s.endpoint), e.message)
        false
    }

    private fun hostOf(endpoint: String) = runCatching { java.net.URI(endpoint).host }.getOrNull() ?: "?"

    private fun mark(id: UUID) = ds.connection.use { c ->
        c.prepareStatement("UPDATE push_subscriptions SET last_ok_at = now() WHERE id = ?").use { it.setObject(1, id); it.executeUpdate() }
    }

    private fun forget(id: UUID) = ds.connection.use { c ->
        c.prepareStatement("DELETE FROM push_subscriptions WHERE id = ?").use { it.setObject(1, id); it.executeUpdate() }
    }
}
