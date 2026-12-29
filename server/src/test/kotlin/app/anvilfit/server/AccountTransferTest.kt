// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.server

import app.anvilfit.core.model.UserSettings
import app.anvilfit.core.sync.SyncRecord
import app.anvilfit.server.account.AccountTransfer
import app.anvilfit.server.account.ImportException
import app.anvilfit.server.settings.SettingsRepository
import app.anvilfit.server.sync.SyncRepository
import app.anvilfit.core.sync.ChangesResponse
import app.anvilfit.core.sync.RecordKinds
import app.anvilfit.server.account.ImportPreview
import app.anvilfit.server.account.ImportResult
import app.anvilfit.server.auth.IssuedToken
import app.anvilfit.server.db.Database
import app.anvilfit.server.tools.SeedFake
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import app.anvilfit.core.model.Provenance
import app.anvilfit.core.sync.PushRequest
import app.anvilfit.core.sync.PushResponse
import app.anvilfit.core.sync.SyncChange
import app.anvilfit.core.sync.Payloads
import app.anvilfit.server.media.MediaStore
import app.anvilfit.server.media.StoredImage
import io.ktor.client.request.put
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlin.test.assertFailsWith
import javax.imageio.ImageIO
import kotlin.test.assertNotEquals

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccountTransferTest {
    private lateinit var pg: EmbeddedPostgres

    @BeforeAll
    fun setup() {
        pg = EmbeddedPostgres.start()
        Database.migrate(pg.postgresDatabase)
        SeedFake.run(pg.postgresDatabase, "source@example.com", "source password 1", days = 20)
    }

    @AfterAll
    fun stop() = pg.close()

    private suspend fun HttpClient.login(email: String, password: String): String = post("/api/v1/auth/login") {
        contentType(ContentType.Application.Json)
        setBody(LoginRequest(email, password, "test"))
    }.body<IssuedToken>().token

    private suspend fun HttpClient.countAll(token: String): Map<String, Int> {
        val all = ArrayList<app.anvilfit.core.sync.SyncRecord>()
        var cursor = 0L
        do {
            val page = get("/api/v1/sync/changes?since=$cursor&limit=1000") { bearerAuth(token) }.body<ChangesResponse>()
            all += page.records
            cursor = page.cursor
        } while (page.hasMore)
        return all.filter { !it.deleted }.groupingBy { it.kind }.eachCount()
    }

    @Test
    fun `export, preview and selective import into another account`() = testApplication {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase) }
        val client = createClient { install(ContentNegotiation) { json() } }
        val source = client.login("source@example.com", "source password 1")
        // Others see a profile picture, so it needs the community rules accepted, like posting.
        client.post("/api/v1/account/rules") { bearerAuth(source) }

        assertEquals(HttpStatusCode.OK, client.put("/api/v1/me/picture") {
            bearerAuth(source); setBody(sidewaysJpeg())
        }.status)
        suspend fun picture(token: String): ByteArray {
            val owner = client.get("/api/v1/me") { bearerAuth(token) }.body<MeResponse>().userId
            val response = client.get("/api/v1/profile-pictures/$owner") { bearerAuth(token) }
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("image/jpeg", response.headers["Content-Type"])
            return response.bodyAsBytes()
        }
        assertTrue(!picture(source).toString(Charsets.ISO_8859_1).contains("Exif"))
        val original = client.post("/api/v1/media/files?name=plan.txt") {
            bearerAuth(source); setBody("weekly plan".toByteArray())
        }.body<app.anvilfit.server.media.StoredFile>()
        val export = client.get("/api/v1/account/export") { bearerAuth(source) }
        assertEquals(HttpStatusCode.OK, export.status)
        assertTrue(export.headers["Content-Disposition"]!!.startsWith("attachment;"))
        assertEquals("nosniff", export.headers["X-Content-Type-Options"])
        assertEquals("default-src 'none'; sandbox", export.headers["Content-Security-Policy"])
        assertEquals("private, no-store", export.headers["Cache-Control"])
        val zip = export.bodyAsBytes()

        val preview = client.post("/api/v1/account/import/preview") { bearerAuth(source); setBody(zip) }.body<ImportPreview>()
        assertTrue(preview.hasSettings)
        val sourceCounts = client.countAll(source)
        assertEquals(sourceCounts, preview.categories.associate { it.kind to it.count.toInt() })

        // New account, import only workouts and body measurements from the last 7 days.
        client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest("target@example.com", "target password 1"))
        }
        val target = client.login("target@example.com", "target password 1")
        val since = Clock.System.now().toLocalDateTime(TimeZone.UTC).date.minus(DatePeriod(days = 6))
        val kinds = "${RecordKinds.EXERCISE_SESSION},${RecordKinds.BODY_MEASUREMENT}"
        val result = client.post("/api/v1/account/import?kinds=$kinds&since=$since&settings=true") {
            bearerAuth(target); setBody(zip)
        }.body<ImportResult>()
        assertTrue(result.settingsImported)
        assertEquals(1L, result.filesImported)
        val importedFile = client.get("/api/v1/account/files") { bearerAuth(target) }.body<List<app.anvilfit.server.media.StoredFile>>().single()
        assertNotEquals(original.id, importedFile.id)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/files/${original.id}") { bearerAuth(target) }.status)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/files/${importedFile.id}") { bearerAuth(source) }.status)
        assertEquals(original.copy(id = importedFile.id), importedFile)
        assertEquals("weekly plan", client.get("/api/v1/media/files/${importedFile.id}") { bearerAuth(target) }.bodyAsBytes().decodeToString())
        val restored = ImageIO.read(picture(target).inputStream())
        assertEquals(20, restored.width)
        assertEquals(20, restored.height)
        assertEquals(0, result.rejected)
        val targetCounts = client.countAll(target)
        assertEquals(setOf(RecordKinds.EXERCISE_SESSION, RecordKinds.BODY_MEASUREMENT), targetCounts.keys)
        assertEquals(4 * 5, targetCounts[RecordKinds.BODY_MEASUREMENT]) // 4 weigh-ins a week, 5 scale readings each
        assertEquals(result.imported.toInt(), targetCounts.values.sum())

        // Importing the same file again changes nothing.
        val again = client.post("/api/v1/account/import?kinds=$kinds&since=$since") { bearerAuth(target); setBody(zip) }.body<ImportResult>()
        assertEquals(0L, again.filesImported)
        assertEquals(0, again.imported)
        assertEquals(result.imported, again.unchanged)

        // The source account is untouched.
        assertEquals(sourceCounts, client.countAll(source))
    }

    /** A 40×20 JPEG whose EXIF says "rotate 90° clockwise to show", like a phone held upright. */
    private fun sidewaysJpeg(): ByteArray {
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        val tiff = byteArrayOf(0x4D, 0x4D, 0, 0x2A, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)
        val body = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, (body.size + 2).toByte()) + body
        return jpeg.copyOfRange(0, 2) + app1 + jpeg.copyOfRange(2, jpeg.size)
    }

    @Test
    fun `photos are private, upright, cleaned up when unused and travel with exports`() = testApplication {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase) }
        val client = createClient { install(ContentNegotiation) { json() } }
        suspend fun newUser(email: String): String {
            client.post("/api/v1/auth/register") { contentType(ContentType.Application.Json); setBody(RegisterRequest(email, "photo password 1")) }
            return client.login(email, "photo password 1")
        }
        val owner = newUser("photos@example.com")
        val other = newUser("other-photos@example.com")

        val tiff = ByteArrayOutputStream().also {
            assertTrue(ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "TIFF", it))
        }.toByteArray()
        for (body in listOf(tiff, "<svg/>".toByteArray(), "<html></html>".toByteArray())) {
            assertEquals(HttpStatusCode.BadRequest, client.post("/api/v1/media") {
                bearerAuth(owner); contentType(ContentType.Image.JPEG); setBody(body)
            }.status)
        }
        val photo = client.post("/api/v1/media") { bearerAuth(owner); setBody(sidewaysJpeg()) }.body<StoredImage>()
        assertEquals(20 to 40, photo.width to photo.height, "turned upright")
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/media/${photo.id}").status)
        for (suffix in listOf("", "?size=thumb")) {
            val url = "/api/v1/media/${photo.id}$suffix"
            assertEquals(HttpStatusCode.NotFound, client.get(url) { bearerAuth(other) }.status)
            val response = client.get(url) { bearerAuth(owner) }
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(ContentType.Image.JPEG, response.contentType())
            assertTrue("Exif" !in response.bodyAsBytes().toString(Charsets.ISO_8859_1))
        }
        val unused = client.post("/api/v1/media") { bearerAuth(owner); setBody(sidewaysJpeg()) }.body<StoredImage>()
        val usage = client.get("/api/v1/me/storage") { bearerAuth(owner) }.body<StorageUsage>()
        assertTrue(usage.usedBytes > 0 && usage.quotaBytes == 1024L * 1_048_576L)

        val payload = buildJsonObject { put("kcal", 300); put("name", "Fake salad"); put("photos", JsonArray(listOf(JsonPrimitive(photo.id)))) }
        val salad = SyncChange(UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), Clock.System.now(), payload = payload)
        val push = client.post("/api/v1/sync/changes") {
            bearerAuth(owner); contentType(ContentType.Application.Json)
            setBody(PushRequest(listOf(salad)))
        }.body<PushResponse>()
        assertEquals(1, push.accepted.size)
        // A favourite food travels with the export too (without the entry's photos).
        client.post("/api/v1/food/favourites") { bearerAuth(owner); contentType(ContentType.Application.Json); setBody(FavouriteRequest(salad.id)) }

        // Unused photos go; photos an entry uses stay.
        MediaStore(pg.postgresDatabase).deleteUnusedPhotos(graceHours = 0)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/media/${unused.id}") { bearerAuth(owner) }.status)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/${photo.id}") { bearerAuth(owner) }.status)

        // The export also contains a pending upload. No imported record refers to it.
        val pending = client.post("/api/v1/media") { bearerAuth(owner); setBody(sidewaysJpeg()) }.body<StoredImage>()
        val zip = client.get("/api/v1/account/export") { bearerAuth(owner) }.bodyAsBytes()
        val names = ZipInputStream(ByteArrayInputStream(zip)).use { z -> generateSequence { z.nextEntry?.name }.toList() }
        assertTrue("photos/${photo.id}.jpg" in names)
        assertTrue("photos/${pending.id}.jpg" in names)
        assertEquals(2, client.post("/api/v1/account/import/preview") { bearerAuth(owner); setBody(zip) }.body<ImportPreview>().photos)

        val filtered = client.post("/api/v1/account/import?kinds=${RecordKinds.STEPS}") { bearerAuth(other); setBody(zip) }.body<ImportResult>()
        assertEquals(0, filtered.photosImported)
        assertEquals(0L, client.get("/api/v1/me/storage") { bearerAuth(other) }.body<StorageUsage>().usedBytes)

        // Leave one byte free. Even a small photo and its thumbnail would cross the quota.
        val admin = client.login("source@example.com", "source password 1")
        suspend fun quota(mb: Int) {
            assertEquals(HttpStatusCode.OK, client.put("/api/v1/admin/settings") {
                bearerAuth(admin); contentType(ContentType.Application.Json)
                setBody(app.anvilfit.server.admin.InstanceSettings(registrationOpen = true, photoQuotaMb = mb))
            }.status)
        }
        val filler = client.post("/api/v1/media") { bearerAuth(other); setBody(sidewaysJpeg()) }.body<StoredImage>()
        pg.postgresDatabase.connection.use { c ->
            c.prepareStatement("UPDATE media SET bytes = repeat('x', 1048575)::bytea, thumb = NULL WHERE id = ?").use { st ->
                st.setObject(1, UUID.fromString(filler.id)); st.executeUpdate()
            }
        }
        quota(1)
        val full = client.post("/api/v1/account/import?kinds=${RecordKinds.NUTRITION}") { bearerAuth(other); setBody(zip) }.body<ImportResult>()
        assertEquals(1, full.imported)
        assertEquals(1, full.rejected)
        assertEquals(0, full.photosImported)
        assertEquals(1048575L, client.get("/api/v1/me/storage") { bearerAuth(other) }.body<StorageUsage>().usedBytes)
        // Direct uploads that would cross the quota are refused as they're stored, not only once it's already full.
        val over = client.post("/api/v1/media") { bearerAuth(other); setBody(sidewaysJpeg()) }
        assertEquals(HttpStatusCode.PayloadTooLarge, over.status)
        assertTrue("storage_full" in over.body<String>())
        val tone = javaClass.getResourceAsStream("/voice/tone.webm")!!.readBytes()
        assertEquals(HttpStatusCode.PayloadTooLarge, client.post("/api/v1/media/voice") { bearerAuth(other); setBody(tone) }.status)
        assertEquals(1048575L, client.get("/api/v1/me/storage") { bearerAuth(other) }.body<StorageUsage>().usedBytes)
        quota(1024)
        val result = client.post("/api/v1/account/import?kinds=${RecordKinds.NUTRITION}") { bearerAuth(other); setBody(zip) }.body<ImportResult>()
        assertEquals(1, result.unchanged)
        assertEquals(1, result.photosImported)
        val faves = client.get("/api/v1/food/favourites") { bearerAuth(other) }.body<List<app.anvilfit.core.sync.SyncRecord>>()
        assertEquals(listOf("\"Fake salad\""), faves.map { it.payload["name"].toString() })
        assertTrue(Payloads.photoIds(faves.single().payload).isEmpty())
        val rec = client.get("/api/v1/sync/changes?since=0") { bearerAuth(other) }.body<ChangesResponse>().records.single()
        val newId = Payloads.photoIds(rec.payload).single()
        assertNotEquals(photo.id, newId)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/media/$newId") { bearerAuth(other) }.status)
        // Importing again doesn't duplicate.
        assertEquals(0, client.post("/api/v1/account/import?kinds=${RecordKinds.NUTRITION}") { bearerAuth(other); setBody(zip) }.body<ImportResult>().photosImported)
    }

    private fun archive(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun `account ZIP budgets count ignored entries and unread tails including photos`() {
        val ds = pg.postgresDatabase
        val transfer = AccountTransfer(ds, SyncRepository(ds), SettingsRepository(ds), MediaStore(ds))
        val zip = archive("notes.txt" to byteArrayOf(1, 2), "photos/${UUID.randomUUID()}.jpg" to byteArrayOf(3, 4))
        fun read(entries: Int = 2, expanded: Long = 4, photo: Long = 2) =
            transfer.readZip(zip.inputStream(), entries, expanded, photo) { name, stream ->
                if (name == "notes.txt") assertEquals(1, stream.read())
            }
        read()
        assertFailsWith<ImportException> { read(entries = 1) }
        assertFailsWith<ImportException> { read(expanded = 3) }
        assertFailsWith<ImportException> { read(photo = 1) }
        for (name in listOf("notes//text", "notes\n.txt", "../notes.txt", "/notes.txt", "photos\\notes.txt")) {
            val invalid = archive(name to byteArrayOf(1))
            assertFailsWith<ImportException> { transfer.readZip(invalid.inputStream()) { _, _ -> } }
        }
    }

    @Test
    fun `ZIP expansion allowance is shared across ignored entries and enforced during reads`() {
        val ds = pg.postgresDatabase
        val transfer = AccountTransfer(ds, SyncRepository(ds), SettingsRepository(ds), MediaStore(ds))
        val block = ByteArray(64 * 1024)
        val one = archive("notes" to block)
        transfer.readZip(one.inputStream(), expansionAllowance = block.size.toLong()) { _, _ -> }
        val two = archive("notes" to block, "more" to block)
        assertFailsWith<ImportException> {
            transfer.readZip(two.inputStream(), expansionAllowance = block.size.toLong()) { _, _ -> }
        }
        assertFailsWith<ImportException> {
            transfer.readZip(one.inputStream(), expansionAllowance = 0) { _, stream ->
                stream.readNBytes(block.size / 2)
                error("the reader should have stopped before the end of the entry")
            }
        }
    }

    @Test
    fun `two spellings of the same photo id count as duplicate entries`() {
        val ds = pg.postgresDatabase
        val transfer = AccountTransfer(ds, SyncRepository(ds), SettingsRepository(ds), MediaStore(ds))
        val id = "abcdef01-2345-4321-9876-0123456789ab"
        val zip = archive("photos/$id.jpg" to byteArrayOf(), "photos/${id.uppercase()}.jpg" to byteArrayOf())
        assertFailsWith<ImportException> { transfer.readZip(zip.inputStream()) { _, _ -> } }
    }

    @Test
    fun `preview and restore reject invalid settings and incomplete exports without changing the account`() = testApplication {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = "", registrationOpen = true), pg.postgresDatabase) }
        val client = createClient { install(ContentNegotiation) { json() } }
        client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(RegisterRequest("restore@example.com", "restore password 1"))
        }
        val token = client.login("restore@example.com", "restore password 1")
        val photo = UUID.randomUUID().toString()
        val now = Clock.System.now()
        val food = SyncRecord(
            UUID.randomUUID().toString(), RecordKinds.NUTRITION, Provenance.anvilfit(), now,
            payload = buildJsonObject {
                put("name", "Soup"); put("kcal", 200); put("photos", JsonArray(listOf(JsonPrimitive(photo))))
            },
            version = 1, seq = 1, updatedAt = now, updatedBy = "import",
        )
        fun export(count: Int?, zone: String = "Pacific/Auckland", record: SyncRecord = food, photoFirst: Boolean = false): ByteArray {
            val line = Json.encodeToString(SyncRecord.serializer(), record).toByteArray()
            val entries = listOfNotNull(
                "settings.json" to """{"timeZone":"$zone"}""".toByteArray(),
                "records.jsonl" to line,
                "food-favourites.jsonl" to line,
                "photos/$photo.jpg" to sidewaysJpeg(),
                count?.let { "manifest.json" to """{"format":"anvilfit-export","version":1,"exportedAt":"$now","recordCount":$it}""".toByteArray() },
            )
            return archive(*(if (photoFirst) entries.reversed() else entries).toTypedArray())
        }
        suspend fun settings() = client.get("/api/v1/settings") { bearerAuth(token) }.body<UserSettings>()
        suspend fun favourites() = client.get("/api/v1/food/favourites") { bearerAuth(token) }.body<List<SyncRecord>>()
        suspend fun usage() = client.get("/api/v1/me/storage") { bearerAuth(token) }.body<StorageUsage>().usedBytes
        suspend fun submit(zip: ByteArray, preview: Boolean) = client.post(
            "/api/v1/account/import" + if (preview) "/preview" else "?kinds=nutrition&settings=true"
        ) { bearerAuth(token); setBody(zip) }
        val before = settings()
        val nested = "[".repeat(65) + "0" + "]".repeat(65)
        val invalid = listOf(
            export(1, record = food.copy(payload = buildJsonObject {
                put("nested", Json.parseToJsonElement(nested))
            })),
            archive(
                "records.jsonl" to byteArrayOf(),
                "manifest.json" to """{"format":"anvilfit-export","version":1,"exportedAt":"$now","recordCount":0,"extra":$nested}""".toByteArray(),
            ),
            export(null), export(2), export(1, "Unknown/Zone"), export(1, photoFirst = true),
            export(1, record = food.copy(deleted = true)), export(1, record = food.copy(kind = "unknown")),
        )
        for (bad in invalid) {
            assertEquals(HttpStatusCode.BadRequest, submit(bad, true).status)
            assertEquals(HttpStatusCode.BadRequest, submit(bad, false).status)
            assertEquals(before, settings())
            assertTrue(client.countAll(token).isEmpty())
            assertTrue(favourites().isEmpty())
            assertEquals(0L, usage())
        }
        // The same data with the correct footer exercises every write and commits as one.
        val result = submit(export(1), false).body<ImportResult>()
        assertEquals(1L, result.imported)
        assertEquals(1L, result.photosImported)
        assertEquals("Pacific/Auckland", settings().timeZone)
        assertEquals(1, favourites().size)
        assertTrue(usage() > 0)
    }

    @Test
    fun `garbage uploads are refused`() = testApplication {
        application { anvilfit(Config(dbUrl = "", dbUser = "", dbPassword = ""), pg.postgresDatabase) }
        val client = createClient { install(ContentNegotiation) { json() } }
        val token = client.login("source@example.com", "source password 1")
        val res = client.post("/api/v1/account/import/preview") { bearerAuth(token); setBody("not a zip".toByteArray()) }
        assertEquals(HttpStatusCode.BadRequest, res.status)
    }
}
