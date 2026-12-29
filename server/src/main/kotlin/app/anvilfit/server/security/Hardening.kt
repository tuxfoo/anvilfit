// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.security

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.decodeURLPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.request.ApplicationReceivePipeline
import io.ktor.server.request.contentLength
import io.ktor.server.request.contentType
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.toByteArray
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlinx.coroutines.CoroutineScope
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration

/**
 * Response headers that make the web app harder to attack: a Content Security Policy (scripts only
 * from this server, so injected markup can't run code), no framing by other sites, no MIME sniffing,
 * and only the browser features the app uses.
 *
 * [imgSources] are extra image origins for the policy (the map's tile server, which the admin sets).
 */
class SecurityHeadersConfig {
    var imgSources: () -> List<String> = { emptyList() }
}

val SecurityHeaders = createApplicationPlugin("SecurityHeaders", ::SecurityHeadersConfig) {
    val imgSources = pluginConfig.imgSources
    onCall { call ->
        val h = call.response.headers
        h.append("X-Content-Type-Options", "nosniff")
        h.append("X-Frame-Options", "DENY")
        // Videos (YouTube) need the origin as referrer; hash routes never leave the page anyway.
        h.append("Referrer-Policy", "strict-origin-when-cross-origin")
        h.append("Cross-Origin-Opener-Policy", "same-origin")
        // Camera for barcodes and photos, microphone for voice notes: this site only, never frames.
        h.append("Permissions-Policy", "camera=(self), microphone=(self), geolocation=(), payment=(), usb=(), interest-cohort=()")
        // The policy matters for pages and scripts; API JSON and images don't need it.
        if (!call.request.path().startsWith("/api/")) h.append("Content-Security-Policy", contentSecurityPolicy(imgSources()))
    }
    // API answers are personal (health data, messages): keep them out of browser and proxy caches,
    // unless the route chose its own caching (photos, the calendar feed, the logo).
    onCallRespond { call, _ ->
        val path = try { call.request.path().decodeURLPart() } catch (_: IllegalArgumentException) { call.request.path() }
        val headers = call.response.headers
        // Cover authentication and lookup failures as well as successful downloads.
        if ((call.request.httpMethod == HttpMethod.Get || call.request.httpMethod == HttpMethod.Head) &&
            (path.startsWith("/api/v1/media/files/") || path == "/api/v1/account/export")) {
            headers.append("Content-Security-Policy", "default-src 'none'; sandbox")
            headers.append(HttpHeaders.CacheControl, "private, no-store")
            if (headers[HttpHeaders.ContentDisposition] == null) headers.append(HttpHeaders.ContentDisposition, "attachment")
        } else if (path.startsWith("/api/") && headers[HttpHeaders.CacheControl] == null) {
            headers.append(HttpHeaders.CacheControl, "no-store")
        }
    }
}

/**
 * The policy for the web app. Styles allow inline (Svelte sets style attributes); scripts don't.
 * Videos open in frames from YouTube, Vimeo or any PeerTube server, so frames allow any https: page.
 */
fun contentSecurityPolicy(extraImg: List<String>): String = listOf(
    "default-src 'self'",
    // wasm-unsafe-eval lets the page compile its own (same-origin) WebAssembly barcode reader; it
    // does not allow eval() of JavaScript.
    "script-src 'self' 'wasm-unsafe-eval'",
    "style-src 'self' 'unsafe-inline'",
    "img-src " + (listOf("'self'", "data:", "blob:") + extraImg).distinct().joinToString(" "),
    "connect-src 'self'",
    "font-src 'self'",
    "frame-src https:",
    "worker-src 'self'",
    "manifest-src 'self'",
    "media-src 'self' blob:",
    "object-src 'none'",
    "base-uri 'none'",
    "form-action 'self'",
    "frame-ancestors 'none'",
).joinToString("; ")

/**
 * The CSP source for a tile URL template: its scheme, host and port, with `{s}`-style placeholders
 * in the host turned into a wildcard label (a `{s}.tile.example.org` host becomes `*.tile.example.org`).
 * Falls back to the scheme alone if the host can't be expressed.
 */
fun tileSource(template: String): String? {
    val m = Regex("^(https?)://([^/?#]+)").find(template) ?: return null
    val scheme = m.groupValues[1]
    val host = m.groupValues[2].replace(Regex("\\{[^}]*}"), "*")
    // A wildcard is only allowed as the whole leftmost label.
    val ok = Regex("^(\\*\\.)?[A-Za-z0-9.-]+(:\\d{1,5})?$").matches(host) && !host.drop(2).contains('*')
    return if (ok) "$scheme://$host" else "$scheme:"
}

/**
 * Counts attempts per key over a fixed window, in memory (one server process). Used to slow down
 * password guessing and sign-up spam.
 */
class RateLimiter(private val limit: Int, private val window: Duration, private val now: () -> Long = System::currentTimeMillis) {
    private class Bucket(val start: Long, @Volatile var count: Int)
    private val buckets = ConcurrentHashMap<String, Bucket>()

    /** Seconds until [key] may try again, or null if it may now. */
    fun retryAfter(key: String): Long? {
        val b = buckets[key] ?: return null
        val left = b.start + window.inWholeMilliseconds - now()
        return if (left > 0 && b.count >= limit) (left + 999) / 1000 else null
    }

    /** Reserve before starting work. Charge only a null result or a specified credential error. */
    fun <T> attempt(key: String, countException: (Exception) -> Boolean = { false }, check: () -> T): T {
        val slot = reserve(key)
        var failed = false
        try {
            return check().also { failed = it == null }
        } catch (e: Exception) {
            failed = countException(e)
            throw e
        } finally {
            if (!failed) buckets.computeIfPresent(key) { _, current ->
                // Another window may have started while this check was running.
                if (current === slot) current.count--
                current.takeIf { it.count > 0 }
            }
        }
    }

    fun check(key: String, verify: () -> Boolean): Boolean =
        attempt(key) { verify().takeIf { it } } ?: false

    fun consume(key: String) { reserve(key) }

    private fun reserve(key: String): Bucket {
        val t = now()
        val slot = buckets.compute(key) { _, b ->
            when {
                b == null || t - b.start >= window.inWholeMilliseconds -> Bucket(t, 1)
                b.count >= limit -> throw TooManyAttemptsException((b.start + window.inWholeMilliseconds - t + 999) / 1000)
                else -> b.apply { count++ }
            }
        }!!
        if (buckets.size > 50_000) buckets.entries.removeIf { t - it.value.start >= window.inWholeMilliseconds }
        return slot
    }

    /** Counts one attempt for [key]. */
    fun hit(key: String) {
        val t = now()
        buckets.compute(key) { _, b -> if (b == null || t - b.start >= window.inWholeMilliseconds) Bucket(t, 1) else b.apply { count++ } }
        if (buckets.size > 50_000) buckets.entries.removeIf { t - it.value.start >= window.inWholeMilliseconds }
    }

    fun clear(key: String) { buckets.remove(key) }
}

class TooManyAttemptsException(val retryAfterSeconds: Long, val code: String = "too_many_attempts") :
    Exception("${if (code == "too_many_posts") "posting too fast" else "too many attempts"}: try again in ${(retryAfterSeconds + 59) / 60} min")

/**
 * The client's address. Behind a reverse proxy every request comes from the proxy, so with
 * [trustProxy] the address the proxy appended to X-Forwarded-For (the last one) is used instead.
 * Only set that when a proxy really is in front: otherwise clients could choose their own address.
 */
fun ApplicationCall.clientAddress(trustProxy: Boolean): String {
    if (trustProxy) {
        request.headers[HttpHeaders.XForwardedFor]?.split(',')?.map { it.trim() }?.lastOrNull { it.isNotEmpty() }?.let { return it }
    }
    return request.local.remoteAddress
}

class PayloadTooLargeException(val limit: Long) : Exception("the request is too large (max ${limit / 1_048_576} MB)")

/**
 * Caps request bodies, so a huge (or endless) body can't use up the server's memory. [limitFor] gives
 * the cap for a request (null = the endpoint reads a stream and limits it itself). Bodies that
 * declare their length are refused at once; others are cut off when they pass the cap.
 */
class BodyLimitConfig {
    var limitFor: (ApplicationCall) -> Long? = { null }
}

val BodyLimit = createApplicationPlugin("BodyLimit", ::BodyLimitConfig) {
    val limitFor = pluginConfig.limitFor
    onCall { call ->
        val max = limitFor(call) ?: return@onCall
        val len = call.request.contentLength()
        if (len != null && len > max) throw PayloadTooLargeException(max)
    }
    application.receivePipeline.intercept(ApplicationReceivePipeline.Before) { body ->
        val max = limitFor(call) ?: return@intercept
        if (body !is ByteReadChannel) return@intercept
        val capped = if (call.request.contentLength() == null) limited(body, max) else body
        // JSON is read whole by the parser anyway (within the cap); first refuse nesting no client
        // sends, which would otherwise overflow the parser's stack (a 500 and an error in the log).
        if (call.request.contentType().match(ContentType.Application.Json)) {
            val bytes = capped.toByteArray()
            if (jsonDepth(bytes) > MAX_JSON_DEPTH) throw IllegalArgumentException("the request is nested too deeply")
            proceedWith(ByteReadChannel(bytes))
        } else if (capped !== body) proceedWith(capped)
    }
}

/** Deeper than anything the website or the app sends (a workout's sets are about 8 levels down). */
const val MAX_JSON_DEPTH = 64

/** The deepest nesting of objects and arrays in [json], ignoring brackets inside strings. */
fun jsonDepth(json: ByteArray): Int = jsonDepth(json.size) { json[it].toInt().toChar() }

internal fun jsonDepth(json: String): Int = jsonDepth(json.length) { json[it] }

private inline fun jsonDepth(length: Int, charAt: (Int) -> Char): Int {
    var depth = 0
    var deepest = 0
    var inString = false
    var escaped = false
    for (i in 0 until length) {
        val c = charAt(i)
        when {
            inString -> when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
            c == '"' -> inString = true
            c == '{' || c == '[' -> { depth++; if (depth > deepest) deepest = depth }
            c == '}' || c == ']' -> depth--
        }
    }
    return deepest
}

private fun CoroutineScope.limited(src: ByteReadChannel, max: Long): ByteReadChannel = writer {
    val buf = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
        val n = src.readAvailable(buf)
        if (n == -1) break
        total += n
        if (total > max) throw PayloadTooLargeException(max)
        channel.writeFully(buf, 0, n)
    }
}.channel

/** The body caps for this server's endpoints. */
fun bodyLimitFor(call: ApplicationCall): Long? {
    val path = call.request.path()
    val method = call.request.httpMethod.value
    if (method == "GET" || method == "HEAD" || method == "DELETE" || method == "OPTIONS") return 0
    return when {
        // These read a stream and enforce their own, larger limits.
        path == "/api/v1/me/picture" || path == "/api/v1/media" || path == "/api/v1/media/files" || path == "/api/v1/branding/logo" || path == "/api/v1/import/route" ||
            path == "/api/v1/account/import" || path == "/api/v1/account/import/preview" -> null
        // Batches of records from the phone (it sends smaller batches if this is too little).
        path == "/api/v1/sync/changes" -> 32L * 1_048_576
        else -> 1L * 1_048_576
    }
}

/** True if a URL's host is a name or address that isn't public (for anything the server fetches). */
private val NAT64_PREFIX = byteArrayOf(0, 0x64, 0xff.toByte(), 0x9b.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)

fun isPrivateAddress(a: java.net.InetAddress): Boolean {
    if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.isAnyLocalAddress || a.isMulticastAddress) return true
    val b = a.address
    if (a is java.net.Inet6Address) {
        if ((b[0].toInt() and 0xfe) == 0xfc) return true // unique local
        // Addresses that carry an IPv4 address inside, which a NAT64 or 6to4 gateway would reach: judge that one.
        val embedded = when {
            b.copyOfRange(0, 12).all { it == 0.toByte() } -> b.copyOfRange(12, 16)                          // ::a.b.c.d
            b.copyOfRange(0, 12).contentEquals(NAT64_PREFIX) -> b.copyOfRange(12, 16)                     // 64:ff9b::/96
            b[0] == 0x20.toByte() && b[1] == 0x02.toByte() -> b.copyOfRange(2, 6)                         // 2002::/16
            else -> null
        }
        return embedded != null && isPrivateAddress(java.net.InetAddress.getByAddress(embedded))
    }
    val o0 = b[0].toInt() and 0xff
    val o1 = b[1].toInt() and 0xff
    return o0 == 0 || // "this network"
        (o0 == 100 && o1 in 64..127) || // carrier-grade NAT (also Tailscale)
        (o0 == 198 && o1 in 18..19) || // benchmarking
        (o0 == 192 && o1 == 0 && (b[2].toInt() and 0xff) == 0) || // IETF protocol assignments
        o0 >= 240 // reserved and broadcast
}
