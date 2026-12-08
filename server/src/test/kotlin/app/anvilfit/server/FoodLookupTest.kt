// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.PushRequest
import app.anvilfit.core.sync.PushResponse
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.server.admin.InstanceSettings
import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.db.Database
import app.anvilfit.server.food.FoodHttp
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.TestInstance
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FoodLookupTest {
    private lateinit var pg: EmbeddedPostgres

    @BeforeAll
    fun startDb() { pg = EmbeddedPostgres.start(); Database.migrate(pg.postgresDatabase) }

    @AfterAll
    fun stopDb() = pg.close()

    @BeforeEach
    fun clean() { pg.postgresDatabase.connection.use { it.createStatement().execute("TRUNCATE users, food_products CASCADE") } }

    private val known = "4006381333931"
    private val missing = "96385074"
    private val down = "0036000291452"
    private val photoUrl = "https://images.openfoodfacts.org/images/products/400/638/133/3931/front_en.3.400.jpg"

    /** A stand-in for Open Food Facts that records what was asked. */
    private class FakeOff(val photo: ByteArray) : FoodHttp {
        val asked = mutableListOf<String>()
        override fun get(url: String, maxBytes: Int): Pair<Int, ByteArray> {
            asked += url
            return when {
                url.endsWith(".jpg") -> 200 to photo
                "/4006381333931?" in url -> 200 to """
                    {"status":1,"code":"4006381333931","product":{"product_name":"Fake oat bar","brands":"Fake Foods",
                     "serving_size":"40 g","serving_quantity":40,"image_front_url":"https://images.openfoodfacts.org/images/products/400/638/133/3931/front_en.3.400.jpg",
                     "nutriments":{"energy-kcal_100g":400,"proteins_100g":10,"carbohydrates_100g":60,"fat_100g":12}}}
                """.trimIndent().toByteArray()
                "/96385074?" in url -> 404 to """{"status":0,"status_verbose":"product not found"}""".toByteArray()
                else -> throw java.io.IOException("network down")
            }
        }
    }

    private fun png(): ByteArray = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

    private fun ApplicationTestBuilder.setup(off: FakeOff): HttpClient {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase, foodHttp = off) }
        return createClient { install(ContentNegotiation) { json() } }
    }

    private suspend fun HttpClient.user(email: String): String {
        post("/api/v1/auth/register") { contentType(ContentType.Application.Json); setBody(RegisterRequest(email, "correct horse battery", "Fake")) }
        return post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest(email, "correct horse battery", "t")) }.body<IssuedToken>().token
    }

    private suspend fun HttpClient.lookup(token: String, code: String) =
        get("/api/v1/food/barcode/$code") { bearerAuth(token) }

    @Test
    fun `a scanned product comes from Open Food Facts once, then from the server's cache`() = testApplication {
        val off = FakeOff(png())
        val client = setup(off)
        val admin = client.user("fake.admin@example.com")
        val member = client.user("fake.member@example.com")

        val first = client.lookup(member, known).body<BarcodeResult>()
        assertEquals("found", first.lookup)
        val p = assertNotNull(first.product)
        assertEquals("Fake oat bar", p.name)
        assertEquals(40.0, p.servingAmount)
        assertEquals(400.0, p.per100["kcal"])
        assertTrue(p.hasPhoto)
        assertEquals("found", client.lookup(admin, known).body<BarcodeResult>().lookup, "another member gets the cached answer")
        assertEquals(1, off.asked.size, "asked once")
        assertTrue(off.asked.single().startsWith("https://world.openfoodfacts.org/api/v2/product/$known?fields="))

        assertEquals("not_found", client.lookup(member, missing).body<BarcodeResult>().lookup)
        assertEquals("not_found", client.lookup(member, missing).body<BarcodeResult>().lookup)
        assertEquals(2, off.asked.size, "'not found' is cached too")

        assertEquals("unavailable", client.lookup(member, down).body<BarcodeResult>().lookup)
        assertEquals("unavailable", client.lookup(member, down).body<BarcodeResult>().lookup)
        assertEquals(4, off.asked.size, "failures aren't cached")

        // UPC-A is looked up as its EAN-13 form; nonsense is refused without asking anyone.
        assertEquals(down, client.lookup(member, "036000291452").body<BarcodeResult>().barcode)
        assertEquals(HttpStatusCode.BadRequest, client.lookup(member, "12345").status)
        assertEquals(HttpStatusCode.BadRequest, client.lookup(member, "4006381333932").status, "bad check digit")
    }

    @Test
    fun `a member's own entry with the barcode is found, and barcodes on entries are checked`() = testApplication {
        val off = FakeOff(png())
        val client = setup(off)
        client.user("fake.admin@example.com")
        val member = client.user("fake.member@example.com")
        val other = client.user("fake.other@example.com")
        fun entry(barcode: String, kcal: Int, at: String) = SyncChange(UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), Instant.parse(at),
            payload = buildJsonObject { put("kcal", kcal); put("name", "Fake soup"); put("barcode", barcode) })
        suspend fun push(token: String, vararg c: SyncChange) = client.post("/api/v1/sync/changes") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(PushRequest(c.toList()))
        }.body<PushResponse>()
        val older = entry(missing, 200, "2026-12-01T12:00:00Z")
        val newer = entry(missing, 250, "2026-12-03T12:00:00Z")
        assertEquals(2, push(member, older, newer).accepted.size)
        assertEquals(1, push(member, entry("12345678", 100, "2026-12-03T12:00:00Z")).rejected.size, "invalid barcode refused")

        val r = client.lookup(member, missing).body<BarcodeResult>()
        assertEquals("not_found", r.lookup)
        assertEquals(newer.id, r.mine?.id, "the latest of their own entries")
        assertNull(client.lookup(other, missing).body<BarcodeResult>().mine, "never someone else's")

        // Recent foods: one per barcode (the latest), newest first, only the member's own.
        val soup = SyncChange(UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), kotlin.time.Clock.System.now(),
            payload = buildJsonObject { put("kcal", 90); put("name", "Fake apple") })
        val recentA = entry(missing, 260, kotlin.time.Clock.System.now().minus(kotlin.time.Duration.parse("1h")).toString())
        assertEquals(2, push(member, soup, recentA).accepted.size)
        val recent = client.get("/api/v1/food/recent") { bearerAuth(member) }.body<List<app.anvilfit.core.sync.SyncRecord>>()
        assertEquals(listOf(soup.id, recentA.id), recent.map { it.id }, "older entries of the same barcode are left out (and ones over 90 days old)")
        assertTrue(client.get("/api/v1/food/recent") { bearerAuth(other) }.body<List<app.anvilfit.core.sync.SyncRecord>>().isEmpty())
    }

    @Test
    fun `favourite foods are copies of the member's own entries, one per food`() = testApplication {
        val client = setup(FakeOff(png()))
        client.user("fake.admin@example.com")
        val member = client.user("fake.member@example.com")
        val other = client.user("fake.other@example.com")
        fun entry(name: String, kcal: Int) = SyncChange(UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), kotlin.time.Clock.System.now(),
            payload = buildJsonObject { put("kcal", kcal); put("name", name); put("note", "after the run"); put("meal", "lunch") })
        val oats = entry("Fake oats", 300)
        val oatsAgain = entry("  fake OATS ", 320)
        client.post("/api/v1/sync/changes") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(PushRequest(listOf(oats, oatsAgain))) }
        suspend fun fave(token: String, id: String) = client.post("/api/v1/food/favourites") {
            bearerAuth(token); contentType(ContentType.Application.Json); setBody(FavouriteRequest(id))
        }
        suspend fun list(token: String) = client.get("/api/v1/food/favourites") { bearerAuth(token) }.body<List<app.anvilfit.core.sync.SyncRecord>>()

        assertEquals(HttpStatusCode.BadRequest, fave(other, oats.id).status, "not someone else's entry")
        val id = fave(member, oats.id).body<FavouriteCreated>().id
        assertEquals(id, fave(member, oatsAgain.id).body<FavouriteCreated>().id, "the same food (name, case and spaces ignored) replaces it")
        val faves = list(member)
        assertEquals(1, faves.size)
        assertEquals("320", faves[0].payload["kcal"].toString())
        assertNull(faves[0].payload["note"], "the entry's own note stays with it")
        assertNull(faves[0].payload["meal"])
        assertTrue(list(other).isEmpty())

        // Kept when the entry goes.
        client.post("/api/v1/sync/changes") { bearerAuth(member); contentType(ContentType.Application.Json); setBody(PushRequest(listOf(oatsAgain.copy(deleted = true)))) }
        assertEquals(1, list(member).size)

        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v1/food/favourites/$id") { bearerAuth(other) }.status)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v1/food/favourites/$id") { bearerAuth(member) }.status)
        assertTrue(list(member).isEmpty())
    }

    @Test
    fun `the front photo is fetched by the server into the member's photos, and the admin can turn lookups off`() = testApplication {
        val off = FakeOff(png())
        val client = setup(off)
        val admin = client.user("fake.admin@example.com")
        val member = client.user("fake.member@example.com")

        val photo = client.post("/api/v1/food/barcode/$known/photo") { bearerAuth(member) }
        assertEquals(HttpStatusCode.Created, photo.status)
        val stored = photo.body<FoodPhoto>()
        assertTrue("CC BY-SA" in stored.credit)
        assertTrue(photoUrl in off.asked, "only the URL the database gave")
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/${stored.id}") { bearerAuth(member) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/${stored.id}") { bearerAuth(admin) }.status, "it's the member's photo")
        assertEquals(HttpStatusCode.NotFound, client.post("/api/v1/food/barcode/$missing/photo") { bearerAuth(member) }.status)

        val settings = client.get("/api/v1/admin/settings") { bearerAuth(admin) }.body<InstanceSettings>()
        client.put("/api/v1/admin/settings") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(settings.copy(foodLookup = false)) }
        val asked = off.asked.size
        assertEquals("off", client.lookup(member, "0036000291452").body<BarcodeResult>().lookup)
        assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/food/barcode/$known/photo") { bearerAuth(member) }.status)
        assertEquals(asked, off.asked.size, "nothing is sent anywhere when it's off")
    }
}
