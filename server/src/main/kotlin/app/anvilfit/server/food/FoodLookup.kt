// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server.food

import app.anvilfit.core.food.FoodProduct
import app.anvilfit.core.food.OpenFoodFacts
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.security.isPrivateAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.net.InetAddress
import java.net.URI
import java.util.UUID
import javax.sql.DataSource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/** Fetches a URL: status and body (at most [maxBytes]; more is an error). */
fun interface FoodHttp {
    fun get(url: String, maxBytes: Int): Pair<Int, ByteArray>
}

class FoodLookupUnavailable(message: String) : Exception(message)

/**
 * Barcode lookups in Open Food Facts, made by the server (members' devices never contact it), with
 * the answers kept in `food_products` and shared by everyone on the server: a found product for
 * [keepFound], "not found" for [keepMissing] (products get added all the time).
 */
class FoodLookup(
    private val ds: DataSource,
    private val baseUrl: String,
    private val http: FoodHttp = JavaFoodHttp(),
    private val keepFound: Duration = 30.days,
    private val keepMissing: Duration = 1.days,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val log = org.slf4j.LoggerFactory.getLogger(FoodLookup::class.java)

    /** The product, or null if the database doesn't have it. Throws [FoodLookupUnavailable] if it can't be asked. */
    fun product(barcode: String): FoodProduct? = response(barcode)?.let { OpenFoodFacts.parse(barcode, it) }

    /** The front-of-pack photo's bytes, or null if there isn't one. */
    fun photo(barcode: String): ByteArray? {
        val url = response(barcode)?.let(OpenFoodFacts::photoUrl) ?: return null
        val (status, body) = fetch(url, MAX_PHOTO_BYTES)
        if (status !in 200..299) throw FoodLookupUnavailable("the photo couldn't be fetched (HTTP $status)")
        return body
    }

    /** The member's latest own food entry with this barcode, by id. */
    fun latestEntryId(userId: UUID, barcode: String): String? = ds.connection.use { c ->
        c.prepareStatement(
            "SELECT id FROM records WHERE user_id = ? AND kind = ? AND NOT deleted AND payload ?? 'barcode' AND payload ->> 'barcode' = ? " +
                "ORDER BY start_time DESC LIMIT 1",
        ).use { st ->
            st.setObject(1, userId); st.setString(2, RecordKinds.NUTRITION); st.setString(3, barcode)
            st.executeQuery().use { rs -> if (rs.next()) rs.getObject(1, UUID::class.java).toString() else null }
        }
    }

    /**
     * The member's most recent distinct foods (one per barcode, or per name for foods without one),
     * newest first, from the last [days] days: for re-logging with one tap.
     */
    fun recentEntryIds(userId: UUID, limit: Int = 12, days: Int = 90): List<String> = ds.connection.use { c ->
        c.prepareStatement(
            "SELECT id FROM (SELECT DISTINCT ON (COALESCE(payload ->> 'barcode', lower(trim(payload ->> 'name')))) id, start_time " +
                "FROM records WHERE user_id = ? AND kind = ? AND NOT deleted AND start_time > now() - make_interval(days => ?) " +
                "AND COALESCE(payload ->> 'barcode', trim(payload ->> 'name'), '') <> '' " +
                "ORDER BY COALESCE(payload ->> 'barcode', lower(trim(payload ->> 'name'))), start_time DESC) t " +
                "ORDER BY start_time DESC LIMIT ?",
        ).use { st ->
            st.setObject(1, userId); st.setString(2, RecordKinds.NUTRITION); st.setInt(3, days); st.setInt(4, limit)
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getObject(1, UUID::class.java).toString()) } }
        }
    }

    /** The database's answer for [barcode] (null = not found), from the cache while it's fresh. */
    private fun response(barcode: String): JsonObject? {
        cached(barcode)?.let { (found, at) ->
            val age = kotlin.time.Clock.System.now() - at
            if (found != null && age < keepFound) return found
            if (found == null && age < keepMissing) return null
        }
        val (status, body) = fetch("$baseUrl/api/v2/product/$barcode?fields=${OpenFoodFacts.FIELDS}", MAX_RESPONSE_BYTES)
        val parsed = runCatching { json.parseToJsonElement(body.decodeToString()) as? JsonObject }.getOrNull()
        val found = when {
            status in 200..299 && parsed != null && OpenFoodFacts.parse(barcode, parsed) != null -> parsed
            status == 404 || (status in 200..299 && parsed != null) -> null
            else -> throw FoodLookupUnavailable("the food database answered HTTP $status")
        }
        store(barcode, found)
        return found
    }

    private fun fetch(url: String, max: Int): Pair<Int, ByteArray> =
        try { http.get(url, max) }
        catch (e: FoodLookupUnavailable) { throw e }
        catch (e: Exception) {
            // The detail is for the server's log only; members just hear it can't be reached.
            log.info("food database request failed: {}: {}", e.javaClass.simpleName, e.message?.take(300))
            throw FoodLookupUnavailable("the food database can't be reached")
        }

    private fun cached(barcode: String): Pair<JsonObject?, kotlin.time.Instant>? = ds.connection.use { c ->
        c.prepareStatement("SELECT response, fetched_at FROM food_products WHERE barcode = ?").use { st ->
            st.setString(1, barcode)
            st.executeQuery().use { rs ->
                if (!rs.next()) null
                else rs.getString(1)?.let { json.parseToJsonElement(it) as? JsonObject } to
                    rs.getTimestamp(2).toInstant().let { kotlin.time.Instant.fromEpochMilliseconds(it.toEpochMilli()) }
            }
        }
    }

    private fun store(barcode: String, response: JsonObject?) = ds.connection.use { c ->
        c.prepareStatement(
            "INSERT INTO food_products (barcode, response, fetched_at) VALUES (?, ?::jsonb, now()) " +
                "ON CONFLICT (barcode) DO UPDATE SET response = EXCLUDED.response, fetched_at = now()",
        ).use { st -> st.setString(1, barcode); st.setString(2, response?.toString()); st.executeUpdate() }
    }

    companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        const val MAX_PHOTO_BYTES = 5 * 1024 * 1024
    }
}

/**
 * The real HTTP client: no redirects, bounded (the image host can take 10–20 s)
 * timeouts, a generic User-Agent (nothing about the server's owner or members), and never to
 * private addresses, except [trustedHosts] (the admin's own mirror, set in the server's configuration).
 */
class JavaFoodHttp(private val trustedHosts: Set<String> = emptySet()) : FoodHttp {
    private val client = java.net.http.HttpClient.newBuilder()
        .connectTimeout(java.time.Duration.ofSeconds(10))
        .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
        // HTTP/1.1: one small request now and then gains nothing from HTTP/2, and stale pooled
        // HTTP/2 connections were seen to fail the first request after a pause.
        .version(java.net.http.HttpClient.Version.HTTP_1_1)
        .build()

    override fun get(url: String, maxBytes: Int): Pair<Int, ByteArray> {
        val uri = URI(url)
        val host = uri.host ?: throw FoodLookupUnavailable("bad URL")
        if (host !in trustedHosts && InetAddress.getAllByName(host).any(::isPrivateAddress)) throw FoodLookupUnavailable("the food database address is not public")
        val req = java.net.http.HttpRequest.newBuilder(uri).timeout(java.time.Duration.ofSeconds(25))
            .header("User-Agent", "AnvilFit/1.0 (self-hosted fitness server)")
            .header("Accept", "application/json, image/*")
            .GET().build()
        // One retry for a dropped connection; anything else is reported as it is.
        val res = try { client.send(req, java.net.http.HttpResponse.BodyHandlers.ofInputStream()) }
        catch (e: java.io.IOException) { if (e is java.net.http.HttpTimeoutException) throw e else client.send(req, java.net.http.HttpResponse.BodyHandlers.ofInputStream()) }
        val body = res.body().use { it.readNBytes(maxBytes + 1) }
        if (body.size > maxBytes) throw FoodLookupUnavailable("the answer is too large")
        return res.statusCode() to body
    }
}
